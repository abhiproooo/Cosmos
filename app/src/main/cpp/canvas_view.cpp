#include "canvas_view.h"

#include <algorithm>
#include <cmath>

#include <android/log.h>

#define LOG_TAG "Cosmos"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
// Touch actions, mirrored by CanvasView.kt.
constexpr int kActionDown = 0;
constexpr int kActionMove = 1;
constexpr int kActionUp = 2;
constexpr int kActionCancel = 3;
constexpr int kActionPointerDown = 4;
constexpr int kActionPointerUp = 5;
}  // namespace

void CanvasView::onSurfaceCreated(ANativeWindow* window, int width, int height) {
    if (window_ != nullptr) {
        ANativeWindow_release(window_);
        window_ = nullptr;
    }
    window_ = window;

    if (!egl_.init(window)) {
        LOGE("EGL init failed");
        ready_ = false;
        return;
    }
    if (!renderer_.init()) {
        LOGE("renderer init failed");
        egl_.shutdown();
        ready_ = false;
        return;
    }

    width_ = egl_.width() > 0 ? egl_.width() : width;
    height_ = egl_.height() > 0 ? egl_.height() : height;
    ready_ = true;
    fitToScreen();
}

void CanvasView::onSurfaceChanged(int width, int height) {
    if (!ready_) {
        return;
    }
    egl_.resize(window_, width, height);
    if (egl_.width() > 0) {
        width_ = egl_.width();
    }
    if (egl_.height() > 0) {
        height_ = egl_.height();
    }
    if (!fitted_) {
        fitToScreen();
    } else {
        clampCamera();
    }
}

void CanvasView::onSurfaceDestroyed() {
    // The EGL context is about to be destroyed; GL objects go with it.
    renderer_.forget();
    egl_.shutdown();
    if (window_ != nullptr) {
        ANativeWindow_release(window_);
        window_ = nullptr;
    }
    ready_ = false;
    fitted_ = false;
    panning_ = false;
    pinching_ = false;
}

void CanvasView::onTouch(int action, int pointerCount,
                         float x0, float y0, float x1, float y1) {
    switch (action) {
        case kActionDown:
            panning_ = true;
            pinching_ = false;
            lastX_ = x0;
            lastY_ = y0;
            break;

        case kActionPointerDown:
            if (pointerCount >= 2) {
                const float midX = (x0 + x1) * 0.5f;
                const float midY = (y0 + y1) * 0.5f;
                float distance = std::hypot(x1 - x0, y1 - y0);
                if (distance < 1.0f) {
                    distance = 1.0f;
                }
                pinching_ = true;
                panning_ = false;
                pinchStartDistance_ = distance;
                pinchStartScale_ = camera_.scale;
                // Paper-space point under the pinch midpoint stays put.
                pinchAnchorX_ = (midX - camera_.offsetX) / camera_.scale;
                pinchAnchorY_ = (midY - camera_.offsetY) / camera_.scale;
            }
            break;

        case kActionMove:
            if (pinching_ && pointerCount >= 2) {
                const float midX = (x0 + x1) * 0.5f;
                const float midY = (y0 + y1) * 0.5f;
                const float distance = std::hypot(x1 - x0, y1 - y0);
                float scale = pinchStartScale_ * (distance / pinchStartDistance_);
                scale = std::clamp(scale, kMinScale, kMaxScale);
                camera_.scale = scale;
                camera_.offsetX = midX - pinchAnchorX_ * scale;
                camera_.offsetY = midY - pinchAnchorY_ * scale;
                clampCamera();
            } else if (panning_) {
                camera_.offsetX += x0 - lastX_;
                camera_.offsetY += y0 - lastY_;
                lastX_ = x0;
                lastY_ = y0;
                clampCamera();
            }
            break;

        case kActionPointerUp:
            if (pointerCount <= 0) {
                panning_ = false;
                pinching_ = false;
            } else if (pointerCount == 1) {
                // One finger remains: continue as a pan from that finger.
                pinching_ = false;
                panning_ = true;
                lastX_ = x0;
                lastY_ = y0;
            }
            break;

        case kActionUp:
        case kActionCancel:
            panning_ = false;
            pinching_ = false;
            break;

        default:
            break;
    }
}

void CanvasView::draw() {
    if (!ready_ || !egl_.valid()) {
        return;
    }
    if (!egl_.makeCurrent()) {
        return;
    }
    renderer_.draw(width_, height_, kPaperWidth, kPaperHeight,
                   camera_.scale, camera_.offsetX, camera_.offsetY);
    egl_.swap();
}

void CanvasView::fitToScreen() {
    if (width_ <= 0 || height_ <= 0) {
        return;
    }
    const float scaleX = static_cast<float>(width_) / kPaperWidth;
    const float scaleY = static_cast<float>(height_) / kPaperHeight;
    camera_.scale = std::min(scaleX, scaleY) * 0.92f;
    camera_.offsetX = (static_cast<float>(width_) - kPaperWidth * camera_.scale) * 0.5f;
    camera_.offsetY = (static_cast<float>(height_) - kPaperHeight * camera_.scale) * 0.5f;
    fitted_ = true;
}

void CanvasView::clampCamera() {
    if (width_ <= 0 || height_ <= 0) {
        return;
    }
    const float paperW = kPaperWidth * camera_.scale;
    const float paperH = kPaperHeight * camera_.scale;
    const float margin = 96.0f;

    if (paperW <= static_cast<float>(width_)) {
        camera_.offsetX = (static_cast<float>(width_) - paperW) * 0.5f;
    } else {
        camera_.offsetX = std::clamp(camera_.offsetX,
                                     static_cast<float>(width_) - paperW - margin,
                                     margin);
    }

    if (paperH <= static_cast<float>(height_)) {
        camera_.offsetY = (static_cast<float>(height_) - paperH) * 0.5f;
    } else {
        camera_.offsetY = std::clamp(camera_.offsetY,
                                     static_cast<float>(height_) - paperH - margin,
                                     margin);
    }
}
