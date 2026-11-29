#pragma once

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <android/native_window.h>

/**
 * Owns the EGL display/config/context/surface for one ANativeWindow.
 *
 * All calls happen on the Android UI thread: the context is created there and
 * every draw is dispatched from a Choreographer frame callback on that same
 * thread, so no locking is needed.
 */
class EglCore {
public:
    bool init(ANativeWindow* window);
    void resize(ANativeWindow* window, int width, int height);
    void shutdown();

    bool makeCurrent();
    bool swap();
    bool valid() const { return surface_ != EGL_NO_SURFACE; }

    int width() const { return width_; }
    int height() const { return height_; }

private:
    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLConfig config_ = nullptr;
    EGLContext context_ = EGL_NO_CONTEXT;
    EGLSurface surface_ = EGL_NO_SURFACE;
    ANativeWindow* window_ = nullptr;
    int width_ = 0;
    int height_ = 0;
};
