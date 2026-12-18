#include <jni.h>
#include <oboe/Oboe.h>

#include <vector>

#include "AudioEngine.h"

namespace {
AudioEngine engine;
std::vector<float> recordScratch;  // touched only by the recording worker thread
}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeOboeVersion(JNIEnv* env, jobject) {
    return env->NewStringUTF(oboe::getVersionText());
}

JNIEXPORT jint JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeStart(JNIEnv*, jobject, jint inputId, jint outputId,
                                                         jint preset, jboolean allocateSession) {
    return static_cast<jint>(engine.start(inputId, outputId, preset, allocateSession == JNI_TRUE));
}

JNIEXPORT void JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeSetGainDb(JNIEnv*, jobject, jfloat db) { engine.setGainDb(db); }

JNIEXPORT jint JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeInputSessionId(JNIEnv*, jobject) {
    return engine.inputSessionId();
}

JNIEXPORT void JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeStop(JNIEnv*, jobject) { engine.stop(); }

JNIEXPORT void JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeCloseOutput(JNIEnv*, jobject) { engine.closeOutput(); }

JNIEXPORT jint JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeReadRecording(JNIEnv* env, jobject, jfloatArray dst,
                                                                  jint maxFrames) {
    const jint frames = std::min(maxFrames, env->GetArrayLength(dst));
    if (static_cast<jint>(recordScratch.size()) < frames) recordScratch.resize(frames);
    const int32_t read = engine.readRecording(recordScratch.data(), frames);
    if (read > 0) env->SetFloatArrayRegion(dst, 0, read, recordScratch.data());
    return read;
}

JNIEXPORT void JNICALL
Java_com_commentarymic_app_audio_NativeEngine_nativeStats(JNIEnv* env, jobject, jlongArray out) {
    int64_t values[AudioEngine::kStatsSize];
    engine.stats(values);
    env->SetLongArrayRegion(out, 0, AudioEngine::kStatsSize, reinterpret_cast<const jlong*>(values));
}

}  // extern "C"
