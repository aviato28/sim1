package app.nook.log

import java.io.File

/**
 * Two-file rolling log: when the active file reaches [maxBytesPerFile] it becomes the backup
 * and a new active file starts, so total disk use stays under ~2 x [maxBytesPerFile].
 */
class RollingFileLog(
    dir: File,
    private val maxBytesPerFile: Long = 512 * 1024,
) {
    private val active = File(dir, "nook-log.txt")
    private val backup = File(dir, "nook-log.1.txt")

    init {
        dir.mkdirs()
    }

    @Synchronized
    fun append(line: String) {
        runCatching {
            if (active.length() >= maxBytesPerFile) {
                backup.delete()
                active.renameTo(backup)
            }
            active.appendText(line + "\n")
        }
    }

    /** Persisted lines, oldest first, limited to the last [limit]. */
    @Synchronized
    fun readLines(limit: Int): List<String> = runCatching {
        (backup.takeIf { it.exists() }?.readLines().orEmpty() +
            active.takeIf { it.exists() }?.readLines().orEmpty()).takeLast(limit)
    }.getOrDefault(emptyList())
}
