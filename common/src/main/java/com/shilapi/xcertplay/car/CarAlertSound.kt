package com.shilapi.xcertplay.car

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.CarAlert
import java.util.Locale

/**
 * Makes an alert heard, so the driver doesn't have to be looking at the screen: a beep, then the
 * title spoken in Portuguese when a text-to-speech voice is installed. Info alerts stay silent.
 */
class CarAlertSound(context: Context, private val log: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var speech: TextToSpeech? = null
    private var speechReady = false

    init {
        speech = TextToSpeech(context.applicationContext) { status ->
            val engine = speech ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) {
                log("alert sound: no text-to-speech engine (status $status)")
                return@TextToSpeech
            }
            val result = engine.setLanguage(Locale("pt", "BR"))
            speechReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
            log("alert sound: text-to-speech ${if (speechReady) "ready" else "has no pt-BR voice ($result)"}")
        }
    }

    fun play(alert: CarAlert) {
        if (alert.level == AlertLevel.INFO) return
        val beeps = if (alert.level == AlertLevel.CRITICAL) 3 else 1
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME)
            repeat(beeps) { index ->
                main.postDelayed({ runCatching { tone.startTone(ToneGenerator.TONE_PROP_BEEP2, BEEP_MILLIS) } }, index * BEEP_GAP_MILLIS)
            }
            main.postDelayed({ tone.release() }, beeps * BEEP_GAP_MILLIS + BEEP_MILLIS)
        }.onFailure { log("alert sound: beep failed: $it") }
        if (speechReady) {
            main.postDelayed({
                speech?.speak("Atenção. ${alert.title}", TextToSpeech.QUEUE_FLUSH, null, alert.key)
            }, beeps * BEEP_GAP_MILLIS + 200L)
        }
    }

    fun close() {
        main.removeCallbacksAndMessages(null)
        speech?.shutdown()
        speech = null
    }

    private companion object {
        const val TONE_VOLUME = 90
        const val BEEP_MILLIS = 350
        const val BEEP_GAP_MILLIS = 600L
    }
}
