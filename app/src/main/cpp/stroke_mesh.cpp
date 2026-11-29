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

/** Rounded pressure response: light touch still leaves a visible line. */
float pressureCurve(float pressure) {
    const float p = std::clamp(pressure, 0.0f, 1.0f);
    return 0.35f + 0.65f * std::sqrt(p);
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
    return 0.5f * std::max(stroke.width, 0.5f) * pressureCurve(point.pressure);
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

    out.reserve(samples.size() * 2);
    const size_t count = samples.size();

    for (size_t i = 0; i < count; ++i) {
        Vec2 tangent;
        if (i == 0) {
            tangent = {samples[1].x - samples[0].x, samples[1].y - samples[0].y};
        } else if (i + 1 == count) {
            tangent = {samples[i].x - samples[i - 1].x, samples[i].y - samples[i - 1].y};
        } else {
            tangent = {samples[i + 1].x - samples[i - 1].x,
                       samples[i + 1].y - samples[i - 1].y};
        }
        const Vec2 dir = normalise(tangent);
        const Vec2 normal{-dir.y, dir.x};

        Point proxy;
        proxy.pressure = samples[i].pressure;
        float half = strokeHalfWidth(stroke, proxy);

        // Taper the open ends to a point: cheap round-cap approximation.
        if (!stroke.closed && (i == 0 || i + 1 == count)) {
            half *= std::max(0.05f, 1.0f - 0.95f * stroke.taper);
        }
        pushSample(out, {samples[i].x, samples[i].y}, normal, half);
    }
}

}  // namespace cosmos
