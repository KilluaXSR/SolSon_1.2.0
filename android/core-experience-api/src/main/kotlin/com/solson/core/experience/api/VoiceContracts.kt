package com.solson.core.experience.api

import kotlinx.coroutines.flow.StateFlow

/**
 * Explicitly distinguishes genuine on-device offline speech recognition from
 * Android system speech services and external network-dependent intents.
 */
enum class VoiceEngineMode {
    LOCAL_OFFLINE_ON_DEVICE,
    ANDROID_SYSTEM_SERVICE,
    EXTERNAL_RECOGNIZER_INTENT,
    UNAVAILABLE
}

enum class VoiceErrorKind {
    NONE,
    PERMISSION_DENIED,
    AUDIO_ERROR,
    NO_MATCH,
    NETWORK_REQUIRED,
    LANGUAGE_UNSUPPORTED,
    SERVICE_UNAVAILABLE,
    RECOGNIZER_BUSY,
    TTS_UNAVAILABLE
}

data class VoiceState(
    val recognitionMode: VoiceEngineMode = VoiceEngineMode.UNAVAILABLE,
    val offlineRecognitionAvailable: Boolean = false,
    val hasRecordPermission: Boolean = false,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val speakingMessageId: String? = null,
    val partialTranscript: String = "",
    val finalTranscript: String? = null,
    val ttsAvailable: Boolean = false,
    val ttsReady: Boolean = false,
    val errorKind: VoiceErrorKind = VoiceErrorKind.NONE,
    val errorMessage: String? = null
)

/** Pure-JVM Android SpeechRecognizer error code mapper for unit testing. */
object SpeechErrorMapper {
    // Standard constants from android.speech.SpeechRecognizer
    const val ERROR_NETWORK_TIMEOUT = 1
    const val ERROR_NETWORK = 2
    const val ERROR_AUDIO = 3
    const val ERROR_SERVER = 4
    const val ERROR_CLIENT = 5
    const val ERROR_SPEECH_TIMEOUT = 6
    const val ERROR_NO_MATCH = 7
    const val ERROR_RECOGNIZER_BUSY = 8
    const val ERROR_INSUFFICIENT_PERMISSIONS = 9
    const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
    const val ERROR_LANGUAGE_UNAVAILABLE = 13

    fun map(errorCode: Int): VoiceErrorKind = when (errorCode) {
        ERROR_INSUFFICIENT_PERMISSIONS -> VoiceErrorKind.PERMISSION_DENIED
        ERROR_AUDIO -> VoiceErrorKind.AUDIO_ERROR
        ERROR_NO_MATCH, ERROR_SPEECH_TIMEOUT -> VoiceErrorKind.NO_MATCH
        ERROR_NETWORK, ERROR_NETWORK_TIMEOUT, ERROR_SERVER -> VoiceErrorKind.NETWORK_REQUIRED
        ERROR_RECOGNIZER_BUSY -> VoiceErrorKind.RECOGNIZER_BUSY
        ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> VoiceErrorKind.LANGUAGE_UNSUPPORTED
        else -> VoiceErrorKind.SERVICE_UNAVAILABLE
    }
}

interface ExperienceVoicePort {
    val state: StateFlow<VoiceState>

    fun refreshCapabilities()
    fun onRecordPermissionResult(granted: Boolean)
    fun startListening(languageTag: String)
    fun stopListening()
    fun cancelListening()
    fun consumeFinalTranscript(): String?
    fun speak(messageId: String, text: String, languageTag: String)
    fun stopSpeaking()
    fun clearError()
}
