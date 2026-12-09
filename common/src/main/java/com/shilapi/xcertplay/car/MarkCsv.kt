package com.shilapi.xcertplay.car

import com.shilapi.xcertplay.obd.ObdPids
import java.util.Locale

/** The CSV of a "Marcar" press: one row per second of [CarInsightsHost.chartHistory], one column per value. */
object MarkCsv {
    /** The columns that come first, and the values the log line names. */
    val ORDER = listOf(0x0D, 0x0C, 0x05, 0x04, 0x0B, 0x0F, 0x11, 0x0E, 0x06, 0x07, 0x14, 0x2F, ObdPids.BATTERY_VOLTAGE)

    /** `speed_km_h`-style column name from the PID's English name and unit. */
    fun columnName(pid: Int): String {
        val info = ObdPids.get(pid) ?: return "pid_%02x".format(Locale.US, pid)
        val words = (info.nameEn + " " + info.unit.replace("%", "pct").replace("°", ""))
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        return if (pid == ObdPids.BATTERY_VOLTAGE) words else "%02x_%s".format(Locale.US, pid, words)
    }

    /**
     * Header `epoch_ms,offset_s,<columns>`; offset_s counts back from the newest row (0). Values
     * missing in a row are left empty.
     */
    fun format(samples: List<CarInsightsHost.MetricSample>): String {
        val pids = samples.flatMap { it.values.keys }.toSet()
        val columns = ORDER.filter { it in pids } + pids.filter { it !in ORDER }.sorted()
        val newest = samples.lastOrNull()?.atMillis ?: 0L
        return buildString {
            append("epoch_ms,offset_s")
            for (pid in columns) append(',').append(columnName(pid))
            append('\n')
            for (sample in samples) {
                append(sample.atMillis).append(',')
                append(String.format(Locale.US, "%.1f", (sample.atMillis - newest) / 1000.0))
                for (pid in columns) {
                    append(',')
                    sample.values[pid]?.let { append(String.format(Locale.US, "%.2f", it)) }
                }
                append('\n')
            }
        }
    }
}
