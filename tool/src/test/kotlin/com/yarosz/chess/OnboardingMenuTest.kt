package com.yarosz.chess

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** PV94: How to play's Menu is How to play's alone, and holds nothing that reaches a saved Game. */
class OnboardingMenuTest {

    private val sources = File("src/main/kotlin/com/yarosz/chess").walkTopDown().filter { it.extension == "kt" }.toList()

    @Test
    fun `only How to play opens its Menu, never a Game's board`() {
        val openers = sources.filter { "OnboardingMenuScreen(" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("OnboardingMenuScreen.kt", "OnboardingScreen.kt"), openers)
    }

    @Test
    fun `How to play's Menu reads no owner`() {
        val text = File("src/main/kotlin/com/yarosz/chess/OnboardingMenuScreen.kt").readText()
        for (owner in listOf("GameOwner", "PuzzleOwner", "FriendOwner", "ModeOwner", "filesDir")) {
            assertFalse(owner in text, "OnboardingMenuScreen.kt names $owner")
        }
    }
}
