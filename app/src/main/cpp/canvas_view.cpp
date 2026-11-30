#include "canvas_view.h"

#include "gif_encoder.h"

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

constexpr uint32_t kAccentColour = 0xFFF5325Bu;

/** Snaps to 0 / 90 / 180 / 270 when the user is within 5 degrees of it. */
float snapAngle(float angle) {
    const float nearest = std::round(angle / kHalfPi) * kHalfPi;
    return (std::fabs(angle - nearest) < kSnapTolerance) ? nearest : angle;
}

float distanceToSegment(float px, float py,
                        const cosmos::Point& a, const cosmos::Point& b) {
    const float dx = b.x - a.x;
    const float dy = b.y - a.y;
    const float lengthSquared = dx * dx + dy * dy;
    if (lengthSquared < 0.000001f) {
        return std::hypot(px - a.x, py - a.y);
    }
    float t = ((px - a.x) * dx + (py - a.y) * dy) / lengthSquared;
    t = std::clamp(t, 0.0f, 1.0f);
    const float cx = a.x + t * dx;
    const float cy = a.y + t * dy;
    return std::hypot(px - cx, py - cy);
}

bool pointInPolygon(float px, float py, const std::vector<cosmos::Point>& poly) {
    bool inside = false;
    const size_t count = poly.size();
    if (count < 3) {
        return false;
    }
    for (size_t i = 0, j = count - 1; i < count; j = i++) {
        const float xi = poly[i].x;
        const float yi = poly[i].y;
        const float xj = poly[j].x;
        const float yj = poly[j].y;
        const bool crosses = ((yi > py) != (yj > py)) &&
                             (px < (xj - xi) * (py - yi) / (yj - yi) + xi);
        if (crosses) {
            inside = !inside;
        }
    }
    return inside;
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
        status_ = 1;
        return;
    }

    // A missing shader pass degrades the picture; it must never stop the
    // surface from being drawn at all.
    if (!renderer_.init()) {
        LOGE("renderer degraded, error=%d", renderer_.lastError());
        // 1 = EGL, then 2 = paper shader, 3 = ink shader.
        status_ = 1 + renderer_.lastError();
    } else {
        status_ = 0;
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
    status_ = 0;
    panning_ = false;
    transforming_ = false;
    toolGesture_ = false;
    drawing_ = false;
    erasing_ = false;
    lassoing_ = false;
}

void CanvasView::setTool(int tool) {
    if (tool_ != tool && tool_ == kToolPen && pendingPath_.size() >= 2) {
        // Leaving the pen finishes the path as an editable vector stroke.
        commitPen(false);
    }
    tool_ = tool;
    navigationTool_ = (tool == kToolPan);
    if (!navigationTool_) {
        panning_ = false;
    }
    cancelToolGesture();
    nodeDragging_ = false;
    if (navigationTool_) {
        selection_.clear();
        overlayKind_ = kOverlayNone;
        buildOverlay();
    }
}

void CanvasView::setBrush(float width, float opacity, uint32_t color) {
    brushWidth_ = std::clamp(width, 1.0f, 400.0f);
    brushOpacity_ = std::clamp(opacity, 0.02f, 1.0f);
    brushColor_ = color;
}

void CanvasView::setBrushStyle(float hardness, float taper) {
    brushHardness_ = std::clamp(hardness, 0.0f, 1.0f);
    brushTaper_ = std::clamp(taper, 0.0f, 1.0f);
    renderer_.setHardness(brushHardness_);
}

void CanvasView::setTuning(float stabilizer, float pressureAmount, bool simplify,
                           bool snap, float snapRadiusPx,
                           bool taperStart, bool taperEnd, float taperAmount,
                           bool fill) {
    stabilizer_ = std::clamp(stabilizer, 0.0f, 0.95f);
    pressureAmount_ = std::clamp(pressureAmount, 0.0f, 1.0f);
    simplifyEnabled_ = simplify;
    snapEnabled_ = snap;
    snapRadiusPx_ = std::clamp(snapRadiusPx, 4.0f, 120.0f);
    taperStart_ = taperStart;
    taperEnd_ = taperEnd;
    taperAmount_ = std::clamp(taperAmount, 0.0f, 1.0f);
    fillEnabled_ = fill;
}

void CanvasView::setInsets(int left, int top, int right, int bottom) {
    if (left == insetLeft_ && top == insetTop_ &&
        right == insetRight_ && bottom == insetBottom_) {
        return;
    }
    const int previousLeft = insetLeft_;
    const int previousRight = insetRight_;
    const int previousBottom = insetBottom_;
    insetLeft_ = left;
    insetTop_ = top;
    insetRight_ = right;
    insetBottom_ = bottom;
    if (!ready_ || width_ <= 0 || height_ <= 0) {
        return;
    }
    if (!fitted_) {
        fitToScreen();
        return;
    }
    // Panels opening must not reset the user's zoom. Shift the centre by half
    // the change so the visible canvas area stays put.
    camera_.centerX += static_cast<float>((left - right) - (previousLeft - previousRight)) * 0.5f;
    camera_.centerY += static_cast<float>(bottom - previousBottom) * 0.5f;
    clampCamera();
}

bool CanvasView::onTouch(int action, int pointerCount,
                         float x0, float y0, float x1, float y1, float pressure) {
    switch (action) {
        case kActionDown:
            transforming_ = false;
            stabX_ = x0;
            stabY_ = y0;
            lastDrawScreenX_ = x0;
            lastDrawScreenY_ = y0;
            if (navigationTool_) {
                panning_ = true;
                lastX_ = x0;
                lastY_ = y0;
                return false;
            }
            return beginToolGesture(x0, y0, pressure);

        case kActionPointerDown:
            if (pointerCount >= 2) {
                if (toolGesture_) {
                    cancelToolGesture();
                }
                beginTransform(x0, y0, x1, y1);
                return true;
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
            if (drawing_) {
                // Moving-average stabilizer, in screen pixels: the reference
                // freehand tools use the same 0.5..0.95 blend range.
                stabX_ += (x0 - stabX_) * (1.0f - stabilizer_);
                stabY_ += (y0 - stabY_) * (1.0f - stabilizer_);
                const float dx = stabX_ - lastDrawScreenX_;
                const float dy = stabY_ - lastDrawScreenY_;
                float px = 0.0f;
                float py = 0.0f;
                screenToPaper(stabX_, stabY_, px, py);
                if (dx * dx + dy * dy > 9.0f) {
                    addStrokePoint(px, py, pressure);
                    lastDrawScreenX_ = stabX_;
                    lastDrawScreenY_ = stabY_;
                } else if (!activeStroke_.points.empty()) {
                    // Keep the live preview under the steady point without
                    // multiplying anchors.
                    cosmos::Point& last = activeStroke_.points.back();
                    last.x = px;
                    last.y = py;
                    last.pressure = std::clamp(pressure, 0.0f, 1.0f);
                }
                return true;
            }
            if (toolGesture_) {
                return continueToolGesture(x0, y0, pressure);
            }
            return false;

        case kActionPointerUp:
            if (pointerCount <= 0) {
                panning_ = false;
                transforming_ = false;
                if (toolGesture_) {
                    cancelToolGesture();
                    return true;
                }
            } else if (pointerCount == 1) {
                // One finger left: hand control back to the active tool.
                transforming_ = false;
                panning_ = navigationTool_;
                lastX_ = x0;
                lastY_ = y0;
            }
            return false;

        case kActionUp:
            if (toolGesture_) {
                panning_ = false;
                transforming_ = false;
                return endToolGesture();
            }
            panning_ = false;
            transforming_ = false;
            return handleTap(x0, y0);

        case kActionCancel:
            cancelToolGesture();
            panning_ = false;
            transforming_ = false;
            return true;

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
    startYaw_ = yaw_;
    startPitch_ = pitch_;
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

    if (orbitMode_) {
        // Two fingers become camera orbit: twist = yaw, pinch = tilt/pitch.
        camera_.scale = startScale_;
        camera_.angle = startCameraAngle_;
        yaw_ = startYaw_ + (gestureAngle - startGestureAngle_);
        pitch_ = std::clamp(startPitch_ + (distance / startDistance_ - 1.0f) * 0.8f,
                            -1.25f, 1.25f);
        camera_.centerX = midX;
        camera_.centerY = midY;
        return true;
    }

    // Keep the paper point that started under the midpoint under the midpoint.
    const float dx = (anchorPaperX_ - document_.width * 0.5f) * scale;
    const float dy = (anchorPaperY_ - document_.height * 0.5f) * scale;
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
    const float availableWidth =
        std::max(1.0f, static_cast<float>(width_ - insetLeft_ - insetRight_));
    const float availableHeight =
        std::max(1.0f, static_cast<float>(height_ - insetTop_ - insetBottom_));
    const float scaleX = availableWidth / document_.width;
    const float scaleY = availableHeight / document_.height;
    camera_.scale = std::min(scaleX, scaleY) * 0.92f;
    camera_.angle = 0.0f;
    camera_.centerX = static_cast<float>(insetLeft_) + availableWidth * 0.5f;
    camera_.centerY = static_cast<float>(insetTop_) + availableHeight * 0.5f;
    fitted_ = true;
}

void CanvasView::clampCamera() {
    if (width_ <= 0 || height_ <= 0) {
        return;
    }
    // Keep the paper's bounding circle overlapping the screen, but allow the
    // centre to travel far off-screen when zoomed in so edges stay reachable.
    const float halfDiag = 0.5f * std::sqrt(document_.width * document_.width +
                                            document_.height * document_.height) * camera_.scale;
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
    const float dx = (px - document_.width * 0.5f) * camera_.scale;
    const float dy = (py - document_.height * 0.5f) * camera_.scale;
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
    px = rx / scale + document_.width * 0.5f;
    py = ry / scale + document_.height * 0.5f;
}

// ---------------------------------------------------------------- tool gestures

bool CanvasView::beginToolGesture(float sx, float sy, float pressure) {
    float px = 0.0f;
    float py = 0.0f;
    screenToPaper(sx, sy, px, py);

    switch (tool_) {
        case kToolPencil:
        case kToolBrush:
        case kToolMarker:
            toolGesture_ = true;
            beginStroke(px, py, pressure);
            return true;

        case kToolEraser:
            toolGesture_ = true;
            erasing_ = true;
            eraseEdited_ = false;
            eraserPath_.clear();
            eraserPath_.push_back({px, py, 1.0f, 0});
            eraseAlong(px, py);
            return true;

        case kToolLasso:
            toolGesture_ = true;
            lassoing_ = true;
            overlayKind_ = kOverlayLasso;
            lassoPath_.clear();
            selection_.clear();
            lassoPath_.push_back({px, py, 1.0f, 0});
            buildOverlay();
            return true;

        case kToolEyedropper: {
            const uint32_t sampled = sampleColour(px, py);
            if (sampled != 0u) {
                brushColor_ = sampled;
            }
            toolGesture_ = false;
            return false;
        }

        case kToolFill:
            toolGesture_ = false;
            return fillAt(px, py);

        case kToolPoint:
            toolGesture_ = false;
            return addPointAt(px, py);

        case kToolTransform:
            toolGesture_ = true;
            beginTransformStroke(px, py);
            return true;

        case kToolCurvature:
            toolGesture_ = true;
            beginCurvature(px, py);
            return true;

        case kToolPen:
            toolGesture_ = true;
            beginPen(px, py);
            return true;

        case kToolNode:
            toolGesture_ = true;
            beginNodeEdit(px, py);
            return true;

        case kToolRect:
        case kToolEllipse:
        case kToolLine:
            toolGesture_ = true;
            beginShape(px, py);
            return true;

        default:
            toolGesture_ = false;
            return false;
    }
}

bool CanvasView::continueToolGesture(float sx, float sy, float pressure) {
    float px = 0.0f;
    float py = 0.0f;
    screenToPaper(sx, sy, px, py);

    if (drawing_) {
        addStrokePoint(px, py, pressure);
        return true;
    }
    if (erasing_) {
        const float dx = px - eraserPath_.back().x;
        const float dy = py - eraserPath_.back().y;
        if (dx * dx + dy * dy < 4.0f) {
            return false;
        }
        eraserPath_.push_back({px, py, 1.0f, 0});
        eraseAlong(px, py);
        return true;
    }
    if (lassoing_) {
        lassoPath_.push_back({px, py, 1.0f, 0});
        buildOverlay();
        return true;
    }
    if (penDragging_) {
        updatePen(px, py);
        return true;
    }
    if (nodeDragging_) {
        updateNodeEdit(px, py);
        return true;
    }
    if (shaping_) {
        updateShape(px, py);
        return true;
    }
    if (editingStroke_ && tool_ == kToolTransform) {
        updateTransformStroke(px, py);
        return true;
    }
    if (editingStroke_ && tool_ == kToolCurvature) {
        updateCurvature(px, py);
        return true;
    }
    return false;
}

bool CanvasView::endToolGesture() {
    bool changed = false;

    if (drawing_) {
        commitStroke();
        changed = true;
    }
    if (erasing_) {
        erasing_ = false;
        eraserPath_.clear();
        changed = true;
    }
    if (lassoing_) {
        lassoing_ = false;
        updateLassoSelection();
        lassoPath_.clear();
        overlayKind_ = selection_.empty() ? kOverlayNone : kOverlaySelection;
        buildOverlay();
        changed = true;
    }
    if (penDragging_) {
        // A drag finished a handle; the path stays open for the next anchor.
        penDragging_ = false;
        changed = true;
    }
    if (nodeDragging_) {
        nodeDragging_ = false;
        changed = true;
    }
    if (shaping_) {
        commitShape();
        changed = true;
    }
    if (editingStroke_) {
        editingStroke_ = false;
        changed = true;
    }

    toolGesture_ = false;
    return changed;
}

void CanvasView::cancelToolGesture() {
    drawing_ = false;
    activeStroke_.points.clear();
    erasing_ = false;
    eraserPath_.clear();
    lassoing_ = false;
    lassoPath_.clear();
    penDragging_ = false;
    nodeDragging_ = false;
    shaping_ = false;
    toolGesture_ = false;
    buildOverlay();
}

// --------------------------------------------------------------------- strokes

void CanvasView::beginStroke(float px, float py, float pressure) {
    activeStroke_ = cosmos::Stroke();
    activeStroke_.id = document_.newId();
    activeStroke_.brush = static_cast<uint32_t>(tool_);
    activeStroke_.color = brushColor_;
    activeStroke_.fillColor = brushFillColor_;
    activeStroke_.width = brushWidth_;
    activeStroke_.opacity = brushOpacity_;
    activeStroke_.strokeEnabled = strokeEnabled_;
    activeStroke_.pressureAmount = pressureAmount_;
    activeStroke_.taperStart = taperStart_;
    activeStroke_.taperEnd = taperEnd_;
    activeStroke_.taperAmount = taperAmount_;
    addStrokePoint(px, py, pressure);
    drawing_ = true;
}

void CanvasView::addStrokePoint(float px, float py, float pressure) {
    if (!activeStroke_.points.empty()) {
        const cosmos::Point& last = activeStroke_.points.back();
        const float dx = px - last.x;
        const float dy = py - last.y;
        if (dx * dx + dy * dy < 2.25f) {
            return;
        }
    }
    cosmos::Point point;
    point.x = px;
    point.y = py;
    point.pressure = std::clamp(pressure, 0.0f, 1.0f);
    point.id = document_.newId();
    activeStroke_.points.push_back(point);
}

void CanvasView::commitStroke() {
    drawing_ = false;
    if (activeStroke_.points.empty()) {
        return;
    }

    cosmos::Stroke stroke = activeStroke_;
    if (simplifyEnabled_ && stroke.points.size() >= 3) {
        cosmos::smoothStroke(stroke, 1);
        const float tolerance = 2.0f / std::max(camera_.scale, 0.02f);
        cosmos::simplifyStroke(stroke, tolerance);
    }

    if (snapEnabled_ && stroke.points.size() >= 4) {
        const cosmos::Point& first = stroke.points.front();
        const cosmos::Point& last = stroke.points.back();
        const float radius = snapRadiusPx_ / std::max(camera_.scale, 0.02f);
        if (std::hypot(first.x - last.x, first.y - last.y) <= radius) {
            stroke.closed = true;
            stroke.points.pop_back();  // welded endpoint, id retired
            stroke.filled = fillEnabled_;
        }
    }
    if (stroke.closed && fillEnabled_) {
        stroke.filled = true;
    }

    // Weld: snap a free end onto another stroke's endpoint or edge, like the
    // reference Transform/Add Point auto-weld (radius in screen pixels).
    if (!stroke.closed && snapEnabled_ && !stroke.points.empty()) {
        const auto& layers = document_.activeStrokes();
        const float weld = snapRadiusPx_ / std::max(camera_.scale, 0.02f);
        cosmos::Point& end = stroke.points.back();
        for (const auto& other : layers) {
            if (other.points.empty()) {
                continue;
            }
            bool welded = false;
            for (const auto& target : other.points) {
                if (std::hypot(end.x - target.x, end.y - target.y) <= weld) {
                    end.x = target.x;
                    end.y = target.y;
                    welded = true;
                    break;
                }
            }
            if (!welded) {
                for (size_t p = 0; p + 1 < other.points.size(); ++p) {
                    const cosmos::Point& a = other.points[p];
                    const cosmos::Point& b = other.points[p + 1];
                    if (distanceToSegment(end.x, end.y, a, b) <= weld) {
                        const float dx = b.x - a.x;
                        const float dy = b.y - a.y;
                        const float len2 = dx * dx + dy * dy;
                        const float t = len2 > 0.0f
                            ? std::clamp(((end.x - a.x) * dx + (end.y - a.y) * dy) / len2, 0.0f, 1.0f)
                            : 0.0f;
                        end.x = a.x + dx * t;
                        end.y = a.y + dy * t;
                        welded = true;
                        break;
                    }
                }
            }
            if (welded) {
                break;
            }
        }
    }

    document_.beginEdit();
    document_.activeStrokes().push_back(stroke);
    activeStroke_.points.clear();
}

void CanvasView::cutStrokeAt(size_t index, float px, float py, float radius) {
    auto& strokes = document_.activeStrokes();
    if (index >= strokes.size()) {
        return;
    }
    const cosmos::Stroke source = strokes[index];
    const size_t n = source.points.size();
    if (n < 2) {
        return;
    }

    // Sample each edge finely, like the reference tool's traced eraser mask.
    // Existing points keep their ids; inserted intersection points get new
    // stable ids. Points inside the eraser circle are dropped; the survivors
    // become separate vector pieces.
    std::vector<cosmos::Point> dense;
    const size_t edges = source.closed ? n : n - 1;
    for (size_t i = 0; i < edges; ++i) {
        const cosmos::Point& a = source.points[i];
        const cosmos::Point& b = source.points[(i + 1) % n];
        dense.push_back(a);
        const float len = std::hypot(b.x - a.x, b.y - a.y);
        const int steps = std::clamp(static_cast<int>(std::ceil(len / 2.0f)), 1, 256);
        for (int k = 1; k < steps; ++k) {
            const float t = static_cast<float>(k) / steps;
            cosmos::Point mid;
            mid.x = a.x + (b.x - a.x) * t;
            mid.y = a.y + (b.y - a.y) * t;
            mid.pressure = a.pressure + (b.pressure - a.pressure) * t;
            mid.id = document_.newId();
            dense.push_back(mid);
        }
    }
    if (!source.closed) {
        dense.push_back(source.points.back());
    }

    std::vector<bool> erased(dense.size(), false);
    bool any = false;
    for (size_t i = 0; i < dense.size(); ++i) {
        erased[i] = std::hypot(dense[i].x - px, dense[i].y - py) <= radius;
        any = any || erased[i];
    }
    if (!any) {
        return;
    }

    std::vector<cosmos::Stroke> pieces;
    auto pushRun = [&](size_t first, size_t last) {
        if (last <= first) {
            return;
        }
        cosmos::Stroke piece = source;
        piece.id = 0;
        piece.closed = false;
        piece.filled = false;
        piece.points.assign(dense.begin() + static_cast<long>(first),
                            dense.begin() + static_cast<long>(last + 1));
        cosmos::simplifyStroke(piece, 1.5f);
        if (piece.points.size() >= 2) {
            pieces.push_back(piece);
        }
    };

    size_t first = 0;
    for (size_t i = 0; i < dense.size(); ++i) {
        if (erased[i]) {
            if (i > first) pushRun(first, i - 1);
            first = i + 1;
        }
    }
    if (first < dense.size()) {
        pushRun(first, dense.size() - 1);
    }

    strokes.erase(strokes.begin() + static_cast<long>(index));
    for (auto& piece : pieces) {
        piece.id = document_.newId();
        strokes.push_back(piece);
    }
}

void CanvasView::eraseAlong(float px, float py) {
    const float radius = std::max(brushWidth_ * 0.5f, 4.0f);
    auto& strokes = document_.activeStrokes();

    std::vector<size_t> hits;
    for (size_t i = 0; i < strokes.size(); ++i) {
        const auto& points = strokes[i].points;
        if (points.empty()) {
            continue;
        }
        bool hit = false;
        if (points.size() == 1) {
            hit = std::hypot(points[0].x - px, points[0].y - py) <= radius;
        } else {
            for (size_t p = 0; p + 1 < points.size() && !hit; ++p) {
                hit = distanceToSegment(px, py, points[p], points[p + 1]) <= radius;
            }
        }
        if (hit) {
            hits.push_back(i);
        }
    }

    if (hits.empty()) {
        return;
    }
    if (!eraseEdited_) {
        document_.beginEdit();
        eraseEdited_ = true;
    }
    // SS Eraser+ cuts a shape into pieces instead of deleting the whole stroke.
    for (auto it = hits.rbegin(); it != hits.rend(); ++it) {
        cutStrokeAt(*it, px, py, radius);
    }
}

void CanvasView::updateLassoSelection() {
    selection_.clear();
    overlayKind_ = kOverlayNone;
    if (lassoPath_.size() < 3) {
        return;
    }
    for (const auto& stroke : document_.activeStrokes()) {
        if (stroke.points.empty()) {
            continue;
        }
        float sumX = 0.0f;
        float sumY = 0.0f;
        for (const auto& point : stroke.points) {
            sumX += point.x;
            sumY += point.y;
        }
        const float cx = sumX / static_cast<float>(stroke.points.size());
        const float cy = sumY / static_cast<float>(stroke.points.size());
        if (pointInPolygon(cx, cy, lassoPath_)) {
            selection_.push_back(stroke.id);
        }
    }
    if (!selection_.empty()) {
        overlayKind_ = kOverlaySelection;
    }
}

void CanvasView::buildOverlay() {
    hasOverlay_ = false;
    overlay_ = cosmos::Stroke();
    overlay_.color = kAccentColour;
    overlay_.width = 2.2f / std::max(camera_.scale, 0.02f);
    overlay_.opacity = 1.0f;
    overlay_.closed = false;

    if (overlayKind_ == kOverlayShape && shaping_) {
        overlay_ = shapeStroke();
        overlay_.color = kAccentColour;
        overlay_.width = 2.2f / std::max(camera_.scale, 0.02f);
        overlay_.opacity = 0.9f;
        hasOverlay_ = true;
        return;
    }
    if (overlayKind_ == kOverlayPen && !pendingPath_.empty()) {
        overlay_.points = pendingPath_;
        hasOverlay_ = true;
        return;
    }
    if (lassoing_ && lassoPath_.size() >= 2) {
        overlay_.points = lassoPath_;
        hasOverlay_ = true;
        return;
    }
    if (selection_.empty()) {
        return;
    }

    // Selection bounds as a closed rectangle.
    float minX = 1e9f;
    float minY = 1e9f;
    float maxX = -1e9f;
    float maxY = -1e9f;
    for (const auto& stroke : document_.activeStrokes()) {
        bool selected = false;
        for (uint32_t id : selection_) {
            if (id == stroke.id) {
                selected = true;
                break;
            }
        }
        if (!selected) {
            continue;
        }
        for (const auto& point : stroke.points) {
            minX = std::min(minX, point.x);
            minY = std::min(minY, point.y);
            maxX = std::max(maxX, point.x);
            maxY = std::max(maxY, point.y);
        }
    }
    if (maxX < minX) {
        return;
    }

    const float pad = 12.0f / std::max(camera_.scale, 0.02f);
    minX -= pad;
    minY -= pad;
    maxX += pad;
    maxY += pad;

    auto add = [&](float x, float y) {
        cosmos::Point point;
        point.x = x;
        point.y = y;
        point.pressure = 0.5f;
        point.id = 0;
        overlay_.points.push_back(point);
    };
    add(minX, minY);
    add(maxX, minY);
    add(maxX, maxY);
    add(minX, maxY);
    add(minX, minY);
    hasOverlay_ = true;
}

uint32_t CanvasView::sampleColour(float px, float py) const {
    uint32_t best = 0u;
    float bestDistance = 1e9f;
    for (const auto& stroke : document_.activeStrokes()) {
        for (const auto& point : stroke.points) {
            const float distance = std::hypot(point.x - px, point.y - py);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = stroke.color;
            }
        }
    }
    return best;
}

bool CanvasView::fillAt(float px, float py) {
    // Topmost closed shape wins, like a bucket fill on a stack of cut-outs.
    auto& strokes = document_.activeStrokes();
    for (size_t i = strokes.size(); i > 0; --i) {
        cosmos::Stroke& stroke = strokes[i - 1];
        if (!stroke.closed || stroke.points.size() < 3) {
            continue;
        }
        if (pointInPolygon(px, py, stroke.points)) {
            document_.beginEdit();
            stroke.filled = !stroke.filled;
            return true;
        }
    }
    return false;
}

bool CanvasView::addPointAt(float px, float py) {
    auto& strokes = document_.activeStrokes();
    float best = 24.0f / std::max(camera_.scale, 0.02f);
    size_t bestStroke = 0;
    size_t bestSegment = 0;
    float bestT = 0.0f;
    bool found = false;

    for (size_t s = 0; s < strokes.size(); ++s) {
        const auto& points = strokes[s].points;
        const size_t count = strokes[s].closed ? points.size() : points.size() - 1;
        for (size_t i = 0; i < count && i + 1 < points.size(); ++i) {
            const cosmos::Point& a = points[i];
            const cosmos::Point& b = points[(i + 1) % points.size()];
            const float dx = b.x - a.x;
            const float dy = b.y - a.y;
            const float len2 = dx * dx + dy * dy;
            if (len2 < 0.000001f) continue;
            float t = ((px - a.x) * dx + (py - a.y) * dy) / len2;
            t = std::clamp(t, 0.0f, 1.0f);
            const float d = std::hypot(px - (a.x + t * dx), py - (a.y + t * dy));
            if (d < best) {
                best = d;
                bestStroke = s;
                bestSegment = i;
                bestT = t;
                found = true;
            }
        }
    }
    if (!found) {
        return false;
    }

    const auto& points = strokes[bestStroke].points;
    const cosmos::Point& a = points[bestSegment];
    const cosmos::Point& b = points[(bestSegment + 1) % points.size()];
    cosmos::Point point;
    point.x = a.x + (b.x - a.x) * bestT;
    point.y = a.y + (b.y - a.y) * bestT;
    point.pressure = a.pressure + (b.pressure - a.pressure) * bestT;
    point.id = document_.newId();

    document_.beginEdit();
    strokes[bestStroke].points.insert(
        strokes[bestStroke].points.begin() + static_cast<long>(bestSegment) + 1, point);
    return true;
}

bool CanvasView::hitTestStroke(float px, float py, size_t& index) const {
    const float radius = 24.0f / std::max(camera_.scale, 0.02f);
    const auto& strokes = document_.activeStrokes();
    float best = radius;
    bool found = false;
    for (size_t i = strokes.size(); i > 0; --i) {
        const auto& points = strokes[i - 1].points;
        const size_t count = strokes[i - 1].closed ? points.size() : points.size() - 1;
        for (size_t p = 0; p < count && p + 1 < points.size(); ++p) {
            const float d = distanceToSegment(px, py, points[p], points[(p + 1) % points.size()]);
            if (d < best) {
                best = d;
                index = i - 1;
                found = true;
            }
        }
        if (!found && strokes[i - 1].closed && points.size() >= 3 &&
            pointInPolygon(px, py, points)) {
            index = i - 1;
            found = true;
            break;
        }
    }
    return found;
}

void CanvasView::beginTransformStroke(float px, float py) {
    size_t index = 0;
    if (!hitTestStroke(px, py, index)) {
        editingStroke_ = false;
        return;
    }
    editStroke_ = index;
    editSource_ = document_.activeStrokes()[index].points;
    editStartX_ = px;
    editStartY_ = py;
    editingStroke_ = true;
    document_.beginEdit();
}

void CanvasView::updateTransformStroke(float px, float py) {
    if (!editingStroke_) {
        return;
    }
    auto& strokes = document_.activeStrokes();
    if (editStroke_ >= strokes.size()) {
        return;
    }
    auto& points = strokes[editStroke_].points;
    float cx = 0.0f;
    float cy = 0.0f;
    for (const auto& p : editSource_) {
        cx += p.x;
        cy += p.y;
    }
    if (!editSource_.empty()) {
        cx /= static_cast<float>(editSource_.size());
        cy /= static_cast<float>(editSource_.size());
    }

    const float dx = px - editStartX_;
    const float dy = py - editStartY_;
    if (transformMode_ == 0) {
        for (size_t i = 0; i < points.size() && i < editSource_.size(); ++i) {
            points[i].x = editSource_[i].x + dx;
            points[i].y = editSource_[i].y + dy;
        }
    } else if (transformMode_ == 1) {
        const float factor = std::clamp(1.0f + (dx + dy) * camera_.scale / 200.0f, 0.1f, 10.0f);
        for (size_t i = 0; i < points.size() && i < editSource_.size(); ++i) {
            points[i].x = cx + (editSource_[i].x - cx) * factor;
            points[i].y = cy + (editSource_[i].y - cy) * factor;
        }
    } else {
        const float angle = dx * 0.01f;
        const float c = std::cos(angle);
        const float s = std::sin(angle);
        for (size_t i = 0; i < points.size() && i < editSource_.size(); ++i) {
            const float ox = editSource_[i].x - cx;
            const float oy = editSource_[i].y - cy;
            points[i].x = cx + ox * c - oy * s;
            points[i].y = cy + ox * s + oy * c;
        }
    }
    buildOverlay();
}

void CanvasView::beginCurvature(float px, float py) {
    size_t index = 0;
    if (!hitTestStroke(px, py, index)) {
        editingStroke_ = false;
        return;
    }
    editStroke_ = index;
    editSource_ = document_.activeStrokes()[index].points;
    editStartX_ = px;
    editStartY_ = py;
    editingStroke_ = true;
    document_.beginEdit();
}

void CanvasView::updateCurvature(float px, float py) {
    if (!editingStroke_) {
        return;
    }
    auto& strokes = document_.activeStrokes();
    if (editStroke_ >= strokes.size()) {
        return;
    }
    auto& points = strokes[editStroke_].points;
    const float delta = px - editStartX_;
    const float factor = std::clamp(std::exp(delta * 0.01f * camera_.scale), 0.2f, 5.0f);

    for (size_t i = 0; i < points.size() && i < editSource_.size(); ++i) {
        cosmos::Point& point = points[i];
        const cosmos::Point& source = editSource_[i];
        cosmos::Point dirPoint = source;
        if (!source.hasIn && !source.hasOut) {
            // Give a corner a smooth handle pair first, along its local tangent.
            const cosmos::Point& prev = editSource_[i == 0 ? 0 : i - 1];
            const cosmos::Point& next = editSource_[i + 1 >= editSource_.size() ? i : i + 1];
            float tx = next.x - prev.x;
            float ty = next.y - prev.y;
            const float len = std::max(std::sqrt(tx * tx + ty * ty), 0.001f);
            tx /= len;
            ty /= len;
            const float length = std::min(40.0f, len * 0.3f);
            dirPoint.outX = dirPoint.x + tx * length;
            dirPoint.outY = dirPoint.y + ty * length;
            dirPoint.inX = dirPoint.x - tx * length;
            dirPoint.inY = dirPoint.y - ty * length;
            dirPoint.hasIn = true;
            dirPoint.hasOut = true;
        }
        if (dirPoint.hasIn) {
            point.hasIn = true;
            point.inX = point.x + (dirPoint.inX - source.x) * factor;
            point.inY = point.y + (dirPoint.inY - source.y) * factor;
        }
        if (dirPoint.hasOut) {
            point.hasOut = true;
            point.outX = point.x + (dirPoint.outX - source.x) * factor;
            point.outY = point.y + (dirPoint.outY - source.y) * factor;
        }
    }
    buildOverlay();
}

// ------------------------------------------------------------ vector paths

void CanvasView::beginPen(float px, float py) {
    const float radius = 24.0f / std::max(camera_.scale, 0.02f);
    if (pendingPath_.size() >= 3 &&
        std::hypot(px - pendingPath_.front().x, py - pendingPath_.front().y) <= radius) {
        commitPen(true);
        return;
    }

    cosmos::Point point;
    point.x = px;
    point.y = py;
    point.pressure = 0.5f;  // nominal width, not 2x
    point.id = document_.newId();
    pendingPath_.push_back(point);
    pendingRedo_.clear();
    penStartX_ = px;
    penStartY_ = py;
    penDragging_ = true;
    overlayKind_ = kOverlayPen;
    buildOverlay();
}

void CanvasView::updatePen(float px, float py) {
    if (pendingPath_.empty()) {
        return;
    }
    cosmos::Point& anchor = pendingPath_.back();
    const float dx = px - anchor.x;
    const float dy = py - anchor.y;
    const float threshold = 4.0f / std::max(camera_.scale, 0.02f);
    if (dx * dx + dy * dy < threshold * threshold) {
        return;
    }
    // A drag pulls a smooth handle; the incoming handle mirrors it so the
    // tangent is continuous at the anchor.
    anchor.hasOut = true;
    anchor.outX = px;
    anchor.outY = py;
    anchor.hasIn = true;
    anchor.inX = anchor.x - dx;
    anchor.inY = anchor.y - dy;
    buildOverlay();
}

void CanvasView::commitPen(bool closed) {
    if (pendingPath_.size() < 2) {
        pendingPath_.clear();
        overlayKind_ = kOverlayNone;
        buildOverlay();
        return;
    }

    cosmos::Stroke stroke;
    stroke.id = document_.newId();
    stroke.brush = kToolPen;
    stroke.color = brushColor_;
    stroke.strokeEnabled = strokeEnabled_;
    stroke.fillColor = brushFillColor_;
    stroke.width = brushWidth_;
    stroke.opacity = brushOpacity_;
    stroke.taper = brushTaper_;
    stroke.closed = closed;
    stroke.filled = closed && fillEnabled_;
    stroke.points = pendingPath_;

    document_.beginEdit();
    document_.activeStrokes().push_back(stroke);
    pendingPath_.clear();
    pendingRedo_.clear();
    overlayKind_ = kOverlayNone;
    buildOverlay();
}

bool CanvasView::finishPath() {
    if (pendingPath_.empty()) {
        return false;
    }
    commitPen(false);
    return true;
}

bool CanvasView::discardPath() {
    if (pendingPath_.empty()) {
        return false;
    }
    pendingPath_.clear();
    pendingRedo_.clear();
    overlayKind_ = kOverlayNone;
    buildOverlay();
    return true;
}

bool CanvasView::hitTestAnchor(float px, float py, size_t& strokeIndex,
                               size_t& anchorIndex, int& handle) const {
    const float radius = 26.0f / std::max(camera_.scale, 0.02f);
    float best = radius * radius;
    bool found = false;
    const auto& strokes = document_.activeStrokes();

    for (size_t s = 0; s < strokes.size(); ++s) {
        for (size_t a = 0; a < strokes[s].points.size(); ++a) {
            const cosmos::Point& point = strokes[s].points[a];
            auto test = [&](float hx, float hy, int which) {
                const float dx = hx - px;
                const float dy = hy - py;
                const float distance = dx * dx + dy * dy;
                if (distance < best) {
                    best = distance;
                    strokeIndex = s;
                    anchorIndex = a;
                    handle = which;
                    found = true;
                }
            };
            test(point.x, point.y, 0);
            if (point.hasIn) {
                test(point.inX, point.inY, 1);
            }
            if (point.hasOut) {
                test(point.outX, point.outY, 2);
            }
        }
    }
    return found;
}

void CanvasView::beginNodeEdit(float px, float py) {
    size_t strokeIndex = 0;
    size_t anchorIndex = 0;
    int handle = -1;
    if (hitTestAnchor(px, py, strokeIndex, anchorIndex, handle)) {
        nodeStroke_ = strokeIndex;
        nodeAnchor_ = anchorIndex;
        nodeHandle_ = handle;
        nodeDragging_ = true;
        document_.beginEdit();
        return;
    }

    // No anchor: select a stroke by its geometry instead.
    const float radius = 24.0f / std::max(camera_.scale, 0.02f);
    const auto& strokes = document_.activeStrokes();
    for (size_t s = strokes.size(); s > 0; --s) {
        const auto& points = strokes[s - 1].points;
        for (size_t p = 0; p + 1 < points.size(); ++p) {
            if (distanceToSegment(px, py, points[p], points[p + 1]) <= radius) {
                selection_.clear();
                selection_.push_back(strokes[s - 1].id);
                overlayKind_ = kOverlaySelection;
                buildOverlay();
                return;
            }
        }
    }
    selection_.clear();
    overlayKind_ = kOverlayNone;
    buildOverlay();
}

void CanvasView::updateNodeEdit(float px, float py) {
    const auto& strokes = document_.activeStrokes();
    if (nodeStroke_ >= strokes.size()) {
        return;
    }
    auto& points = document_.activeStrokes()[nodeStroke_].points;
    if (nodeAnchor_ >= points.size()) {
        return;
    }
    cosmos::Point& point = points[nodeAnchor_];
    if (nodeHandle_ == 0) {
        const float dx = px - point.x;
        const float dy = py - point.y;
        point.x = px;
        point.y = py;
        if (point.hasIn) {
            point.inX += dx;
            point.inY += dy;
        }
        if (point.hasOut) {
            point.outX += dx;
            point.outY += dy;
        }
    } else if (nodeHandle_ == 1) {
        point.hasIn = true;
        point.inX = px;
        point.inY = py;
    } else if (nodeHandle_ == 2) {
        point.hasOut = true;
        point.outX = px;
        point.outY = py;
    }
    buildOverlay();
}

void CanvasView::beginShape(float px, float py) {
    shapeStartX_ = px;
    shapeStartY_ = py;
    shapeEndX_ = px;
    shapeEndY_ = py;
    shaping_ = true;
    overlayKind_ = kOverlayShape;
    buildOverlay();
}

void CanvasView::updateShape(float px, float py) {
    shapeEndX_ = px;
    shapeEndY_ = py;
    buildOverlay();
}

cosmos::Stroke CanvasView::shapeStroke() const {
    cosmos::Stroke stroke;
    stroke.brush = static_cast<uint32_t>(tool_);
    stroke.color = brushColor_;
    stroke.strokeEnabled = strokeEnabled_;
    stroke.fillColor = brushFillColor_;
    stroke.width = brushWidth_;
    stroke.opacity = brushOpacity_;
    stroke.taper = brushTaper_;
    stroke.strokeEnabled = strokeEnabled_;

    auto add = [&](float x, float y, bool hasIn = false, float inX = 0.0f, float inY = 0.0f,
                   bool hasOut = false, float outX = 0.0f, float outY = 0.0f) {
        cosmos::Point point;
        point.x = x;
        point.y = y;
        point.pressure = 0.5f;
        point.hasIn = hasIn;
        point.inX = inX;
        point.inY = inY;
        point.hasOut = hasOut;
        point.outX = outX;
        point.outY = outY;
        stroke.points.push_back(point);
    };

    const float left = std::min(shapeStartX_, shapeEndX_);
    const float right = std::max(shapeStartX_, shapeEndX_);
    const float top = std::min(shapeStartY_, shapeEndY_);
    const float bottom = std::max(shapeStartY_, shapeEndY_);

    if (tool_ == kToolLine) {
        add(shapeStartX_, shapeStartY_);
        add(shapeEndX_, shapeEndY_);
        return stroke;
    }

    stroke.closed = true;
    if (tool_ == kToolRect) {
        add(left, top);
        add(right, top);
        add(right, bottom);
        add(left, bottom);
        return stroke;
    }

    // Ellipse: four anchors with kappa handles, true cubic Bezier arcs.
    constexpr float kKappa = 0.5522847498f;
    const float cx = (left + right) * 0.5f;
    const float cy = (top + bottom) * 0.5f;
    const float rx = (right - left) * 0.5f;
    const float ry = (bottom - top) * 0.5f;
    add(cx + rx, cy, true, cx + rx, cy + kKappa * ry,
        true, cx + rx, cy - kKappa * ry);
    add(cx, cy - ry, true, cx + kKappa * rx, cy - ry,
        true, cx - kKappa * rx, cy - ry);
    add(cx - rx, cy, true, cx - rx, cy - kKappa * ry,
        true, cx - rx, cy + kKappa * ry);
    add(cx, cy + ry, true, cx - kKappa * rx, cy + ry,
        true, cx + kKappa * rx, cy + ry);
    return stroke;
}

void CanvasView::commitShape() {
    shaping_ = false;
    const float dx = shapeEndX_ - shapeStartX_;
    const float dy = shapeEndY_ - shapeStartY_;
    overlayKind_ = kOverlayNone;
    if (dx * dx + dy * dy < 16.0f) {
        buildOverlay();
        return;
    }

    cosmos::Stroke stroke = shapeStroke();
    if (stroke.closed && fillEnabled_) {
        stroke.filled = true;
    }
    stroke.id = document_.newId();
    for (auto& point : stroke.points) {
        point.id = document_.newId();
    }
    document_.beginEdit();
    document_.activeStrokes().push_back(stroke);
    buildOverlay();
}

// -------------------------------------------------------------------- commands

bool CanvasView::undo() {
    // Like Moho's Add Point tool, each placed anchor is its own undo step.
    // An unfinished pen path is not in the document yet, so undo pops one
    // anchor instead of deleting the whole drawing.
    if (!pendingPath_.empty()) {
        pendingRedo_.push_back(pendingPath_.back());
        pendingPath_.pop_back();
        if (pendingPath_.empty()) {
            overlayKind_ = kOverlayNone;
        }
        buildOverlay();
        return true;
    }
    selection_.clear();
    overlayKind_ = kOverlayNone;
    buildOverlay();
    return document_.undo();
}

bool CanvasView::redo() {
    if (!pendingRedo_.empty()) {
        pendingPath_.push_back(pendingRedo_.back());
        pendingRedo_.pop_back();
        overlayKind_ = kOverlayPen;
        buildOverlay();
        return true;
    }
    selection_.clear();
    overlayKind_ = kOverlayNone;
    buildOverlay();
    return document_.redo();
}

bool CanvasView::clearAll() {
    document_.clearAll();
    selection_.clear();
    overlayKind_ = kOverlayNone;
    buildOverlay();
    return true;
}

bool CanvasView::deleteSelection() {
    if (selection_.empty()) {
        return false;
    }
    document_.beginEdit();
    auto& strokes = document_.activeStrokes();
    strokes.erase(
        std::remove_if(strokes.begin(), strokes.end(),
                       [this](const cosmos::Stroke& stroke) {
                           for (uint32_t id : selection_) {
                               if (id == stroke.id) {
                                   return true;
                               }
                           }
                           return false;
                       }),
        strokes.end());
    selection_.clear();
    overlayKind_ = kOverlayNone;
    buildOverlay();
    return true;
}

bool CanvasView::clearSelection() {
    if (selection_.empty()) {
        return false;
    }
    selection_.clear();
    overlayKind_ = kOverlayNone;
    buildOverlay();
    return true;
}

int CanvasView::strokeCount() const {
    int count = 0;
    for (const auto& frame : document_.frames) {
        count += static_cast<int>(frame.size());
    }
    return count;
}

void CanvasView::addFrame(bool duplicate) {
    document_.beginEdit();
    std::vector<cosmos::Stroke> strokes;
    if (duplicate) {
        strokes = document_.activeStrokes();
    }
    const size_t at = static_cast<size_t>(document_.currentFrame) + 1;
    document_.frames.insert(document_.frames.begin() + static_cast<long>(at), strokes);
    document_.currentFrame = static_cast<int>(at);
    buildOverlay();
}

void CanvasView::deleteFrame() {
    if (document_.frames.size() <= 1) {
        return;
    }
    document_.beginEdit();
    document_.frames.erase(
        document_.frames.begin() + static_cast<long>(document_.currentFrame));
    document_.currentFrame = std::clamp(document_.currentFrame, 0,
                                        static_cast<int>(document_.frames.size()) - 1);
    buildOverlay();
}

void CanvasView::setFrame(int index) {
    const int next = std::clamp(index, 0, static_cast<int>(document_.frames.size()) - 1);
    if (next == document_.currentFrame) {
        return;
    }
    document_.currentFrame = next;
    buildOverlay();
}

bool CanvasView::exportGif(const char* path, int width, int height) {
    if (!ready_ || !egl_.makeCurrent() || path == nullptr ||
        width <= 0 || height <= 0) {
        return false;
    }
    const int savedFrame = document_.currentFrame;
    std::vector<uint8_t> all;
    const int count = frameCount();
    for (int f = 0; f < count; ++f) {
        document_.currentFrame = f;
        std::vector<uint8_t> framePixels;
        if (!renderer_.renderFrame(width, height, document_, framePixels)) {
            document_.currentFrame = savedFrame;
            return false;
        }
        all.insert(all.end(), framePixels.begin(), framePixels.end());
    }
    document_.currentFrame = savedFrame;
    return writeGif(path, all, width, height, count, 8);
}

// ---------------------------------------------------------------------- render

void CanvasView::draw() {
    if (!ready_ || !egl_.valid()) {
        return;
    }
    if (!egl_.makeCurrent()) {
        return;
    }

    cosmos::Stroke preview;
    const cosmos::Stroke* overlay = nullptr;
    if (drawing_ && !activeStroke_.points.empty()) {
        preview = activeStroke_;
        overlay = &preview;
    } else if (hasOverlay_) {
        overlay = &overlay_;
    }

    renderer_.setCamera3D(cameraDistance_, yaw_, pitch_);
    renderer_.draw(width_, height_,
                   document_.width, document_.height,
                   camera_.scale, camera_.angle,
                   camera_.centerX, camera_.centerY,
                   document_, overlay);
    if (showPoints_) {
        anchorVerts_.clear();
        const float radius = 4.0f / std::max(camera_.scale, 0.02f);
        for (const auto& stroke : document_.activeStrokes()) {
            cosmos::buildPointOverlay(stroke, radius, anchorVerts_);
        }
        if (!anchorVerts_.empty()) {
            renderer_.drawAnchors(width_, height_,
                                  document_.width, document_.height,
                                  camera_.scale, camera_.angle,
                                  camera_.centerX, camera_.centerY,
                                  anchorVerts_);
        }
    }
    egl_.swap();
}
