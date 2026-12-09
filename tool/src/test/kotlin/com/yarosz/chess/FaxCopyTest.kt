package com.yarosz.chess

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Players "exchange" fax numbers, never "swap" them (owner, 2026-12-08, PV79). */
class FaxCopyTest {
    @Test
    fun `no string in UiCopy says swap, except the rematch's Sides`() {
        val literal = Regex("\"(?:[^\"\\\\]|\\\\.)*\"")
        val swaps = File("src/main/kotlin/com/yarosz/chess/UiCopy.kt").readLines()
            .flatMap { line -> literal.findAll(line).map { it.value } }
            .filter { it.contains("swap", ignoreCase = true) }
        assertEquals(listOf("\"${UiCopy.REMATCH_DESCRIPTION}\""), swaps)
    }

    @Test
    fun `the fax numbers copy says exchange`() {
        assertEquals("Exchange fax numbers", UiCopy.EXCHANGE_FAX_NUMBERS)
        assertEquals("Exchange fax numbers with 6RSV?", UiCopy.exchangeQuestion("6RSV"))
    }
}
