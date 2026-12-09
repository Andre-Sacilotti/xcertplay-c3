package com.shilapi.xcertplay.car

import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.ObdReading
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes every live OBD reading of one connection to a CSV file, so a log export carries real
 * driving data from this car: the basis for tuning alert thresholds and the consumption estimate.
 * Keeps the newest files within [MAX_FILES] and [MAX_BYTES]. Thread-safe; readings arrive on the monitor thread.
 */
class ObdCsvRecorder(private val directory: File, private val log: (String) -> Unit) : Closeable {
    private var writer: BufferedWriter? = null
    private var lastFlushMillis = 0L
    private var rows = 0

    @Synchronized
    fun start(protocol: String?) {
        close()
        runCatching {
            directory.mkdirs()
            prune()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val file = File(directory, "obd-$stamp.csv")
            writer = file.bufferedWriter().also {
                it.write("# protocol=${protocol ?: "?"}\n")
                it.write("time_ms,pid,name,value,text\n")
            }
            rows = 0
            log("obd: recording to ${file.name}")
        }.onFailure { log("obd: recording unavailable: ${it.message}") }
    }

    @Synchronized
    fun record(reading: ObdReading, nowMillis: Long = System.currentTimeMillis()) {
        val out = writer ?: return
        val name = if (reading.pid < 0) "battery" else ObdPids.get(reading.pid)?.nameEn ?: "pid"
        val pid = if (reading.pid < 0) "ATRV" else "%02X".format(reading.pid)
        runCatching {
            out.write("$nowMillis,$pid,${name.replace(',', ' ')},${reading.value ?: ""},${reading.text.replace(',', '.')}\n")
            rows++
            // Flush every few seconds: the head unit loses power when the ignition goes off.
            if (nowMillis - lastFlushMillis >= FLUSH_PERIOD_MILLIS) {
                out.flush()
                lastFlushMillis = nowMillis
            }
        }
    }

    @Synchronized
    override fun close() {
        writer?.let { out ->
            runCatching { out.flush(); out.close() }
            log("obd: recording closed after $rows readings")
        }
        writer = null
    }

    /**
     * Keeps months of driving: a full tank to full tank comparison needs every drive in between.
     * About 1 MB per hour of driving, so with 1 GB the byte budget still lasts hundreds of hours
     * (the head unit has 22 GB free) and is the limit that normally applies.
     */
    private fun prune() {
        val files = directory.listFiles { file -> file.name.startsWith("obd-") && file.name.endsWith(".csv") }
            ?.sortedByDescending { it.name }.orEmpty()
        var bytes = 0L
        files.forEachIndexed { index, file ->
            bytes += file.length()
            if (index >= MAX_FILES - 1 || bytes > MAX_BYTES) file.delete()
        }
    }

    companion object {
        const val MAX_FILES = 5_000
        const val MAX_BYTES = 1_024L * 1024 * 1024
        private const val FLUSH_PERIOD_MILLIS = 5_000L

        /** The newest recordings first, for the log export. */
        fun recordings(directory: File): List<File> =
            directory.listFiles { file -> file.name.startsWith("obd-") && file.name.endsWith(".csv") }
                ?.sortedByDescending { it.name }.orEmpty()
    }
}
