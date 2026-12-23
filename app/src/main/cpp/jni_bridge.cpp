#include <jni.h>
#include "clawd_core.h"

namespace {

jbyteArray to_jbyte_array(JNIEnv* env, const ClawdBuffer& buf) {
    if (!buf.data || buf.size == 0) return nullptr;
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(buf.size));
    if (!arr) return nullptr;
    env->SetByteArrayRegion(arr, 0, static_cast<jsize>(buf.size),
                            reinterpret_cast<const jbyte*>(buf.data));
    return arr;
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_dev_clawd_stickers_nativecore_NativeCore_nativeVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF(clawd_version());
}

JNIEXPORT jbyteArray JNICALL
Java_dev_clawd_stickers_nativecore_NativeCore_gifToAnimatedWebp(
    JNIEnv* env, jclass, jbyteArray gifBytes) {
    if (!gifBytes) return nullptr;
    jsize len = env->GetArrayLength(gifBytes);
    jbyte* ptr = env->GetByteArrayElements(gifBytes, nullptr);
    if (!ptr) return nullptr;

    ClawdBuffer out{};
    int rc = clawd_gif_to_webp(reinterpret_cast<const uint8_t*>(ptr), static_cast<size_t>(len), &out);
    env->ReleaseByteArrayElements(gifBytes, ptr, JNI_ABORT);

    if (rc != 0) {
        clawd_free(&out);
        return nullptr;
    }
    jbyteArray result = to_jbyte_array(env, out);
    clawd_free(&out);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_dev_clawd_stickers_nativecore_NativeCore_rgbaToAnimatedWebp(
    JNIEnv* env, jclass, jbyteArray rgbaBytes, jint width, jint height) {
    if (!rgbaBytes || width <= 0 || height <= 0) return nullptr;
    jbyte* ptr = env->GetByteArrayElements(rgbaBytes, nullptr);
    if (!ptr) return nullptr;

    ClawdBuffer out{};
    int rc = clawd_rgba_to_webp(reinterpret_cast<const uint8_t*>(ptr), width, height, &out);
    env->ReleaseByteArrayElements(rgbaBytes, ptr, JNI_ABORT);

    if (rc != 0) {
        clawd_free(&out);
        return nullptr;
    }
    jbyteArray result = to_jbyte_array(env, out);
    clawd_free(&out);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_dev_clawd_stickers_nativecore_NativeCore_gifToTgs(
    JNIEnv* env, jclass, jbyteArray gifBytes) {
    if (!gifBytes) return nullptr;
    jsize len = env->GetArrayLength(gifBytes);
    jbyte* ptr = env->GetByteArrayElements(gifBytes, nullptr);
    if (!ptr) return nullptr;

    ClawdBuffer out{};
    int rc = clawd_gif_to_tgs(reinterpret_cast<const uint8_t*>(ptr), static_cast<size_t>(len), &out);
    env->ReleaseByteArrayElements(gifBytes, ptr, JNI_ABORT);

    if (rc != 0) {
        clawd_free(&out);
        return nullptr;
    }
    jbyteArray result = to_jbyte_array(env, out);
    clawd_free(&out);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_dev_clawd_stickers_nativecore_NativeCore_rgbaToTgs(
    JNIEnv* env, jclass, jbyteArray rgbaBytes, jint width, jint height) {
    if (!rgbaBytes || width <= 0 || height <= 0) return nullptr;
    jbyte* ptr = env->GetByteArrayElements(rgbaBytes, nullptr);
    if (!ptr) return nullptr;

    ClawdBuffer out{};
    int rc = clawd_rgba_to_tgs(reinterpret_cast<const uint8_t*>(ptr), width, height, &out);
    env->ReleaseByteArrayElements(rgbaBytes, ptr, JNI_ABORT);

    if (rc != 0) {
        clawd_free(&out);
        return nullptr;
    }
    jbyteArray result = to_jbyte_array(env, out);
    clawd_free(&out);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_dev_clawd_stickers_nativecore_NativeCore_gifBestFrameRgba(
    JNIEnv* env, jclass, jbyteArray gifBytes, jintArray dimsOut) {
    if (!gifBytes || !dimsOut || env->GetArrayLength(dimsOut) < 2) return nullptr;
    jsize len = env->GetArrayLength(gifBytes);
    jbyte* ptr = env->GetByteArrayElements(gifBytes, nullptr);
    if (!ptr) return nullptr;

    int w = 0, h = 0;
    ClawdBuffer out{};
    int rc = clawd_gif_best_frame_rgba(
        reinterpret_cast<const uint8_t*>(ptr),
        static_cast<size_t>(len),
        &w,
        &h,
        &out);
    env->ReleaseByteArrayElements(gifBytes, ptr, JNI_ABORT);

    if (rc != 0) {
        clawd_free(&out);
        return nullptr;
    }
    jint dims[2] = {w, h};
    env->SetIntArrayRegion(dimsOut, 0, 2, dims);
    jbyteArray result = to_jbyte_array(env, out);
    clawd_free(&out);
    return result;
}

} // extern "C"
