#pragma once

#include <android/native_window.h>

#include "egl_core.h"
#include "renderer.h"

/**
 * Phase 1 canvas: a pan/zoom "paper" surface.
 *
 * There is no render loop. draw() runs exactly once per invalidation, driven by
 * a one-shot Choreographer callback on the Android UI thread.
 */
class CanvasView {
public:
    void onSurfaceCreated(ANativeWindow* window, int width, int height);
    void onSurfaceChanged(int width, int height);
    void onSurfaceDestroyed();

    void onTouch(int action, int pointerCount,
                 float x0, float y0, float x1, float y1);

    void draw();
    bool ready() const { return ready_; }

private:
    struct Camera {
        float scale = 1.0f;
        float offsetX = 0.0f;
        float offsetY = 0.0f;
    };

    void fitToScreen();
    void clampCamera();

    EglCore egl_;
    Renderer renderer_;
    ANativeWindow* window_ = nullptr;
    Camera camera_;
    int width_ = 0;
    int height_ = 0;
    bool ready_ = false;
    bool fitted_ = false;

    bool panning_ = false;
    float lastX_ = 0.0f;
    float lastY_ = 0.0f;

    bool pinching_ = false;
    float pinchStartDistance_ = 1.0f;
    float pinchStartScale_ = 1.0f;
    float pinchAnchorX_ = 0.0f;
    float pinchAnchorY_ = 0.0f;

    static constexpr float kPaperWidth = 1080.0f;
    static constexpr float kPaperHeight = 1920.0f;
    static constexpr float kMinScale = 0.05f;
    static constexpr float kMaxScale = 20.0f;
};
