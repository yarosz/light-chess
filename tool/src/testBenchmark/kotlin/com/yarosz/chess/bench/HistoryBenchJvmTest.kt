package com.yarosz.chess.bench

import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [HistoryBench] on this JVM (`mise run bench-history-jvm`, decision log PV96). Skipped unless
 * -Dbench.history=<repeats> (-Dbench.history.sizes=50,500 for other sizes); writes build/bench-history-jvm.txt.
 */
class HistoryBenchJvmTest {
    @Test
    fun `what an uncapped History costs`() {
        val repeats = System.getProperty("bench.history")?.toIntOrNull()
        assumeTrue("set -Dbench.history=<repeats>", repeats != null && repeats > 0)
        val dir = Files.createTempDirectory("history-bench").toFile()
        val lines = mutableListOf<String>()
        try {
            val sizes = System.getProperty("bench.history.sizes")?.split(',')?.map { it.trim().toInt() } ?: HistoryBench.SIZES
            HistoryBench.run(dir, repeats!!, { lines += it; println("HistoryBench: $it") }, sizes)
        } finally {
            dir.deleteRecursively()
        }
        File("build/bench-history-jvm.txt").writeText(lines.joinToString("\n", postfix = "\n"))
        assertEquals("done", lines.last())
    }

    @Test
    fun `the benchmark runs end to end at a small size`() {
        val dir = Files.createTempDirectory("history-bench").toFile()
        val lines = mutableListOf<String>()
        try {
            HistoryBench.run(dir, 1, { lines += it }, sizes = listOf(3))
        } finally {
            dir.deleteRecursively()
        }
        assertEquals("done", lines.last())
        assertEquals("history online n=3 syncCalls=0 keptAfterSync=3", lines.single { it.startsWith("history online n=3 syncCalls") })
        val sample = lines.single { it.startsWith("history online sample ") }
        println(sample)
    }
}
