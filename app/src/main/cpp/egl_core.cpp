#include "egl_core.h"

#include <android/log.h>

#ifndef EGL_OPENGL_ES3_BIT_KHR
#define EGL_OPENGL_ES3_BIT_KHR 0x0040
#endif

#define LOG_TAG "Cosmos"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

EGLConfig pickConfig(EGLDisplay display, EGLint renderableBit) {
    const EGLint attribs[] = {
        EGL_RENDERABLE_TYPE, renderableBit,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 0,
        EGL_STENCIL_SIZE, 0,
        EGL_NONE,
    };
    EGLConfig config = nullptr;
    EGLint count = 0;
    if (eglChooseConfig(display, attribs, &config, 1, &count) && count > 0) {
        return config;
    }
    return nullptr;
}

}  // namespace

bool EglCore::init(ANativeWindow* window) {
    shutdown();

    if (window == nullptr) {
        LOGE("init: null ANativeWindow");
        return false;
    }
    window_ = window;

    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display_ == EGL_NO_DISPLAY) {
        LOGE("eglGetDisplay failed");
        return false;
    }

    EGLint major = 0;
    EGLint minor = 0;
    if (eglInitialize(display_, &major, &minor) != EGL_TRUE) {
        LOGE("eglInitialize failed: 0x%x", eglGetError());
        display_ = EGL_NO_DISPLAY;
        return false;
    }

    config_ = pickConfig(display_, EGL_OPENGL_ES3_BIT_KHR);
    if (config_ == nullptr) {
        LOGI("no ES3 config, falling back to ES2 config bit");
        config_ = pickConfig(display_, EGL_OPENGL_ES2_BIT);
    }
    if (config_ == nullptr) {
        LOGE("no suitable EGL config");
        return false;
    }

    const EGLint ctxAttribs[] = {
        EGL_CONTEXT_CLIENT_VERSION, 3,
        EGL_NONE,
    };
    context_ = eglCreateContext(display_, config_, EGL_NO_CONTEXT, ctxAttribs);
    if (context_ == EGL_NO_CONTEXT) {
        LOGE("eglCreateContext(ES3) failed: 0x%x", eglGetError());
        return false;
    }

    surface_ = eglCreateWindowSurface(display_, config_, window_, nullptr);
    if (surface_ == EGL_NO_SURFACE) {
        LOGE("eglCreateWindowSurface failed: 0x%x", eglGetError());
        return false;
    }

    if (eglMakeCurrent(display_, surface_, surface_, context_) != EGL_TRUE) {
        LOGE("eglMakeCurrent failed: 0x%x", eglGetError());
        return false;
    }

    eglSwapInterval(display_, 1);
    eglQuerySurface(display_, surface_, EGL_WIDTH, &width_);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &height_);
    LOGI("EGL %d.%d ready, surface %dx%d", major, minor, width_, height_);
    return true;
}

void EglCore::resize(ANativeWindow* window, int width, int height) {
    if (window != nullptr) {
        window_ = window;
    }
    if (display_ == EGL_NO_DISPLAY || surface_ == EGL_NO_SURFACE) {
        width_ = width;
        height_ = height;
        return;
    }
    makeCurrent();
    EGLint queryWidth = 0;
    EGLint queryHeight = 0;
    eglQuerySurface(display_, surface_, EGL_WIDTH, &queryWidth);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &queryHeight);
    width_ = queryWidth > 0 ? queryWidth : width;
    height_ = queryHeight > 0 ? queryHeight : height;
}

void EglCore::shutdown() {
    if (display_ != EGL_NO_DISPLAY) {
        eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (surface_ != EGL_NO_SURFACE) {
            eglDestroySurface(display_, surface_);
        }
        if (context_ != EGL_NO_CONTEXT) {
            eglDestroyContext(display_, context_);
        }
        eglTerminate(display_);
    }
    display_ = EGL_NO_DISPLAY;
    config_ = nullptr;
    context_ = EGL_NO_CONTEXT;
    surface_ = EGL_NO_SURFACE;
    window_ = nullptr;
    width_ = 0;
    height_ = 0;
}

bool EglCore::makeCurrent() {
    if (display_ == EGL_NO_DISPLAY || surface_ == EGL_NO_SURFACE || context_ == EGL_NO_CONTEXT) {
        return false;
    }
    if (eglGetCurrentContext() == context_ && eglGetCurrentSurface(EGL_DRAW) == surface_) {
        return true;
    }
    return eglMakeCurrent(display_, surface_, surface_, context_) == EGL_TRUE;
}

bool EglCore::swap() {
    if (display_ == EGL_NO_DISPLAY || surface_ == EGL_NO_SURFACE) {
        return false;
    }
    return eglSwapBuffers(display_, surface_) == EGL_TRUE;
}
