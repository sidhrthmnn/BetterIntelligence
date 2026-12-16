package com.betterintelligence.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

internal data class VoiceInput(val available: Boolean, val listening: Boolean, val toggle: () -> Unit)

@Composable
internal fun rememberOfflineVoice(onError: (String) -> Unit, onText: (String) -> Unit): VoiceInput {
    val context = LocalContext.current
    val error by rememberUpdatedState(onError)
    val text by rememberUpdatedState(onText)
    val available = remember(context) {
        Build.VERSION.SDK_INT >= 31 &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }
    var listening by remember { mutableStateOf(false) }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    DisposableEffect(context) { onDispose { recognizer?.destroy() } }
    val start: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 31 && available) {
            try {
                recognizer?.destroy()
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also { speech ->
                    speech.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onError(errorCode: Int) { listening = false; error("Offline dictation could not recognise speech. Check Android’s offline speech languages.") }
                        override fun onResults(results: Bundle?) {
                            listening = false
                            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(text)
                        }
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                    listening = true
                    speech.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1))
                }
            } catch (recoverable: Exception) { com.betterintelligence.reportRecoverable("OfflineVoice", recoverable); listening = false; error("Offline dictation is unavailable.") }
        }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) start() else error("Microphone permission is needed for dictation.")
    }
    return VoiceInput(available, listening) {
        if (listening) recognizer?.stopListening()
        else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
        else request.launch(Manifest.permission.RECORD_AUDIO)
    }
}

@Composable
internal fun rememberOfflineSpeech(onError: (String) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val error by rememberUpdatedState(onError)
    var speaker by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(context) { onDispose { speaker?.stop(); speaker?.shutdown(); speaker = null } }
    return { answer ->
        val plain = answer.replace(Regex("https?://\\S+|\\[\\d+(?:,\\s*\\d+)*]"), "").take(3600).trim()
        if (plain.isNotBlank()) {
            speaker?.stop()
            speaker?.shutdown()
            lateinit var current: TextToSpeech
            current = TextToSpeech(context) { result ->
                // Post to main so both the constructor and state assignment have completed.
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (speaker !== current) return@post
                    val locale = java.util.Locale.getDefault()
                    val voice = if (result == TextToSpeech.SUCCESS) current.voices.orEmpty().filter { voice ->
                        !voice.isNetworkConnectionRequired && voice.locale.language == locale.language &&
                            "notInstalled" !in voice.features.orEmpty()
                    }.maxByOrNull { (if (it.locale == locale) 1000 else 0) + it.quality } else null
                    if (voice == null || current.setVoice(voice) != TextToSpeech.SUCCESS ||
                        current.speak(plain, TextToSpeech.QUEUE_FLUSH, null, "bi-read-aloud") != TextToSpeech.SUCCESS) {
                        error("Install an offline Android voice for your language to read answers aloud.")
                    }
                }
            }
            speaker = current
        }
    }
}
