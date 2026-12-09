package com.yarosz.chess

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The beta switch (PV76): seven taps offer it, the phone keeps it, and a build without a beta has none. */
class BetaTest {

    private val filesDir: File = Files.createTempDirectory("beta").toFile()

    @AfterTest
    fun cleanUp() {
        BetaOwner.forget(filesDir)
        filesDir.deleteRecursively()
    }

    /** A process starting over [filesDir]. */
    private fun restart(available: Boolean = true): BetaOwner {
        BetaOwner.forget(filesDir)
        return BetaOwner.of(filesDir, available)
    }

    private fun VersionTaps.tapTimes(n: Int): List<BetaOffer?> = List(n) { tap() }

    @Test
    fun `beta is off on a fresh install, with no feature on`() {
        val beta = restart()
        assertFalse(beta.on.value)
        assertFalse(beta.isOn(BetaFeature.FAX_NUMBERS))
        assertEquals(emptyList(), beta.features())
    }

    @Test
    fun `seven taps offer to turn beta on, and seven more while it is on offer to turn it off`() {
        val beta = restart()
        val taps = VersionTaps(beta, available = true)
        assertEquals(List(6) { null }, taps.tapTimes(6))
        assertEquals(BetaOffer.TURN_ON, taps.tap())
        beta.set(true)
        assertTrue(beta.isOn(BetaFeature.FAX_NUMBERS))
        assertEquals(List(6) { null } + BetaOffer.TURN_OFF, taps.tapTimes(7))
        beta.set(false)
        assertFalse(beta.isOn(BetaFeature.FAX_NUMBERS))
    }

    @Test
    fun `NO leaves beta as it was, and the next seven taps offer again`() {
        val beta = restart()
        val taps = VersionTaps(beta, available = true)
        assertEquals(BetaOffer.TURN_ON, taps.tapTimes(7).last())
        assertEquals(List(6) { null } + BetaOffer.TURN_ON, taps.tapTimes(7))
        assertFalse(beta.on.value)
    }

    @Test
    fun `beta on turns on every feature in the registry`() {
        val beta = restart()
        beta.set(true)
        assertEquals(BetaFeature.entries, beta.features())
        assertEquals(listOf("fax-numbers"), beta.features().map { it.wire })
    }

    @Test
    fun `the switch is kept across a restart, on and then off`() {
        restart().set(true)
        assertTrue(restart().isOn(BetaFeature.FAX_NUMBERS))
        assertEquals("on", File(filesDir, BetaOwner.FILE).readText())
        restart().set(false)
        assertFalse(restart().on.value)
    }

    @Test
    fun `an unreadable beta txt reads as off`() {
        File(filesDir, BetaOwner.FILE).writeText("maybe")
        assertFalse(restart().on.value)
    }

    @Test
    fun `a build without a beta has nothing on and offers nothing, whatever the phone saved`() {
        restart().set(true)
        val beta = restart(available = false)
        assertFalse(beta.on.value)
        assertFalse(beta.isOn(BetaFeature.FAX_NUMBERS))
        assertEquals(emptyList(), beta.features())
        assertNull(VersionTaps(beta, available = false).tapTimes(21).firstOrNull { it != null })
        assertTrue(restart().on.value, "a later build with a beta finds it as it was left")
    }
}
