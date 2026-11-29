#pragma once

#include <vector>

#include "document.h"

namespace cosmos {

/**
 * One ink vertex.
 *
 * `offset` is the signed distance from the stroke centreline in paper pixels
 * and `half` is the half width at that sample. The fragment shader uses both to
 * anti-alias the ribbon edge without multisampling.
 */
struct InkVertex {
    float x = 0.0f;
    float y = 0.0f;
    float offset = 0.0f;
    float half = 0.0f;
};

/** Half width at a sample, after the pressure curve. */
float strokeHalfWidth(const Stroke& stroke, const Point& point);

/** Rebuilds the triangle-strip ribbon for a stroke. Deterministic. */
void buildStrokeMesh(const Stroke& stroke, std::vector<InkVertex>& out);

}  // namespace cosmos
