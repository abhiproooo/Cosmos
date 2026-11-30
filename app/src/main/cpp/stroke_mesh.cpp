#include "stroke_mesh.h"

#include <algorithm>
#include <cmath>

namespace cosmos {
namespace {

struct Sample {
    float x = 0.0f;
    float y = 0.0f;
    float pressure = 1.0f;
};

struct Vec2 {
    float x = 0.0f;
    float y = 0.0f;
};

Vec2 normalise(Vec2 v) {
    const float len = std::sqrt(v.x * v.x + v.y * v.y);
    if (len < 0.00001f) {
        return {1.0f, 0.0f};
    }
    return {v.x / len, v.y / len};
}

/**
 * Linear pressure response around the nominal width. The slider value is the
 * midpoint: at full amount a light touch is 0.05x and a firm touch is 2.0x.
 */
float pressureFactor(float pressure, float amount) {
    const float p = std::clamp(pressure, 0.0f, 1.0f);
    const float a = std::clamp(amount, 0.0f, 1.0f);
    const float minWidth = 1.0f - 0.95f * a;
    const float maxWidth = 1.0f + 1.0f * a;
    return std::clamp(minWidth + p * (maxWidth - minWidth), 0.02f, 2.5f);
}

void pushSample(std::vector<InkVertex>& out, Vec2 position, Vec2 normal, float half) {
    out.push_back({position.x + normal.x * half, position.y + normal.y * half, half, half});
    out.push_back({position.x - normal.x * half, position.y - normal.y * half, -half, half});
}

Sample cubicAt(const Point& a, const Point& b, float t) {
    const Vec2 p0{a.x, a.y};
    const Vec2 p1{a.hasOut ? Vec2{a.outX, a.outY} : p0};
    const Vec2 p2{b.hasIn ? Vec2{b.inX, b.inY} : Vec2{b.x, b.y}};
    const Vec2 p3{b.x, b.y};

    const float u = 1.0f - t;
    const float w0 = u * u * u;
    const float w1 = 3.0f * u * u * t;
    const float w2 = 3.0f * u * t * t;
    const float w3 = t * t * t;

    Sample s;
    s.x = w0 * p0.x + w1 * p1.x + w2 * p2.x + w3 * p3.x;
    s.y = w0 * p0.y + w1 * p1.y + w2 * p2.y + w3 * p3.y;
    s.pressure = a.pressure + (b.pressure - a.pressure) * t;
    return s;
}

/**
 * Turns anchors into a dense polyline. Anchors without handles stay corners;
 * a segment with either handle is subdivided into a cubic curve. This is the
 * only place a vector path becomes geometry — nothing is ever rasterised.
 */
std::vector<Sample> densify(const Stroke& stroke) {
    std::vector<Sample> samples;
    const auto& points = stroke.points;
    if (points.empty()) {
        return samples;
    }

    const size_t count = points.size();
    const size_t segments = stroke.closed ? count : count - 1;

    for (size_t i = 0; i < segments; ++i) {
        const Point& a = points[i];
        const Point& b = points[(i + 1) % count];
        samples.push_back({a.x, a.y, a.pressure});

        if (!a.hasOut && !b.hasIn) {
            continue;
        }
        const float dx = b.x - a.x;
        const float dy = b.y - a.y;
        const float length = std::sqrt(dx * dx + dy * dy);
        const int steps = std::clamp(static_cast<int>(std::ceil(length / 12.0f)), 2, 64);
        for (int s = 1; s < steps; ++s) {
            samples.push_back(cubicAt(a, b, static_cast<float>(s) / steps));
        }
    }

    if (!stroke.closed) {
        samples.push_back({points.back().x, points.back().y, points.back().pressure});
    }
    return samples;
}

}  // namespace

float strokeHalfWidth(const Stroke& stroke, const Point& point) {
    return 0.5f * std::max(stroke.width, 0.5f) *
           pressureFactor(point.pressure, stroke.pressureAmount);
}

void buildStrokeMesh(const Stroke& stroke, std::vector<InkVertex>& out) {
    out.clear();
    const std::vector<Sample> samples = densify(stroke);
    if (samples.empty()) {
        return;
    }

    if (samples.size() == 1) {
        // A tap: a small lens-shaped blob so a dot is visible.
        Point single;
        single.pressure = samples[0].pressure;
        const float half = strokeHalfWidth(stroke, single);
        const Vec2 centre{samples[0].x, samples[0].y};
        pushSample(out, {centre.x - half * 0.55f, centre.y}, {0.0f, 1.0f}, half);
        pushSample(out, {centre.x + half * 0.55f, centre.y}, {0.0f, 1.0f}, half);
        return;
    }

    // Handle-less closed polygons (Rectangle tool) get square corners:
    // two normal pairs per anchor, one for the incoming edge and one for
    // the outgoing edge. An averaged tangent would bevel the corner.
    bool polygon = stroke.closed;
    for (const Point& p : stroke.points) {
        if (p.hasIn || p.hasOut) {
            polygon = false;
            break;
        }
    }
    if (polygon) {
        const size_t n = stroke.points.size();
        out.reserve(n * 4 + 2);
        auto normalOf = [&](size_t a, size_t b) {
            const float dx = stroke.points[b].x - stroke.points[a].x;
            const float dy = stroke.points[b].y - stroke.points[a].y;
            const Vec2 dir = normalise({dx, dy});
            return Vec2{-dir.y, dir.x};
        };
        for (size_t i = 0; i < n; ++i) {
            const size_t prev = (i == 0) ? n - 1 : i - 1;
            const size_t next = (i + 1) % n;
            const float half = strokeHalfWidth(stroke, stroke.points[i]);
            pushSample(out, {stroke.points[i].x, stroke.points[i].y},
                       normalOf(prev, i), half);
            pushSample(out, {stroke.points[i].x, stroke.points[i].y},
                       normalOf(i, next), half);
        }
        out.push_back(out[0]);
        out.push_back(out[1]);
        return;
    }

    out.reserve(samples.size() * 2);
    const size_t count = samples.size();

    for (size_t i = 0; i < count; ++i) {
        Vec2 tangent;
        if (i == 0) {
            // Closed paths wrap the tangent around so the last segment meets
            // the first one without a kink.
            const Sample& prev = stroke.closed ? samples[count - 1] : samples[0];
            tangent = {samples[1].x - prev.x, samples[1].y - prev.y};
        } else if (i + 1 == count) {
            const Sample& next = stroke.closed ? samples[0] : samples[i];
            tangent = {next.x - samples[i - 1].x, next.y - samples[i - 1].y};
        } else {
            tangent = {samples[i + 1].x - samples[i - 1].x,
                       samples[i + 1].y - samples[i - 1].y};
        }
        const Vec2 dir = normalise(tangent);
        const Vec2 normal{-dir.y, dir.x};

        Point proxy;
        proxy.pressure = samples[i].pressure;
        float half = strokeHalfWidth(stroke, proxy);

        // Taper is per-end and opt-in. With both flags off the stroke keeps
        // the width the user drew, which is the default.
        if (!stroke.closed) {
            if (i == 0 && stroke.taperStart) {
                half *= std::max(0.05f, 1.0f - 0.95f * stroke.taperAmount);
            }
            if (i + 1 == count && stroke.taperEnd) {
                half *= std::max(0.05f, 1.0f - 0.95f * stroke.taperAmount);
            }
        }
        pushSample(out, {samples[i].x, samples[i].y}, normal, half);
    }

    if (stroke.closed) {
        // A triangle strip has no implicit wrap-around: repeat the first pair
        // so rectangles and ellipses are actually closed, not open at one spot.
        out.push_back(out[0]);
        out.push_back(out[1]);
    }
}

void buildStrokeOutline(const Stroke& stroke, std::vector<InkVertex>& out) {
    out.clear();
    for (const Sample& sample : densify(stroke)) {
        out.push_back({sample.x, sample.y, 0.0f, 0.0f});
    }
}

void smoothStroke(Stroke& stroke, int passes) {
    auto& points = stroke.points;
    if (points.size() < 3 || passes <= 0) {
        return;
    }
    for (int pass = 0; pass < passes; ++pass) {
        const std::vector<Point> source = points;
        for (size_t i = 1; i + 1 < points.size(); ++i) {
            const float avgX = (source[i - 1].x + source[i].x + source[i + 1].x) / 3.0f;
            const float avgY = (source[i - 1].y + source[i].y + source[i + 1].y) / 3.0f;
            // 0.25 blend: enough to take the edge off without melting corners.
            points[i].x += (avgX - points[i].x) * 0.25f;
            points[i].y += (avgY - points[i].y) * 0.25f;
        }
    }
}

namespace {

float perpendicularDistance(const Point& p, const Point& a, const Point& b) {
    const float dx = b.x - a.x;
    const float dy = b.y - a.y;
    const float lengthSquared = dx * dx + dy * dy;
    if (lengthSquared < 0.000001f) {
        return std::hypot(p.x - a.x, p.y - a.y);
    }
    float t = ((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared;
    t = std::clamp(t, 0.0f, 1.0f);
    return std::hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy));
}

void simplifyRange(const std::vector<Point>& points, size_t first, size_t last,
                   float tolerance, std::vector<bool>& keep) {
    if (last <= first + 1) {
        return;
    }
    size_t farthest = first;
    float maximum = tolerance;
    for (size_t i = first + 1; i < last; ++i) {
        const float d = perpendicularDistance(points[i], points[first], points[last]);
        if (d > maximum) {
            maximum = d;
            farthest = i;
        }
    }
    if (farthest == first) {
        return;
    }
    keep[farthest] = true;
    simplifyRange(points, first, farthest, tolerance, keep);
    simplifyRange(points, farthest, last, tolerance, keep);
}

}  // namespace

void simplifyStroke(Stroke& stroke, float tolerance) {
    auto& points = stroke.points;
    if (points.size() < 3 || tolerance <= 0.0f) {
        return;
    }
    std::vector<bool> keep(points.size(), false);
    keep.front() = true;
    keep.back() = true;
    simplifyRange(points, 0, points.size() - 1, tolerance, keep);

    std::vector<Point> reduced;
    reduced.reserve(points.size());
    for (size_t i = 0; i < points.size(); ++i) {
        if (keep[i]) {
            reduced.push_back(points[i]);
        }
    }
    if (reduced.size() >= 2) {
        points = std::move(reduced);
    }
}


void buildPointOverlay(const Stroke& stroke, float radiusPaper,
                       std::vector<InkVertex>& out) {
    out.clear();

    auto square = [&](float x, float y, float r) {
        out.push_back({x - r, y - r, 0.0f, 0.0f});
        out.push_back({x + r, y - r, 0.0f, 0.0f});
        out.push_back({x + r, y + r, 0.0f, 0.0f});
        out.push_back({x - r, y - r, 0.0f, 0.0f});
        out.push_back({x + r, y + r, 0.0f, 0.0f});
        out.push_back({x - r, y + r, 0.0f, 0.0f});
    };
    auto segment = [&](float ax, float ay, float bx, float by, float half) {
        const float dx = bx - ax;
        const float dy = by - ay;
        const float len = std::sqrt(dx * dx + dy * dy);
        if (len < 0.00001f) return;
        const float nx = -dy / len * half;
        const float ny = dx / len * half;
        out.push_back({ax + nx, ay + ny, 0.0f, 0.0f});
        out.push_back({bx + nx, by + ny, 0.0f, 0.0f});
        out.push_back({bx - nx, by - ny, 0.0f, 0.0f});
        out.push_back({ax + nx, ay + ny, 0.0f, 0.0f});
        out.push_back({bx - nx, by - ny, 0.0f, 0.0f});
        out.push_back({ax - nx, ay - ny, 0.0f, 0.0f});
    };

    for (const Point& point : stroke.points) {
        if (point.hasIn) {
            segment(point.inX, point.inY, point.x, point.y, radiusPaper * 0.18f);
            square(point.inX, point.inY, radiusPaper * 0.70f);
        }
        if (point.hasOut) {
            segment(point.x, point.y, point.outX, point.outY, radiusPaper * 0.18f);
            square(point.outX, point.outY, radiusPaper * 0.70f);
        }
        square(point.x, point.y, radiusPaper);
    }
}

}  // namespace cosmos
