#include <jni.h>
#include <oboe/Oboe.h>

extern "C" JNIEXPORT jstring JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeOboeVersion(JNIEnv *env, jobject) {
    return env->NewStringUTF(oboe::getVersionText());
}
