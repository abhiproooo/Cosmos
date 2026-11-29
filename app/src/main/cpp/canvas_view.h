#pragma once

#include <android/native_window.h>

#include "egl_core.h"
#include "renderer.h"

/**
 * Canvas camera + gesture handling.
 *
 * Gestures:
 *   - Two fingers: drag + pinch zoom + rotate, all at once, anchored to the
 *     paper point under the midpoint of the fingers.
 *   - One finger: pan, but ONLY when the navigation (Move) tool is active.
 *     With a drawing tool selected the single finger is reserved for the tool.
 *   - Double tap (Move tool): reset to fit-to-screen, rotation zeroed.
 *
 * There is no render loop. draw() runs once per invalidation, driven by a
 * one-shot Choreographer callback on the Android UI thread.
 */
class CanvasView {
public:
    void onSurfaceCreated(ANativeWindow* window, int width, int height);
    void onSurfaceChanged(int width, int height);
    void onSurfaceDestroyed();

    /** Returns true when the camera changed and a redraw is required. */
    bool onTouch(int action, int pointerCount,
                 float x0, float y0, float x1, float y1);

    /** 0 = navigation tool (one finger pans); anything else = drawing tool. */
    void setTool(int tool);
    void fitToScreen();

    void draw();
    bool ready() const { return ready_; }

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

    EglCore egl_;
    Renderer renderer_;
    ANativeWindow* window_ = nullptr;
    Camera camera_;
    int width_ = 0;
    int height_ = 0;
    bool ready_ = false;
    bool fitted_ = false;
    bool navigationTool_ = true;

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

    static constexpr float kPaperWidth = 1080.0f;
    static constexpr float kPaperHeight = 1920.0f;
    static constexpr float kMinScale = 0.05f;
    static constexpr float kMaxScale = 20.0f;
};
