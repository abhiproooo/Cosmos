#include <jni.h>
#include <android/native_window_jni.h>

#include "canvas_view.h"

namespace {
// One canvas per process; every entry point below is called from the Android
// UI thread, so no synchronization is required.
CanvasView gCanvas;
}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeCreate(JNIEnv* env, jobject /*thiz*/,
                                                   jobject surface,
                                                   jint width, jint height) {
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    gCanvas.onSurfaceCreated(window,
                             static_cast<int>(width),
                             static_cast<int>(height));
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeResize(JNIEnv* /*env*/, jobject /*thiz*/,
                                                   jint width, jint height) {
    gCanvas.onSurfaceChanged(static_cast<int>(width), static_cast<int>(height));
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeDestroy(JNIEnv* /*env*/, jobject /*thiz*/) {
    gCanvas.onSurfaceDestroyed();
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeTouch(JNIEnv* /*env*/, jobject /*thiz*/,
                                                  jint action, jint count,
                                                  jfloat x0, jfloat y0,
                                                  jfloat x1, jfloat y1) {
    const bool changed = gCanvas.onTouch(static_cast<int>(action),
                                         static_cast<int>(count),
                                         x0, y0, x1, y1);
    return changed ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetTool(JNIEnv* /*env*/, jobject /*thiz*/,
                                                    jint tool) {
    gCanvas.setTool(static_cast<int>(tool));
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeFit(JNIEnv* /*env*/, jobject /*thiz*/) {
    gCanvas.fitToScreen();
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeDraw(JNIEnv* /*env*/, jobject /*thiz*/) {
    gCanvas.draw();
}

}  // extern "C"
