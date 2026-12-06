package com.shilapi.xcertplay

import android.content.Context
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Appends uncaught exceptions to `logs/crash.txt` next to the session log, so "Export log" carries
 * them off a head unit that has no PC or ADB attached; Android's own crash handling then continues.
 */
object CrashRecorder {
    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val directory = File(app.getExternalFilesDir(null) ?: app.filesDir, "logs")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                directory.mkdirs()
                FileWriter(File(directory, "crash.txt"), true).use { writer ->
                    val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                    writer.write("\n===== $time thread=${thread.name}\n")
                    writer.write(error.stackTraceToString())
                }
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
