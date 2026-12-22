package com.solson.inference.nativeengine

import androidx.annotation.Keep

internal object NativeLlamaBridge {
    init {
        System.loadLibrary("solson_llama")
    }

    @Keep
    interface GenerationCallback {
        @Keep
        fun onPhase(phaseCode: Int)

        @Keep
        fun onTokenCount(count: Int)
    }

    external fun nativeInit(nativeLibDir: String)

    external fun nativeValidateGguf(modelPath: String): String

    external fun nativeLoadModel(
        modelPath: String,
        nCtx: Int,
        nBatch: Int,
        nUbatch: Int,
        nThreads: Int,
        nThreadsBatch: Int,
        kvCacheType: String
    ): String

    external fun nativeUnloadModel()

    external fun nativeRequestAbort()

    external fun nativeGenerateChatResponse(
        messagesJson: String,
        enableThinking: Boolean,
        enablePrefixCache: Boolean,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        callback: GenerationCallback
    ): String

    external fun nativeRunBenchmark(
        modelPath: String,
        nThreads: Int,
        nThreadsBatch: Int,
        nCtx: Int,
        nBatch: Int,
        nUbatch: Int,
        kvCacheType: String,
        ppTokens: Int,
        tgTokens: Int
    ): String

    external fun nativeSystemInfo(): String

    external fun nativeShutdown()
}
