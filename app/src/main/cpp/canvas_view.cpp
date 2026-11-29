#include "canvas_view.h"

#include <algorithm>
#include <chrono>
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

constexpr float kHalfPi = 1.5707963267948966f;
constexpr float kSnapTolerance = 0.0872665f;  // 5 degrees

/** Snaps to 0 / 90 / 180 / 270 when the user is within 5 degrees of it. */
float snapAngle(float angle) {
    const float nearest = std::round(angle / kHalfPi) * kHalfPi;
    return (std::fabs(angle - nearest) < kSnapTolerance) ? nearest : angle;
}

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
    transforming_ = false;
}

void CanvasView::setTool(int tool) {
    navigationTool_ = (tool == 0);
    if (!navigationTool_) {
        panning_ = false;
    }
}

bool CanvasView::onTouch(int action, int pointerCount,
                         float x0, float y0, float x1, float y1) {
    switch (action) {
        case kActionDown:
            transforming_ = false;
            panning_ = navigationTool_;
            lastX_ = x0;
            lastY_ = y0;
            return false;

        case kActionPointerDown:
            if (pointerCount >= 2) {
                beginTransform(x0, y0, x1, y1);
                return false;
            }
            return false;

        case kActionMove:
            if (transforming_ && pointerCount >= 2) {
                return updateTransform(x0, y0, x1, y1);
            }
            if (panning_) {
                const float dx = x0 - lastX_;
                const float dy = y0 - lastY_;
                if (dx == 0.0f && dy == 0.0f) {
                    return false;
                }
                camera_.centerX += dx;
                camera_.centerY += dy;
                lastX_ = x0;
                lastY_ = y0;
                clampCamera();
                return true;
            }
            return false;

        case kActionPointerUp:
            if (pointerCount <= 0) {
                panning_ = false;
                transforming_ = false;
            } else if (pointerCount == 1) {
                // One finger left: hand control back to the active tool.
                transforming_ = false;
                panning_ = navigationTool_;
                lastX_ = x0;
                lastY_ = y0;
            }
            return false;

        case kActionUp:
            panning_ = false;
            transforming_ = false;
            return handleTap(x0, y0);

        case kActionCancel:
            panning_ = false;
            transforming_ = false;
            return false;

        default:
            return false;
    }
}

void CanvasView::beginTransform(float x0, float y0, float x1, float y1) {
    float distance = std::hypot(x1 - x0, y1 - y0);
    if (distance < 1.0f) {
        distance = 1.0f;
    }
    const float midX = (x0 + x1) * 0.5f;
    const float midY = (y0 + y1) * 0.5f;

    transforming_ = true;
    panning_ = false;
    startDistance_ = distance;
    startGestureAngle_ = std::atan2(y1 - y0, x1 - x0);
    startScale_ = camera_.scale;
    startCameraAngle_ = camera_.angle;
    screenToPaper(midX, midY, anchorPaperX_, anchorPaperY_);
}

bool CanvasView::updateTransform(float x0, float y0, float x1, float y1) {
    const float distance = std::max(std::hypot(x1 - x0, y1 - y0), 0.5f);
    const float midX = (x0 + x1) * 0.5f;
    const float midY = (y0 + y1) * 0.5f;
    const float gestureAngle = std::atan2(y1 - y0, x1 - x0);

    float scale = startScale_ * (distance / startDistance_);
    scale = std::clamp(scale, kMinScale, kMaxScale);

    float angle = startCameraAngle_ + (gestureAngle - startGestureAngle_);
    angle = snapAngle(angle);

    // Keep the paper point that started under the midpoint under the midpoint.
    const float dx = (anchorPaperX_ - kPaperWidth * 0.5f) * scale;
    const float dy = (anchorPaperY_ - kPaperHeight * 0.5f) * scale;
    const float c = std::cos(angle);
    const float s = std::sin(angle);

    camera_.scale = scale;
    camera_.angle = angle;
    camera_.centerX = midX - (dx * c - dy * s);
    camera_.centerY = midY - (dx * s + dy * c);
    clampCamera();
    return true;
}

bool CanvasView::handleTap(float x, float y) {
    if (!navigationTool_) {
        return false;
    }
    const long long now = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
    const float dx = x - lastTapX_;
    const float dy = y - lastTapY_;
    constexpr float kDoubleTapSlop = 80.0f;
    constexpr long long kDoubleTapMs = 320;

    if (now - lastTapMs_ < kDoubleTapMs && dx * dx + dy * dy < kDoubleTapSlop * kDoubleTapSlop) {
        fitToScreen();
        lastTapMs_ = 0;
        return true;
    }
    lastTapMs_ = now;
    lastTapX_ = x;
    lastTapY_ = y;
    return false;
}

void CanvasView::fitToScreen() {
    if (width_ <= 0 || height_ <= 0) {
        return;
    }
    const float scaleX = static_cast<float>(width_) / kPaperWidth;
    const float scaleY = static_cast<float>(height_) / kPaperHeight;
    camera_.scale = std::min(scaleX, scaleY) * 0.92f;
    camera_.angle = 0.0f;
    camera_.centerX = static_cast<float>(width_) * 0.5f;
    camera_.centerY = static_cast<float>(height_) * 0.5f;
    fitted_ = true;
}

void CanvasView::clampCamera() {
    if (width_ <= 0 || height_ <= 0) {
        return;
    }
    // Keep the paper's bounding circle overlapping the screen, but allow the
    // centre to travel far off-screen when zoomed in so edges stay reachable.
    const float halfDiag = 0.5f * std::sqrt(kPaperWidth * kPaperWidth +
                                            kPaperHeight * kPaperHeight) * camera_.scale;
    const float maxDistance = halfDiag + 0.25f * std::min(static_cast<float>(width_),
                                                          static_cast<float>(height_));

    const float nearestX = std::clamp(camera_.centerX, 0.0f, static_cast<float>(width_));
    const float nearestY = std::clamp(camera_.centerY, 0.0f, static_cast<float>(height_));
    const float dx = camera_.centerX - nearestX;
    const float dy = camera_.centerY - nearestY;
    const float distance = std::sqrt(dx * dx + dy * dy);

    if (distance > maxDistance && distance > 0.0001f) {
        const float k = maxDistance / distance;
        camera_.centerX = nearestX + dx * k;
        camera_.centerY = nearestY + dy * k;
    }
}

void CanvasView::paperToScreen(float px, float py, float& sx, float& sy) const {
    const float dx = (px - kPaperWidth * 0.5f) * camera_.scale;
    const float dy = (py - kPaperHeight * 0.5f) * camera_.scale;
    const float c = std::cos(camera_.angle);
    const float s = std::sin(camera_.angle);
    sx = camera_.centerX + dx * c - dy * s;
    sy = camera_.centerY + dx * s + dy * c;
}

void CanvasView::screenToPaper(float sx, float sy, float& px, float& py) const {
    const float dx = sx - camera_.centerX;
    const float dy = sy - camera_.centerY;
    const float c = std::cos(camera_.angle);
    const float s = std::sin(camera_.angle);
    const float rx = dx * c + dy * s;
    const float ry = -dx * s + dy * c;
    const float scale = camera_.scale > 0.0001f ? camera_.scale : 0.0001f;
    px = rx / scale + kPaperWidth * 0.5f;
    py = ry / scale + kPaperHeight * 0.5f;
}

void CanvasView::draw() {
    if (!ready_ || !egl_.valid()) {
        return;
    }
    if (!egl_.makeCurrent()) {
        return;
    }
    renderer_.draw(width_, height_, kPaperWidth, kPaperHeight,
                   camera_.scale, camera_.angle,
                   camera_.centerX, camera_.centerY);
    egl_.swap();
}
