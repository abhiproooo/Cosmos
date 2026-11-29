#include <jni.h>

extern "C" JNIEXPORT jstring JNICALL
Java_com_abhiproooo_cosmos_MainActivity_nativeHello(JNIEnv* env, jobject /*thiz*/) {
    return env->NewStringUTF("Hello from C++ (NDK ok)");
}
