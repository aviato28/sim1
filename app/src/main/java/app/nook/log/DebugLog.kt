package app.nook.log

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * In-memory ring buffer of the last [capacity] log lines, optionally mirrored to a
 * [RollingFileLog]. Never pass secrets (tokens, passwords, keys) to this class.
 */
class DebugLog(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val file: RollingFileLog? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lines = ArrayDeque<String>()
    private val writer = if (file != null) Executors.newSingleThreadExecutor { r ->
        Thread(r, "nook-log-writer").apply { isDaemon = true }
    } else null

    init {
        file?.readLines(capacity)?.let { lines.addAll(it) }
    }

    fun log(tag: String, message: String) {
        val line = "${timestamp(clock())} $tag: $message"
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > capacity) lines.removeFirst()
        }
        writer?.execute { file?.append(line) }
    }

    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

    fun text(): String = snapshot().joinToString("\n")

    val size: Int get() = synchronized(lines) { lines.size }

    private fun timestamp(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(millis))

    companion object {
        const val DEFAULT_CAPACITY = 2000
    }
}
