package com.shilapi.xcertplay.car

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.ui.i18n.tr
import com.shilapi.xcertplay.ui.i18n.trOr
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Makes an alert heard, so the driver doesn't have to be looking at the screen. The plan's four
 * levels: Crítico plays two notes and speaks a sentence in Portuguese (when a pt-BR voice is
 * installed), and repeats every [REPEAT_MILLIS] while the alert lasts; Atenção plays one note;
 * Info is silent.
 *
 * Whether a critical alert still lasts comes from [follow] (the insights' active alerts), or
 * from [update] with the list. Without either it plays once.
 */
class CarAlertSound(context: Context, private val log: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var insights: CarInsightsHost? = null
    private var reported: List<CarAlert>? = null
    /** Critical alerts being repeated, by key, with the instance (raise time) they belong to. */
    private val repeating = HashMap<String, Long>()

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
        current = this
    }

    /** Lets critical alerts repeat while [host] still lists them as active; main thread. */
    fun follow(host: CarInsightsHost) {
        insights = host
    }

    /** The alerts active now (the car screens call this when they change); ends finished repeats. */
    fun update(active: List<CarAlert>) {
        reported = active
        val keys = active.mapTo(HashSet()) { it.key }
        repeating.keys.retainAll(keys)
    }

    /** First sound of a newly raised alert; main thread. */
    fun play(alert: CarAlert) {
        when (alert.level) {
            AlertLevel.INFO -> return
            AlertLevel.WARNING -> notes(WARNING_NOTES)
            AlertLevel.CRITICAL -> {
                notes(CRITICAL_NOTES)
                speak(alert)
                if (repeating.put(alert.key, alert.sinceMillis) == null) scheduleRepeat(alert)
            }
        }
    }

    fun close() {
        main.removeCallbacksAndMessages(null)
        repeating.clear()
        speech?.shutdown()
        speech = null
        if (current === this) current = null
    }

    private fun scheduleRepeat(alert: CarAlert) {
        main.postDelayed({
            if (repeating[alert.key] == null) return@postDelayed
            val latest = stillActive(alert.key)
            if (latest == null) {
                repeating.remove(alert.key)
                return@postDelayed
            }
            notes(CRITICAL_NOTES)
            speak(latest)
            scheduleRepeat(latest)
        }, REPEAT_MILLIS)
    }

    /** The alert as it is now, while it is still critical and active; null when it ended or nothing tells. */
    private fun stillActive(key: String): CarAlert? {
        val active = insights?.alerts ?: reported ?: return null
        return active.firstOrNull { it.key == key && it.level == AlertLevel.CRITICAL }
    }

    private fun speak(alert: CarAlert) {
        if (!speechReady) return
        val sentence = spokenSentence(alert)
        main.postDelayed({
            speech?.speak(sentence, TextToSpeech.QUEUE_FLUSH, null, alert.key)
        }, CRITICAL_NOTES.sumOf { it.millis + NOTE_GAP_MILLIS }.toLong() + 150L)
    }

    /** One short sentence; the same words as the banner. */
    private fun spokenSentence(alert: CarAlert): String {
        val key = "dash.alerts.spoken.${alert.kind.name.lowercase(Locale.ROOT)}"
        return trOr(key, "").ifBlank { alert.title.ifBlank { tr("dash.alerts.spoken.generic") } }
    }

    private class Note(val hz: Double, val millis: Int)

    /** Synthesised so it sounds the same on every head unit: soft attack, bell-like decay. */
    private fun notes(notes: List<Note>) {
        runCatching {
            val pcm = render(notes)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
            main.postDelayed({ runCatching { track.release() } }, pcm.size * 1000L / SAMPLE_RATE + 200L)
        }.onFailure { log("alert sound: notes failed: $it") }
    }

    private fun render(notes: List<Note>): ShortArray {
        val gap = SAMPLE_RATE * NOTE_GAP_MILLIS / 1000
        val total = notes.sumOf { SAMPLE_RATE * it.millis / 1000 + gap }
        val out = ShortArray(total)
        var at = 0
        for (note in notes) {
            val length = SAMPLE_RATE * note.millis / 1000
            val attack = SAMPLE_RATE * 8 / 1000
            for (i in 0 until length) {
                val t = i.toDouble() / SAMPLE_RATE
                val envelope = min(1.0, i.toDouble() / attack) * exp(-t * 6.0) * min(1.0, (length - i).toDouble() / attack)
                // A touch of the octave makes it a chime rather than a test tone.
                val wave = sin(2 * PI * note.hz * t) + 0.25 * sin(4 * PI * note.hz * t)
                out[at + i] = (wave / 1.25 * envelope * AMPLITUDE * Short.MAX_VALUE).toInt().toShort()
            }
            at += length + gap
        }
        return out
    }

    companion object {
        /** "Repete a cada 2 min enquanto durar." */
        const val REPEAT_MILLIS = 2 * 60_000L

        /** The instance the app made, for the car screens to [update]; null before or after. */
        @Volatile var current: CarAlertSound? = null
            private set

        private const val SAMPLE_RATE = 22_050
        private const val AMPLITUDE = 0.7
        private const val NOTE_GAP_MILLIS = 60
        private val WARNING_NOTES = listOf(Note(880.0, 260))
        private val CRITICAL_NOTES = listOf(Note(988.0, 280), Note(740.0, 420))
    }
}
