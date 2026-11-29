#include "stroke_mesh.h"

#include <algorithm>
#include <cmath>

namespace cosmos {
namespace {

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

}  // namespace

float strokeHalfWidth(const Stroke& stroke, const Point& point) {
    return 0.5f * std::max(stroke.width, 0.5f) * pressureCurve(point.pressure);
}

void buildStrokeMesh(const Stroke& stroke, std::vector<InkVertex>& out) {
    out.clear();
    const auto& points = stroke.points;
    if (points.empty()) {
        return;
    }

    if (points.size() == 1) {
        // A tap: a small lens-shaped blob so a dot is visible.
        const float half = strokeHalfWidth(stroke, points[0]);
        const Vec2 centre{points[0].x, points[0].y};
        pushSample(out, {centre.x - half * 0.55f, centre.y}, {0.0f, 1.0f}, half);
        pushSample(out, {centre.x + half * 0.55f, centre.y}, {0.0f, 1.0f}, half);
        return;
    }

    const size_t count = points.size();
    out.reserve(count * 2);

    for (size_t i = 0; i < count; ++i) {
        Vec2 tangent;
        if (i == 0) {
            tangent = {points[1].x - points[0].x, points[1].y - points[0].y};
        } else if (i + 1 == count) {
            tangent = {points[i].x - points[i - 1].x, points[i].y - points[i - 1].y};
        } else {
            tangent = {points[i + 1].x - points[i - 1].x,
                       points[i + 1].y - points[i - 1].y};
        }
        const Vec2 dir = normalise(tangent);
        const Vec2 normal{-dir.y, dir.x};

        float half = strokeHalfWidth(stroke, points[i]);
        // Taper the very ends to a point: cheap round-cap approximation.
        if (i == 0 || i + 1 == count) {
            half *= 0.12f;
        }
        pushSample(out, {points[i].x, points[i].y}, normal, half);
    }
}

}  // namespace cosmos
