package com.nocapocket.android.agent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class VoicePhase {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING
}

/**
 * Fluid, inline Android voice controller supporting:
 * - Zero-popup inline SpeechRecognizer with real-time partial transcripts and RMS voice level
 * - Instant barge-in (starting mic immediately interrupts TTS)
 * - UtteranceProgressListener-driven TTS completion callbacks for hands-free conversation loops
 * - Automatic natural voice selection and speech normalization
 * - Graceful fallback to RecognizerIntent when inline SpeechRecognizer is unavailable
 */
class NocaVoiceController(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speaker: TextToSpeech? = null
    private var speakerReady = false
    private var speechRecognizer: SpeechRecognizer? = null

    private var onFinalResultCallback: ((String) -> Unit)? = null
    private var onSpeechFinishedCallback: (() -> Unit)? = null
    private var onSilenceOrNoMatchCallback: (() -> Unit)? = null
    private var onTransientErrorCallback: ((Int) -> Unit)? = null
    private var speechWatchdogRunnable: Runnable? = null
    private var lastPartialText: String = ""

    private val _voicePhase = MutableStateFlow(VoicePhase.IDLE)
    val voicePhase: StateFlow<VoicePhase> = _voicePhase.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    init {
        speaker = TextToSpeech(appContext) { code ->
            speakerReady = code == TextToSpeech.SUCCESS
            if (speakerReady) {
                val locale = Locale.getDefault()
                speaker?.language = locale
                speaker?.setSpeechRate(1.03f)
                speaker?.setPitch(1.0f)

                runCatching {
                    val preferred = speaker?.voices
                        ?.filter { v ->
                            v.locale.language == locale.language &&
                                !v.isNetworkConnectionRequired &&
                                (v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true)
                        }
                        ?.maxByOrNull { it.quality }
                    if (preferred != null) {
                        speaker?.voice = preferred
                    }
                }

                speaker?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeaking.value = true
                        _voicePhase.value = VoicePhase.SPEAKING
                    }

                    override fun onDone(utteranceId: String?) {
                        completeSpeechCallback()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        completeSpeechCallback()
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        completeSpeechCallback()
                    }
                })
            }
        }
    }

    private fun cancelSpeechWatchdog() {
        speechWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        speechWatchdogRunnable = null
    }

    private fun completeSpeechCallback() {
        cancelSpeechWatchdog()
        _isSpeaking.value = false
        if (_voicePhase.value == VoicePhase.SPEAKING) {
            _voicePhase.value = VoicePhase.IDLE
        }
        val cb = onSpeechFinishedCallback
        onSpeechFinishedCallback = null
        if (cb != null) {
            mainHandler.post { cb() }
        }
    }

    fun isInlineRecognitionAvailable(): Boolean {
        return runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)
    }

    fun buildListenIntent(
        promptHint: String = "Speak a task for NOCA Pocket",
        preferOffline: Boolean = false
    ): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PROMPT, promptHint)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
            if (preferOffline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        }
    }

    fun startInlineListening(
        preferOffline: Boolean = false,
        onSilenceOrNoMatch: (() -> Unit)? = null,
        onTransientError: ((Int) -> Unit)? = null,
        onFinalResult: (String) -> Unit
    ): Boolean {
        if (!isInlineRecognitionAvailable()) {
            _voiceError.value = "Inline speech recognition is unavailable on this device."
            return false
        }

        // Instant barge-in: stop TTS before opening microphone
        stopSpeaking()
        _voiceError.value = null
        _partialTranscript.value = ""
        _rmsLevel.value = 0f
        lastPartialText = ""
        onFinalResultCallback = onFinalResult
        onSilenceOrNoMatchCallback = onSilenceOrNoMatch
        onTransientErrorCallback = onTransientError

        mainHandler.post {
            destroyRecognizerLocked()
            val recognizer = runCatching {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }.getOrNull()

            if (recognizer == null) {
                _voiceError.value = "Could not initialize Android SpeechRecognizer."
                _voicePhase.value = VoicePhase.IDLE
                return@post
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _voicePhase.value = VoicePhase.LISTENING
                    _voiceError.value = null
                }

                override fun onBeginningOfSpeech() {
                    _voicePhase.value = VoicePhase.LISTENING
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _rmsLevel.value = normalized
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    _rmsLevel.value = 0f
                }

                override fun onError(error: Int) {
                    _rmsLevel.value = 0f
                    val fallbackPartial = lastPartialText.trim()
                    lastPartialText = ""
                    _partialTranscript.value = ""
                    _voicePhase.value = VoicePhase.IDLE

                    if ((error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) &&
                        fallbackPartial.isNotEmpty()
                    ) {
                        val cb = onFinalResultCallback
                        onFinalResultCallback = null
                        onSilenceOrNoMatchCallback = null
                        onTransientErrorCallback = null
                        cb?.invoke(fallbackPartial)
                        return
                    }

                    if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) {
                        val silenceCb = onSilenceOrNoMatchCallback
                        if (silenceCb != null) {
                            onFinalResultCallback = null
                            onSilenceOrNoMatchCallback = null
                            onTransientErrorCallback = null
                            silenceCb.invoke()
                            return
                        }
                    }

                    val isTransient = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_AUDIO ||
                        error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                    if (isTransient) {
                        val transientCb = onTransientErrorCallback
                        if (transientCb != null) {
                            onFinalResultCallback = null
                            onSilenceOrNoMatchCallback = null
                            onTransientErrorCallback = null
                            transientCb.invoke(error)
                            return
                        }
                    }

                    onFinalResultCallback = null
                    onSilenceOrNoMatchCallback = null
                    onTransientErrorCallback = null
                    _voiceError.value = mapAndroidSpeechError(error)
                }

                override fun onResults(results: Bundle?) {
                    _rmsLevel.value = 0f
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty().ifBlank { lastPartialText.trim() }
                    lastPartialText = ""
                    _partialTranscript.value = ""
                    _voicePhase.value = VoicePhase.IDLE

                    val cb = onFinalResultCallback
                    val silenceCb = onSilenceOrNoMatchCallback
                    onFinalResultCallback = null
                    onSilenceOrNoMatchCallback = null
                    onTransientErrorCallback = null
                    if (spoken.isNotEmpty()) {
                        cb?.invoke(spoken)
                    } else {
                        silenceCb?.invoke()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        lastPartialText = partial
                        _partialTranscript.value = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            speechRecognizer = recognizer
            _voicePhase.value = VoicePhase.LISTENING
            runCatching {
                recognizer.startListening(buildListenIntent(preferOffline = preferOffline))
            }.onFailure { err ->
                _voiceError.value = err.message ?: "Unable to start microphone."
                _voicePhase.value = VoicePhase.IDLE
                destroyRecognizerLocked()
            }
        }
        return true
    }

    fun stopListening(commitPartialIfPresent: Boolean = false) {
        val pendingText = if (commitPartialIfPresent) lastPartialText.trim() else ""
        val cb = if (commitPartialIfPresent) onFinalResultCallback else null
        onFinalResultCallback = null
        onSilenceOrNoMatchCallback = null
        onTransientErrorCallback = null
        lastPartialText = ""
        _partialTranscript.value = ""
        _rmsLevel.value = 0f
        if (_voicePhase.value == VoicePhase.LISTENING) {
            _voicePhase.value = VoicePhase.IDLE
        }

        mainHandler.post {
            runCatching { speechRecognizer?.stopListening() }
            destroyRecognizerLocked()
            if (pendingText.isNotEmpty() && cb != null) {
                cb(pendingText)
            }
        }
    }

    fun setThinking(thinking: Boolean) {
        if (thinking) {
            if (_voicePhase.value != VoicePhase.SPEAKING) {
                _voicePhase.value = VoicePhase.THINKING
            }
        } else if (_voicePhase.value == VoicePhase.THINKING) {
            _voicePhase.value = VoicePhase.IDLE
        }
    }

    fun speakReply(rawText: String, onFinished: (() -> Unit)? = null) {
        if (!speakerReady) {
            onFinished?.invoke()
            return
        }
        val normalized = normalizeForSpeech(rawText)
        if (normalized.isEmpty()) {
            onFinished?.invoke()
            return
        }
        cancelSpeechWatchdog()
        onSpeechFinishedCallback = onFinished
        _isSpeaking.value = true
        _voicePhase.value = VoicePhase.SPEAKING
        val utteranceId = "noca-reply-${System.currentTimeMillis()}"
        val status = speaker?.speak(normalized, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (status != TextToSpeech.SUCCESS) {
            cancelSpeechWatchdog()
            _isSpeaking.value = false
            _voicePhase.value = VoicePhase.IDLE
            onSpeechFinishedCallback = null
            onFinished?.invoke()
            return
        }
        // Watchdog guarantees Live Call always resumes even if another app steals audio focus
        val estimatedMs = (normalized.length * 75L).coerceIn(3200L, 18000L)
        val watchdog = Runnable { completeSpeechCallback() }
        speechWatchdogRunnable = watchdog
        mainHandler.postDelayed(watchdog, estimatedMs)
    }

    fun stopSpeaking() {
        cancelSpeechWatchdog()
        onSpeechFinishedCallback = null
        speaker?.stop()
        _isSpeaking.value = false
        if (_voicePhase.value == VoicePhase.SPEAKING) {
            _voicePhase.value = VoicePhase.IDLE
        }
    }

    fun clearError() {
        _voiceError.value = null
    }

    fun release() {
        stopSpeaking()
        onFinalResultCallback = null
        mainHandler.post { destroyRecognizerLocked() }
        speaker?.shutdown()
        speaker = null
        speakerReady = false
    }

    private fun destroyRecognizerLocked() {
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun mapAndroidSpeechError(errorCode: Int): String? {
        return when (errorCode) {
            SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error. Check that no other app is using the mic."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required for voice talk."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "Speech recognition network hiccup. Try again or download an offline voice pack in Android Settings."
            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — tap Talk and speak clearly."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard — tap Talk when you're ready."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy — try again in a moment."
            SpeechRecognizer.ERROR_CLIENT -> null
            else -> "Voice input paused. Tap Talk to try again."
        }
    }

    private fun normalizeForSpeech(input: String): String {
        val compact = input
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("https?://\\S+"), "link")
            .replace(Regex("[*_#>~]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (compact.length > 520) {
            val slice = compact.take(520)
            val end = slice.lastIndexOf('.')
            if (end > 220) slice.substring(0, end + 1) else "$slice."
        } else {
            compact
        }
    }
}
