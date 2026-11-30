#pragma once

#include <cstdint>
#include <vector>

namespace cosmos {

/**
 * A single sample on a stroke, in paper space.
 *
 * `id` is stable for the life of the document: editing a stroke may add or
 * remove points, but existing points never change id and deleted ids are never
 * reused. Bone weights (V2) and plugin references bind to these ids.
 */
struct Point {
    float x = 0.0f;
    float y = 0.0f;
    float pressure = 1.0f;
    uint32_t id = 0;

    // Cubic Bezier handles, in paper pixels, relative-free (absolute space).
    // Freehand samples have no handles and render as a polyline; pen-tool and
    // shape anchors carry handles and render as true vector curves.
    float inX = 0.0f;
    float inY = 0.0f;
    float outX = 0.0f;
    float outY = 0.0f;
    bool hasIn = false;
    bool hasOut = false;
};

/** A stroke is points, never pixels. The mesh is rebuilt deterministically. */
struct Stroke {
    uint32_t id = 0;
    uint32_t brush = 1;
    uint32_t color = 0xFF101014u;      // outline / stroke colour (ARGB)
    uint32_t fillColor = 0x88F5325Bu;  // fill colour, independent of the outline
    float width = 8.0f;            // paper pixels
    float opacity = 1.0f;
    float taper = 0.92f;           // legacy default; new strokes set per-end flags
    float pressureAmount = 1.0f;   // 0 = no pressure, 1 = full 0.05–2.0 range
    bool taperStart = false;
    bool taperEnd = false;
    float taperAmount = 0.0f;      // 0 = full width, 1 = needle tip
    bool filled = false;
    bool strokeEnabled = true;  // false = editor shows a thin path guide only
    bool closed = false;
    std::vector<Point> points;
};

struct Layer {
    uint32_t id = 0;
    std::vector<Stroke> strokes;

    // 3D working space (Moho-style): depth and tilt of this 2D layer plane.
    float z = 0.0f;
    float rotX = 0.0f;
    float rotY = 0.0f;
};

/** Immutable copy used by the undo stack. */
struct Snapshot {
    std::vector<Layer> layers;
    std::vector<std::vector<Stroke>> frames;
    int activeLayer = 0;
    int frame = 0;
};

/**
 * The vector document.
 *
 * Phase 2 has a single layer; Phase 3 turns `layers` into the real layer stack
 * without changing the stroke representation.
 */
class Document {
public:
    Document();

    Layer& activeLayer();
    const Layer& activeLayer() const;

    /** Strokes of the current frame (frame-by-frame cel of the active layer). */
    std::vector<Stroke>& activeStrokes() { return frames[currentFrame]; }
    const std::vector<Stroke>& activeStrokes() const { return frames[currentFrame]; }

    /** Monotonic id source. Never reused. */
    uint32_t newId() { return ++lastId_; }

    /** Call before a mutation so it can be undone as one step. */
    void beginEdit();

    bool undo();
    bool redo();
    bool canUndo() const { return !undo_.empty(); }
    bool canRedo() const { return !redo_.empty(); }

    void clearAll();

    std::vector<Layer> layers;
    std::vector<std::vector<Stroke>> frames;
    int activeLayerIndex = 0;
    int currentFrame = 0;
    float width = 1080.0f;
    float height = 1920.0f;

private:
    Snapshot capture() const;
    void restore(const Snapshot& snapshot);

    static constexpr int kMaxUndo = 64;

    std::vector<Snapshot> undo_;
    std::vector<Snapshot> redo_;
    uint32_t lastId_ = 0;
};

}  // namespace cosmos
