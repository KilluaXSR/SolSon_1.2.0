package com.solson.inference.nativeengine

import androidx.annotation.Keep

/**
 * JNI bridge for the optional native `libsolson_vision.so` (llama.cpp mtmd) runtime.
 * Checks library availability safely at runtime so builds without mtmd headers
 * never crash during class initialization.
 */
object NativeVisionBridge {
    @Volatile
    private var loaded: Boolean? = null

    fun ensureLibraryLoaded(): Boolean {
        loaded?.let { return it }
        return synchronized(this) {
            loaded?.let { return@synchronized it }
            val ok = runCatching {
                System.loadLibrary("solson_vision")
                true
            }.getOrDefault(false)
            loaded = ok
            ok
        }
    }

    external fun nativeProbe(): String

    external fun nativeLoadVisionModel(
        modelPath: String,
        projectorPath: String,
        threads: Int,
        nCtx: Int
    ): String

    external fun nativeUnloadVisionModel()

    external fun nativeRequestAbort()

    external fun nativeAnalyzeFrames(
        prompt: String,
        frameBytesArray: Array<ByteArray>,
        widths: IntArray,
        heights: IntArray,
        timestampsMs: LongArray,
        maxTokens: Int
    ): String

    external fun nativeShutdown()
}
