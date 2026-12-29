package com.cadence.player

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the details of the last few crashes on the phone. Nothing is ever sent anywhere by itself:
 * the person can share them from Settings.
 */
object CrashLog {
    private const val KEEP_CHARS = 40_000
    private lateinit var file: File
    private lateinit var seen: File

    fun install(context: Context) {
        file = File(context.filesDir, "crashes.txt")
        seen = File(context.filesDir, "crashes.new")
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { save(version, thread.name, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun save(version: String?, thread: String, error: Throwable) {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val entry = "Cadence $version · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}\n$time · $thread\n$trace\n"
        val older = if (file.exists()) file.readText() else ""
        file.writeText((entry + older).take(KEEP_CHARS))
        seen.writeText("1")
    }

    fun read(): String? = runCatching { file.takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() } }.getOrNull()

    /** True once after a crash, so the app can mention it a single time. */
    fun takeNew(): Boolean = runCatching { seen.exists() && seen.delete() }.getOrDefault(false)

    fun clear() {
        runCatching { file.delete() }
        runCatching { seen.delete() }
    }
}
