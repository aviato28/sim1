package app.nook.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DebugLogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun keepsOnlyLastCapacityLines() {
        val log = DebugLog(capacity = 3)
        repeat(10) { log.log("t", "line $it") }
        val lines = log.snapshot()
        assertEquals(3, lines.size)
        assertTrue(lines.first().endsWith("t: line 7"))
        assertTrue(lines.last().endsWith("t: line 9"))
    }

    @Test
    fun defaultCapacityIs2000() {
        val log = DebugLog()
        repeat(2500) { log.log("t", "$it") }
        assertEquals(2000, log.size)
    }

    @Test
    fun linesCarryTimestamp() {
        val log = DebugLog(clock = { 0L })
        log.log("tag", "hello")
        assertTrue(Regex("""^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} tag: hello$""").matches(log.snapshot().single()))
    }

    @Test
    fun rollingFileStaysBoundedAndReloads() {
        val file = RollingFileLog(tmp.root, maxBytesPerFile = 200)
        repeat(100) { file.append("line number $it") }
        val total = tmp.root.listFiles()!!.sumOf { it.length() }
        assertTrue("size $total", total < 600)
        assertEquals("line number 99", file.readLines(1000).last())
        assertEquals(2, file.readLines(2).size)
    }
}
