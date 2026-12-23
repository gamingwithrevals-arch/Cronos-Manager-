package com.cronosmanager.app.util

import android.content.Context
import android.os.Build
import com.cronosmanager.app.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Lightweight built-in crash & diagnostic logger (privacy-scrubbed, size-capped at 256 KB).
 * Records uncaught exceptions before forwarding to Android's default handler, plus non-fatal
 * engine or file errors, viewable and copyable directly from Settings -> Diagnostics.
 */
object CrashLog {
    private const val MAX_BYTES = 256L * 1024L
    private val lock = Any()
    @Volatile private var appContext: Context? = null
    @Volatile private var installed = false

    private val secretRegex = Regex(
        """(?i)\b(password|passwd|pass|pwd|token|secret|api_?key|authorization|bearer)(["']?\s*[:=]\s*)("[^"\n]*"|'[^'\n]*'|\S+)""",
    )
    private val emailRegex = Regex("""[\w.+-]+@[\w-]+(?:\.[\w-]+)+""")
    private val ipRegex = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?\b""")

    fun install(context: Context) {
        appContext = context.applicationContext
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                record("UNCAUGHT[${thread.name}]", throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun record(tag: String, error: Throwable?) {
        if (error == null) return
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        appendEntry(tag, sw.toString())
    }

    fun record(tag: String, message: String) {
        if (message.isBlank()) return
        appendEntry(tag, message)
    }

    fun read(context: Context): String = synchronized(lock) {
        val f = logFile(context)
        if (!f.isFile) return ""
        runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    fun clear(context: Context) = synchronized(lock) {
        runCatching { logFile(context).delete() }
    }

    fun sizeBytes(context: Context): Long {
        val f = logFile(context)
        return if (f.isFile) f.length() else 0L
    }

    private fun logFile(context: Context): File =
        File(File(context.applicationContext.filesDir, "diagnostics"), "cronos-log.txt")

    private fun scrub(raw: String): String {
        var s = secretRegex.replace(raw) { "${it.groupValues[1]}${it.groupValues[2]}<redacted>" }
        s = emailRegex.replace(s, "<email>")
        s = ipRegex.replace(s, "<ip>")
        return s
    }

    private fun appendEntry(tag: String, body: String) {
        val ctx = appContext ?: return
        synchronized(lock) {
            runCatching {
                val f = logFile(ctx)
                f.parentFile?.mkdirs()
                if (f.isFile && f.length() > MAX_BYTES) {
                    val tail = f.readText(Charsets.UTF_8).takeLast((MAX_BYTES / 2).toInt())
                    f.writeText(tail, Charsets.UTF_8)
                }
                val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val header = "=== ${sdf.format(Date())} · v${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (${Build.MODEL}) · $tag ===\n"
                val entry = header + scrub(body.trim()).take(8_192) + "\n\n"
                f.appendText(entry, Charsets.UTF_8)
            }
        }
    }
}
