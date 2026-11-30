#include <jni.h>
#include <string>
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
                                                  jfloat x1, jfloat y1,
                                                  jfloat pressure) {
    const bool changed = gCanvas.onTouch(static_cast<int>(action),
                                         static_cast<int>(count),
                                         x0, y0, x1, y1, pressure);
    return changed ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetTool(JNIEnv* /*env*/, jobject /*thiz*/,
                                                    jint tool) {
    gCanvas.setTool(static_cast<int>(tool));
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetBrush(JNIEnv* /*env*/, jobject /*thiz*/,
                                                     jfloat width, jfloat opacity,
                                                     jint color) {
    gCanvas.setBrush(width, opacity, static_cast<uint32_t>(color));
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetBrushStyle(JNIEnv* /*env*/, jobject /*thiz*/,
                                                          jfloat hardness, jfloat taper) {
    gCanvas.setBrushStyle(hardness, taper);
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetFillColor(JNIEnv* /*env*/, jobject /*thiz*/,
                                                         jint color) {
    gCanvas.setFillColor(static_cast<uint32_t>(color));
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetOrbitMode(JNIEnv* /*env*/, jobject /*thiz*/,
                                                         jboolean on) {
    gCanvas.setOrbitMode(on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeAddLayerZ(JNIEnv* /*env*/, jobject /*thiz*/,
                                                      jfloat delta) {
    gCanvas.addLayerZ(delta);
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeResetCamera3D(JNIEnv* /*env*/, jobject /*thiz*/) {
    gCanvas.resetCamera3D();
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetTransformMode(JNIEnv* /*env*/, jobject /*thiz*/,
                                                             jint mode) {
    gCanvas.setTransformMode(static_cast<int>(mode));
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetStrokeEnabled(JNIEnv* /*env*/, jobject /*thiz*/,
                                                             jboolean on) {
    gCanvas.setStrokeEnabled(on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetShowPoints(JNIEnv* /*env*/, jobject /*thiz*/,
                                                          jboolean show) {
    gCanvas.setShowPoints(show == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetTuning(
    JNIEnv* /*env*/, jobject /*thiz*/,
    jfloat stabilizer, jfloat pressureAmount, jboolean simplify,
    jboolean snap, jfloat snapRadiusPx,
    jboolean taperStart, jboolean taperEnd, jfloat taperAmount,
    jboolean fill) {
    gCanvas.setTuning(stabilizer, pressureAmount,
                      simplify == JNI_TRUE, snap == JNI_TRUE, snapRadiusPx,
                      taperStart == JNI_TRUE, taperEnd == JNI_TRUE,
                      taperAmount, fill == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetInsets(JNIEnv* /*env*/, jobject /*thiz*/,
                                                      jint left, jint top,
                                                      jint right, jint bottom) {
    gCanvas.setInsets(static_cast<int>(left), static_cast<int>(top),
                      static_cast<int>(right), static_cast<int>(bottom));
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeUndo(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gCanvas.undo() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeRedo(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gCanvas.redo() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeClear(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gCanvas.clearAll() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeDeleteSelection(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gCanvas.deleteSelection() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeClearSelection(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gCanvas.clearSelection() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeStrokeCount(JNIEnv* /*env*/, jobject /*thiz*/) {
    return static_cast<jint>(gCanvas.strokeCount());
}

JNIEXPORT jint JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSelectionCount(JNIEnv* /*env*/, jobject /*thiz*/) {
    return static_cast<jint>(gCanvas.selectionCount());
}

JNIEXPORT jint JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeBrushColor(JNIEnv* /*env*/, jobject /*thiz*/) {
    return static_cast<jint>(gCanvas.brushColor());
}

JNIEXPORT jint JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeStatus(JNIEnv* /*env*/, jobject /*thiz*/) {
    return static_cast<jint>(gCanvas.status());
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeFit(JNIEnv* /*env*/, jobject /*thiz*/) {
    gCanvas.fitToScreen();
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeFinishPath(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gCanvas.finishPath() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeHasPendingPath(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gCanvas.hasPendingPath() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeDiscardPath(JNIEnv* /*env*/, jobject /*thiz*/) {
    return gCanvas.discardPath() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeFrameCount(JNIEnv* /*env*/, jobject /*thiz*/) {
    return static_cast<jint>(gCanvas.frameCount());
}

JNIEXPORT jint JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeCurrentFrame(JNIEnv* /*env*/, jobject /*thiz*/) {
    return static_cast<jint>(gCanvas.currentFrame());
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeAddFrame(JNIEnv* /*env*/, jobject /*thiz*/,
                                                     jboolean duplicate) {
    gCanvas.addFrame(duplicate == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeDeleteFrame(JNIEnv* /*env*/, jobject /*thiz*/) {
    gCanvas.deleteFrame();
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeSetFrame(JNIEnv* /*env*/, jobject /*thiz*/,
                                                     jint index) {
    gCanvas.setFrame(static_cast<int>(index));
}

JNIEXPORT jboolean JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeExportGif(JNIEnv* env, jobject /*thiz*/,
                                                      jstring path, jint width, jint height) {
    if (path == nullptr) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(path, nullptr);
    if (chars == nullptr) return JNI_FALSE;
    const bool ok = gCanvas.exportGif(chars, static_cast<int>(width), static_cast<int>(height));
    env->ReleaseStringUTFChars(path, chars);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_abhiproooo_cosmos_CanvasView_nativeDraw(JNIEnv* /*env*/, jobject /*thiz*/) {
    gCanvas.draw();
}

}  // extern "C"
