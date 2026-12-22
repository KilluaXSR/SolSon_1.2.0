package com.solson.inference.nativeengine

import androidx.annotation.Keep

/**
 * JNI bridge for the optional native `libsolson_sd.so` (stable-diffusion.cpp) runtime.
 * Checks library availability safely at runtime so builds without vendored SD sources
 * never crash during class initialization.
 */
object NativeStableDiffusionBridge {
    @Volatile
    private var loaded: Boolean? = null

    fun ensureLibraryLoaded(): Boolean {
        loaded?.let { return it }
        return synchronized(this) {
            loaded?.let { return@synchronized it }
            val ok = runCatching {
                System.loadLibrary("solson_sd")
                true
            }.getOrDefault(false)
            loaded = ok
            ok
        }
    }

    @Keep
    interface ProgressCallback {
        @Keep
        fun onStepProgress(step: Int, totalSteps: Int)
    }

    external fun nativeInit(nativeLibDir: String)

    external fun nativeProbe(): String

    external fun nativeLoadModel(modelPath: String, threads: Int): String

    external fun nativeUnloadModel()

    external fun nativeRequestAbort()

    external fun nativeGenerateImageRgb(
        prompt: String,
        negativePrompt: String,
        width: Int,
        height: Int,
        steps: Int,
        cfgScale: Float,
        seed: Long,
        callback: ProgressCallback
    ): ByteArray?

    external fun nativeShutdown()
}
