package com.nocapocket.android.agent

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class NocaVoiceController(context: Context) {

    private val appContext = context.applicationContext
    private var speaker: TextToSpeech? = null
    private var speakerReady = false

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    init {
        speaker = TextToSpeech(appContext) { code ->
            speakerReady = code == TextToSpeech.SUCCESS
            if (speakerReady) {
                speaker?.language = Locale.getDefault()
                speaker?.setSpeechRate(0.98f)
            }
        }
    }

    fun buildListenIntent(promptHint: String = "Speak a task for NOCA Pocket"): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, promptHint)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
    }

    fun speakReply(rawText: String) {
        if (!speakerReady) return
        val normalized = normalizeForSpeech(rawText)
        if (normalized.isEmpty()) return
        _isSpeaking.value = true
        speaker?.speak(normalized, TextToSpeech.QUEUE_FLUSH, null, "noca-reply")
    }

    fun stopSpeaking() {
        speaker?.stop()
        _isSpeaking.value = false
    }

    fun release() {
        speaker?.stop()
        speaker?.shutdown()
        speaker = null
        speakerReady = false
        _isSpeaking.value = false
    }

    private fun normalizeForSpeech(input: String): String {
        val compact = input
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("https?://\\S+"), "link")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (compact.length > 600) compact.take(600) else compact
    }
}
