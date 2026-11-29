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

/** Closed outline points for the solid fill pass. */
void buildStrokeOutline(const Stroke& stroke, std::vector<InkVertex>& out);

/** One 3-point averaging pass, as used by the reference freehand tools. */
void smoothStroke(Stroke& stroke, int passes);

/** Drops points that do not change the shape beyond [tolerance] paper px. */
void simplifyStroke(Stroke& stroke, float tolerance);

/** Triangles for visible anchors, Bezier handles and their connecting lines. */
void buildPointOverlay(const Stroke& stroke, float radiusPaper,
                       std::vector<InkVertex>& out);

}  // namespace cosmos
