package dev.clawd.stickers.nativecore

/**
 * JNI bridge to the shared C++20 clawd-core engine (libwebp WebPAnimEncoder + zlib gzip).
 * Gracefully reports isAvailable = false on JVM unit tests where libclawd_jni.so is absent.
 */
object NativeCore {

    val isAvailable: Boolean = try {
        System.loadLibrary("clawd_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    external fun nativeVersion(): String

    @JvmStatic
    external fun gifToAnimatedWebp(gifBytes: ByteArray): ByteArray?

    @JvmStatic
    external fun rgbaToAnimatedWebp(rgbaBytes: ByteArray, width: Int, height: Int): ByteArray?

    @JvmStatic
    external fun gifToTgs(gifBytes: ByteArray): ByteArray?

    @JvmStatic
    external fun rgbaToTgs(rgbaBytes: ByteArray, width: Int, height: Int): ByteArray?

    @JvmStatic
    external fun gifBestFrameRgba(gifBytes: ByteArray, dimsOut: IntArray): ByteArray?
}
