#pragma once

#include <android/native_window.h>

#include <algorithm>
#include <cstdint>
#include <vector>

#include "document.h"
#include "egl_core.h"
#include "renderer.h"
#include "stroke_mesh.h"

/**
 * Canvas camera, gesture handling and the vector ink surface.
 *
 * Gestures:
 *   - Two fingers: drag + pinch zoom + rotate, all at once, anchored to the
 *     paper point under the midpoint of the fingers. A drawing gesture in
 *     progress is discarded when the second finger lands.
 *   - One finger: pan when the Move tool is active; otherwise it belongs to the
 *     active tool (draw / erase / lasso).
 *   - Double tap (Move tool): reset to fit-to-screen, rotation zeroed.
 *
 * There is no render loop. draw() runs once per invalidation, driven by a
 * one-shot Choreographer callback on the Android UI thread.
 */
class CanvasView {
public:
    /** Mirrors com.abhiproooo.cosmos.Tool.nativeId. */
    enum ToolId {
        kToolPan = 0,
        kToolPencil = 1,
        kToolBrush = 2,
        kToolMarker = 3,
        kToolEraser = 4,
        kToolLasso = 5,
        kToolFill = 6,
        kToolText = 7,
        kToolShape = 8,
        kToolEyedropper = 9,
        kToolPen = 10,       // anchor + Bezier handle pen
        kToolNode = 11,      // edit anchors and handles
        kToolRect = 12,
        kToolEllipse = 13,
        kToolLine = 14,
        kToolPoint = 15,     // insert an anchor on an existing path
        kToolTransform = 16, // move/scale/rotate selected points
        kToolCurvature = 17, // drag to change handle length
    };

    void onSurfaceCreated(ANativeWindow* window, int width, int height);
    void onSurfaceChanged(int width, int height);
    void onSurfaceDestroyed();

    /** Returns true when something changed and a redraw is required. */
    bool onTouch(int action, int pointerCount,
                 float x0, float y0, float x1, float y1, float pressure);

    void setTool(int tool);
    void setBrush(float width, float opacity, uint32_t color);
    void setBrushStyle(float hardness, float taper);
    void setFillColor(uint32_t color) { brushFillColor_ = color; }
    void setStrokeEnabled(bool on) { strokeEnabled_ = on; }

    /** Transform tool mode: 0 = move, 1 = scale, 2 = rotate. */
    void setTransformMode(int mode) { transformMode_ = std::clamp(mode, 0, 2); }

    /** 3D workspace controls. */
    void setOrbitMode(bool on) { orbitMode_ = on; }
    void addLayerZ(float delta) {
        document_.activeLayer().z += delta;
    }
    void setLayerRotation(float rx, float ry) {
        document_.activeLayer().rotX = rx;
        document_.activeLayer().rotY = ry;
    }
    void resetCamera3D() {
        yaw_ = 0.0f;
        pitch_ = 0.0f;
        document_.activeLayer().rotX = 0.0f;
        document_.activeLayer().rotY = 0.0f;
    }
    int activeLayerIndex() const { return document_.activeLayerIndex; }
    void setShowPoints(bool show) { showPoints_ = show; }

    /** All brush tuning in one call, so the UI can apply presets atomically. */
    void setTuning(float stabilizer, float pressureAmount, bool simplify,
                   bool snap, float snapRadiusPx,
                   bool taperStart, bool taperEnd, float taperAmount,
                   bool fill);

    void setInsets(int left, int top, int right, int bottom);

    /** Ends an open pen path (still vector; becomes an editable stroke). */
    bool finishPath();

    /** Throws away the anchors collected so far (no document edit). */
    bool discardPath();

    bool undo();
    bool redo();
    bool clearAll();
    bool deleteSelection();
    bool clearSelection();
    bool hasSelection() const { return !selection_.empty(); }
    bool hasPendingPath() const { return !pendingPath_.empty(); }
    int strokeCount() const;
    int frameCount() const { return static_cast<int>(document_.frames.size()); }
    int currentFrame() const { return document_.currentFrame; }
    void addFrame(bool duplicate);
    void deleteFrame();
    void setFrame(int index);
    bool exportGif(const char* path, int width, int height);
    int selectionCount() const { return static_cast<int>(selection_.size()); }
    uint32_t brushColor() const { return brushColor_; }

    void fitToScreen();

    void draw();
    bool ready() const { return ready_; }

    /**
     * Diagnostics shown in the chrome so a device-only failure is visible
     * without adb: 0 = ok, 1 = EGL, 2 = paper shader, 3 = ink shader.
     */
    int status() const { return status_; }

private:
    struct Camera {
        float scale = 1.0f;
        float angle = 0.0f;    // radians, clockwise (screen y points down)
        float centerX = 0.0f;  // screen position of the paper centre
        float centerY = 0.0f;
    };

    void beginTransform(float x0, float y0, float x1, float y1);
    bool updateTransform(float x0, float y0, float x1, float y1);
    bool handleTap(float x, float y);
    void clampCamera();
    void paperToScreen(float px, float py, float& sx, float& sy) const;
    void screenToPaper(float sx, float sy, float& px, float& py) const;

    bool beginToolGesture(float sx, float sy, float pressure);
    bool continueToolGesture(float sx, float sy, float pressure);
    bool endToolGesture();
    void cancelToolGesture();

    void beginStroke(float px, float py, float pressure);
    void addStrokePoint(float px, float py, float pressure);
    void commitStroke();

    void eraseAlong(float px, float py);
    void updateLassoSelection();
    void buildOverlay();
    uint32_t sampleColour(float px, float py) const;
    bool fillAt(float px, float py);
    bool addPointAt(float px, float py);
    bool hitTestStroke(float px, float py, size_t& index) const;
    void beginTransformStroke(float px, float py);
    void updateTransformStroke(float px, float py);
    void beginCurvature(float px, float py);
    void updateCurvature(float px, float py);
    void cutStrokeAt(size_t index, float px, float py, float radius);

    // True vector tools.
    void beginPen(float px, float py);
    void updatePen(float px, float py);
    void commitPen(bool closed);
    void beginNodeEdit(float px, float py);
    void updateNodeEdit(float px, float py);
    void beginShape(float px, float py);
    void updateShape(float px, float py);
    void commitShape();
    cosmos::Stroke shapeStroke() const;
    bool hitTestAnchor(float px, float py, size_t& strokeIndex,
                       size_t& anchorIndex, int& handle) const;

    EglCore egl_;
    Renderer renderer_;
    ANativeWindow* window_ = nullptr;
    Camera camera_;
    int width_ = 0;
    int height_ = 0;
    int insetLeft_ = 0;
    int insetTop_ = 0;
    int insetRight_ = 0;
    int insetBottom_ = 0;
    bool ready_ = false;
    bool fitted_ = false;
    int status_ = 0;
    bool navigationTool_ = true;
    int tool_ = kToolPan;

    cosmos::Document document_;
    float brushWidth_ = 8.0f;
    float brushOpacity_ = 1.0f;
    uint32_t brushColor_ = 0xFF101014u;

    cosmos::Stroke activeStroke_;
    bool drawing_ = false;
    bool toolGesture_ = false;

    std::vector<cosmos::Point> eraserPath_;
    bool erasing_ = false;
    bool eraseEdited_ = false;

    std::vector<cosmos::Point> lassoPath_;
    bool lassoing_ = false;
    std::vector<uint32_t> selection_;

    cosmos::Stroke overlay_;
    bool hasOverlay_ = false;

    enum OverlayKind {
        kOverlayNone = 0,
        kOverlayLasso,
        kOverlaySelection,
        kOverlayPen,
        kOverlayShape,
    };
    OverlayKind overlayKind_ = kOverlayNone;

    float brushHardness_ = 0.75f;
    float brushTaper_ = 0.92f;
    uint32_t brushFillColor_ = 0x88F5325Bu;
    bool strokeEnabled_ = true;
    int transformMode_ = 0;
    bool orbitMode_ = false;
    float cameraDistance_ = 2400.0f;
    float yaw_ = 0.0f;
    float pitch_ = 0.0f;
    float startYaw_ = 0.0f;
    float startPitch_ = 0.0f;
    bool showPoints_ = true;
    std::vector<cosmos::InkVertex> anchorVerts_;

    // Freehand tuning (screen space where it matters).
    float stabilizer_ = 0.77f;     // 0 = raw input, 1 = very steady
    float pressureAmount_ = 1.0f;  // 0 = flat width, 1 = 0.05x..2.0x
    bool simplifyEnabled_ = true;
    bool snapEnabled_ = true;
    float snapRadiusPx_ = 24.0f;
    bool taperStart_ = false;
    bool taperEnd_ = false;
    float taperAmount_ = 0.0f;
    bool fillEnabled_ = false;

    float stabX_ = 0.0f;
    float stabY_ = 0.0f;
    float lastDrawScreenX_ = 0.0f;
    float lastDrawScreenY_ = 0.0f;

    // Pen tool: taps add anchors, drag from an anchor pulls Bezier handles.
    std::vector<cosmos::Point> pendingPath_;
    std::vector<cosmos::Point> pendingRedo_;
    float penStartX_ = 0.0f;
    float penStartY_ = 0.0f;
    bool penDragging_ = false;

    // Node tool: the anchor/handle currently being edited.
    size_t nodeStroke_ = 0;
    size_t nodeAnchor_ = 0;
    int nodeHandle_ = -1;  // 0 = anchor, 1 = in handle, 2 = out handle
    bool nodeDragging_ = false;

    // Transform / curvature gesture state.
    size_t editStroke_ = 0;
    bool editingStroke_ = false;
    float editStartX_ = 0.0f;
    float editStartY_ = 0.0f;
    std::vector<cosmos::Point> editSource_;

    // Shape tools: rubber-band preview in paper space.
    float shapeStartX_ = 0.0f;
    float shapeStartY_ = 0.0f;
    float shapeEndX_ = 0.0f;
    float shapeEndY_ = 0.0f;
    bool shaping_ = false;

    bool panning_ = false;
    float lastX_ = 0.0f;
    float lastY_ = 0.0f;

    bool transforming_ = false;
    float startDistance_ = 1.0f;
    float startGestureAngle_ = 0.0f;
    float startScale_ = 1.0f;
    float startCameraAngle_ = 0.0f;
    float anchorPaperX_ = 0.0f;
    float anchorPaperY_ = 0.0f;

    long long lastTapMs_ = 0;
    float lastTapX_ = 0.0f;
    float lastTapY_ = 0.0f;

    static constexpr float kMinScale = 0.05f;
    static constexpr float kMaxScale = 20.0f;
};
