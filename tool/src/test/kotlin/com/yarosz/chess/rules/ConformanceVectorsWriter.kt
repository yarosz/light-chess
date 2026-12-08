package com.yarosz.chess.rules

import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test

/** Writes the conformance vectors into the directory named by -Dconformance.write (scripts/conformance-vectors.sh). */
class ConformanceVectorsWriter {
    @Test
    fun `write the conformance vectors`() {
        val dir = System.getProperty("conformance.write")
        assumeTrue("set -Dconformance.write=<protocol checkout>/vectors", !dir.isNullOrEmpty())
        ConformanceVectors.write(File(dir!!))
    }
}
