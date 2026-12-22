package com.solson.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.solson.core.experience.api.ExperienceVoicePort
import com.solson.core.experience.api.SpeechErrorMapper
import com.solson.core.experience.api.VoiceEngineMode
import com.solson.core.experience.api.VoiceErrorKind
import com.solson.core.experience.api.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * Shared Android voice input and speech output owner for both Fiber and Classic.
 *
 * Explicitly distinguishes:
 * - [VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE]: API 31+ on-device SpeechRecognizer.
 * - [VoiceEngineMode.ANDROID_SYSTEM_SERVICE]: default SpeechRecognizer (prefers offline when available).
 * - [VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT]: external speech activity fallback.
 * - [VoiceEngineMode.UNAVAILABLE]: no speech recognition component installed.
 *
 * Never pretends an external RecognizerIntent is an embedded local ASR model.
 */
class SharedVoiceService(
    private val context: Context,
    @Volatile var offlineOnlyMode: Boolean = false
) : ExperienceVoicePort {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(VoiceState())
    override val state: StateFlow<VoiceState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsInitializing = false
    private var pendingSpeakRequest: Triple<String, String, String>? = null

    init {
        refreshCapabilities()
    }

    override fun refreshCapabilities() {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val onDeviceAvailable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        } else {
            false
        }
        val systemServiceAvailable = runCatching {
            SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(false)
        val externalIntentAvailable = runCatching {
            val probe = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            context.packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY) != null
        }.getOrDefault(false)

        val mode = when {
            onDeviceAvailable -> VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE
            systemServiceAvailable -> VoiceEngineMode.ANDROID_SYSTEM_SERVICE
            externalIntentAvailable -> VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT
            else -> VoiceEngineMode.UNAVAILABLE
        }

        val ttsProbeAvailable = runCatching {
            val intent = Intent(TextToSpeech.Engine.ACTION_CHECK_TTS_DATA)
            context.packageManager.resolveActivity(intent, 0) != null ||
                context.packageManager.queryIntentServices(Intent("android.intent.action.TTS_SERVICE"), 0).isNotEmpty()
        }.getOrDefault(false)

        _state.update { cur ->
            cur.copy(
                recognitionMode = mode,
                offlineRecognitionAvailable = onDeviceAvailable,
                hasRecordPermission = hasPerm,
                ttsAvailable = ttsProbeAvailable || cur.ttsReady
            )
        }
    }

    override fun onRecordPermissionResult(granted: Boolean) {
        _state.update {
            it.copy(
                hasRecordPermission = granted,
                errorKind = if (granted) VoiceErrorKind.NONE else VoiceErrorKind.PERMISSION_DENIED,
                errorMessage = if (granted) null else "Microphone permission denied"
            )
        }
    }

    override fun startListening(languageTag: String) {
        refreshCapabilities()
        val cur = _state.value
        if (cur.isListening) return
        if (!cur.hasRecordPermission) {
            _state.update {
                it.copy(
                    errorKind = VoiceErrorKind.PERMISSION_DENIED,
                    errorMessage = "Microphone permission required"
                )
            }
            return
        }
        if (cur.recognitionMode == VoiceEngineMode.UNAVAILABLE ||
            cur.recognitionMode == VoiceEngineMode.EXTERNAL_RECOGNIZER_INTENT
        ) {
            _state.update {
                it.copy(
                    errorKind = VoiceErrorKind.SERVICE_UNAVAILABLE,
                    errorMessage = "Integrated speech recognition service unavailable"
                )
            }
            return
        }
        if (offlineOnlyMode && cur.recognitionMode != VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE) {
            _state.update {
                it.copy(
                    errorKind = VoiceErrorKind.NETWORK_REQUIRED,
                    errorMessage = "Offline-only mode is enabled, but this device does not expose an on-device speech recognizer."
                )
            }
            return
        }

        // Stop any active speech playback before listening to avoid feedback loop.
        stopSpeaking()

        mainHandler.post {
            try {
                destroyRecognizerLocked()
                val instance = if (cur.recognitionMode == VoiceEngineMode.LOCAL_OFFLINE_ON_DEVICE &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(context)
                }
                instance.setRecognitionListener(listener)
                recognizer = instance

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, normalizeSpeechLocale(languageTag))
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                }

                _state.update {
                    it.copy(
                        isListening = true,
                        partialTranscript = "",
                        finalTranscript = null,
                        errorKind = VoiceErrorKind.NONE,
                        errorMessage = null
                    )
                }
                instance.startListening(intent)
            } catch (err: Throwable) {
                destroyRecognizerLocked()
                _state.update {
                    it.copy(
                        isListening = false,
                        errorKind = VoiceErrorKind.SERVICE_UNAVAILABLE,
                        errorMessage = err.message ?: "Unable to start speech recognition"
                    )
                }
            }
        }
    }

    override fun stopListening() {
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
            _state.update { it.copy(isListening = false) }
        }
    }

    override fun cancelListening() {
        mainHandler.post {
            runCatching { recognizer?.cancel() }
            destroyRecognizerLocked()
            _state.update {
                it.copy(
                    isListening = false,
                    partialTranscript = "",
                    errorKind = VoiceErrorKind.NONE,
                    errorMessage = null
                )
            }
        }
    }

    override fun consumeFinalTranscript(): String? {
        val text = _state.value.finalTranscript
        if (text != null) {
            _state.update { it.copy(finalTranscript = null, partialTranscript = "") }
        }
        return text
    }

    override fun speak(messageId: String, text: String, languageTag: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        if (_state.value.isSpeaking && _state.value.speakingMessageId == messageId) {
            stopSpeaking()
            return
        }

        mainHandler.post {
            val engine = tts
            if (engine != null && _state.value.ttsReady) {
                speakWithReadyEngine(engine, messageId, cleaned, languageTag)
                return@post
            }

            pendingSpeakRequest = Triple(messageId, cleaned, languageTag)
            if (!ttsInitializing) {
                ttsInitializing = true
                runCatching {
                    tts = TextToSpeech(context.applicationContext) { status ->
                        mainHandler.post {
                            ttsInitializing = false
                            if (status == TextToSpeech.SUCCESS) {
                                tts?.setOnUtteranceProgressListener(utteranceListener)
                                _state.update {
                                    it.copy(ttsAvailable = true, ttsReady = true, errorKind = VoiceErrorKind.NONE)
                                }
                                val pending = pendingSpeakRequest
                                pendingSpeakRequest = null
                                if (pending != null) {
                                    tts?.let { ready ->
                                        speakWithReadyEngine(ready, pending.first, pending.second, pending.third)
                                    }
                                }
                            } else {
                                pendingSpeakRequest = null
                                _state.update {
                                    it.copy(
                                        ttsAvailable = false,
                                        ttsReady = false,
                                        isSpeaking = false,
                                        speakingMessageId = null,
                                        errorKind = VoiceErrorKind.TTS_UNAVAILABLE,
                                        errorMessage = "Text-to-speech engine unavailable"
                                    )
                                }
                            }
                        }
                    }
                }.onFailure { err ->
                    ttsInitializing = false
                    pendingSpeakRequest = null
                    _state.update {
                        it.copy(
                            ttsAvailable = false,
                            ttsReady = false,
                            errorKind = VoiceErrorKind.TTS_UNAVAILABLE,
                            errorMessage = err.message ?: "Unable to initialize TTS"
                        )
                    }
                }
            }
        }
    }

    override fun stopSpeaking() {
        mainHandler.post {
            pendingSpeakRequest = null
            runCatching { tts?.stop() }
            _state.update {
                it.copy(isSpeaking = false, speakingMessageId = null)
            }
        }
    }

    override fun clearError() {
        _state.update { it.copy(errorKind = VoiceErrorKind.NONE, errorMessage = null) }
    }

    fun shutdown() {
        mainHandler.post {
            pendingSpeakRequest = null
            destroyRecognizerLocked()
            runCatching {
                tts?.stop()
                tts?.shutdown()
            }
            tts = null
            _state.update {
                it.copy(isListening = false, isSpeaking = false, speakingMessageId = null, ttsReady = false)
            }
        }
    }

    private fun speakWithReadyEngine(
        engine: TextToSpeech,
        messageId: String,
        text: String,
        languageTag: String
    ) {
        val locale = if (languageTag.startsWith("ar", ignoreCase = true) ||
            text.any { it in '\u0600'..'\u06FF' }
        ) {
            Locale.forLanguageTag("ar")
        } else {
            Locale.ENGLISH
        }
        val langResult = runCatching { engine.setLanguage(locale) }.getOrDefault(TextToSpeech.LANG_MISSING_DATA)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            _state.update {
                it.copy(
                    errorKind = VoiceErrorKind.LANGUAGE_UNSUPPORTED,
                    errorMessage = "Installed TTS voice does not support ${locale.displayLanguage}"
                )
            }
            return
        }
        val sanitized = text
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("[*_`#]"), "")
            .take(3_500)
        _state.update {
            it.copy(
                isSpeaking = true,
                speakingMessageId = messageId,
                errorKind = VoiceErrorKind.NONE,
                errorMessage = null
            )
        }
        engine.speak(sanitized, TextToSpeech.QUEUE_FLUSH, null, messageId)
    }

    private fun destroyRecognizerLocked() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun normalizeSpeechLocale(languageTag: String): String =
        if (languageTag.startsWith("ar", ignoreCase = true)) "ar-SA" else "en-US"

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            _state.update { it.copy(isListening = false) }
        }

        override fun onError(error: Int) {
            val mapped = SpeechErrorMapper.map(error)
            destroyRecognizerLocked()
            _state.update {
                it.copy(
                    isListening = false,
                    partialTranscript = "",
                    errorKind = mapped,
                    errorMessage = when (mapped) {
                        VoiceErrorKind.NO_MATCH -> "No speech recognized"
                        VoiceErrorKind.NETWORK_REQUIRED -> "Speech service requires network or offline pack"
                        VoiceErrorKind.LANGUAGE_UNSUPPORTED -> "Speech language pack not installed"
                        VoiceErrorKind.PERMISSION_DENIED -> "Microphone permission required"
                        VoiceErrorKind.AUDIO_ERROR -> "Microphone input error"
                        VoiceErrorKind.RECOGNIZER_BUSY -> "Speech recognizer is busy"
                        else -> "Speech recognition unavailable"
                    }
                )
            }
        }

        override fun onResults(results: Bundle?) {
            val transcript = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            destroyRecognizerLocked()
            _state.update {
                it.copy(
                    isListening = false,
                    partialTranscript = "",
                    finalTranscript = transcript.ifEmpty { null },
                    errorKind = if (transcript.isEmpty()) VoiceErrorKind.NO_MATCH else VoiceErrorKind.NONE,
                    errorMessage = if (transcript.isEmpty()) "No speech recognized" else null
                )
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotEmpty()) {
                _state.update { it.copy(partialTranscript = partial) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private val utteranceListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            _state.update { it.copy(isSpeaking = true, speakingMessageId = utteranceId) }
        }

        override fun onDone(utteranceId: String?) {
            _state.update {
                if (it.speakingMessageId == utteranceId) {
                    it.copy(isSpeaking = false, speakingMessageId = null)
                } else {
                    it
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            _state.update {
                it.copy(
                    isSpeaking = false,
                    speakingMessageId = null,
                    errorKind = VoiceErrorKind.TTS_UNAVAILABLE,
                    errorMessage = "Speech playback failed"
                )
            }
        }
    }
}
