package com.horace.yaboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Voice dictation panel backed by the system recognizer (device-dependent
 * Cantonese quality). The interface is the seam for an on-device streaming
 * model (sherpa-onnx) later: swap the recognizer, keep this panel.
 */
class VoicePanel(
    context: Context,
    private val onFinish: (String) -> Unit,
    private val onCancel: () -> Unit,
) : FrameLayout(context) {

    private val status = TextView(context)
    private var recognizer: SpeechRecognizer? = null
    private var lastFinal = ""
    private var fallbackToDefaultLanguage = false

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            status.text = "Listening…"
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.let { status.text = it }
        }

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            if (!fallbackToDefaultLanguage) {
                // Cantonese may be unsupported on this device's speech
                // service (emulators): retry once with the device default.
                fallbackToDefaultLanguage = true
                listen()
            } else {
                status.text = describe(error)
            }
        }

        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (text.isNullOrEmpty()) {
                status.text = "No speech heard"
                return
            }
            lastFinal = text
            status.text = text
            postDelayed({ onFinish(lastFinal) }, 350)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    init {
        setBackgroundColor(0xFF101418.toInt())
        val d = resources.displayMetrics.density
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
        }
        status.apply {
            setTextColor(0xFFE8EAED.toInt())
            textSize = 16f
            setPadding(0, 0, 0, (12 * d).toInt())
        }
        column.addView(status)
        column.addView(action("Retry", ::listen))
        column.addView(action("Cancel") { onCancel() })
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        recognizer = createRecognizer()
        recognizer?.setRecognitionListener(listener)
        listen()
    }

    private fun createRecognizer(): SpeechRecognizer? {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return null
        return if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
    }

    private fun listen() {
        lastFinal = ""
        if (recognizer == null) {
            status.text = "No speech recognizer installed"
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Microphone not granted. Open YaBoard settings."
            return
        }
        status.text = "Listening…"
        recognizer?.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                if (!fallbackToDefaultLanguage) {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "yue-Hant-HK")
                }
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)`r`n                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            },
        )
    }

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission missing"
        else -> "Error $error. Tap retry."
    }

    private fun action(label: String, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            setOnClickListener { onClick() }
        }

    override fun onDetachedFromWindow() {
        recognizer?.destroy()
        recognizer = null
        super.onDetachedFromWindow()
    }
}
