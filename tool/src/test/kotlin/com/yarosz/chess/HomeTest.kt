package com.yarosz.chess

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Home's rows (N11), where Chess opens (N2, N16) and where each row leads. */
class HomeTest {

    @Test
    fun `Home lists its rows in N11's order, Beta feedback while beta is on, Settings last with its asterisk after an update (PV72, PV75, PV76, PV98)`() {
        val rows = HomeRows.of(unseen = true, whatsNew = true, beta = true)
        assertEquals(
            listOf("Puzzles", "Play the computer", "Play in person", "Play online*", "History", "Beta feedback", "Settings*"),
            rows.map { it.text },
        )
        assertEquals(HomeEntry.entries, rows.map { it.entry }, "one row per entry, in the enum's order")
    }

    @Test
    fun `Pieces, the Player Rating and Missed have left Home (N11, Q1)`() {
        val texts = HomeRows.of(false).map { it.text }
        assertTrue(texts.none { Regex("""\d{3,4}""").containsMatchIn(it) }, "no Home row shows the rating: $texts")
        for (gone in listOf(UiCopy.PIECES, UiCopy.PLAYER_RATING, UiCopy.MISSED)) {
            assertTrue(texts.none { it.startsWith(gone) }, "\"$gone\" is not on Home")
        }
    }

    @Test
    fun `Play online shows its asterisk only with Unseen News, and not at all without the Relay (W6, W8, PV62)`() {
        assertTrue(UiCopy.PLAY_ONLINE in HomeRows.of(false).map { it.text })
        val off = HomeRows.of(null)
        assertTrue(off.none { it.entry == HomeEntry.PLAY_FRIEND })
        assertEquals(5, off.size)
        assertEquals(off.map { it.entry }, HomeRows.of(null, whatsNew = true).map { it.entry }, "What's new adds no row (PV75)")
        // Games and Settings are always there, Puzzles included (N1, PV72).
        assertTrue(off.any { it.entry == HomeEntry.GAMES } && off.any { it.entry == HomeEntry.SETTINGS })
    }

    /**
     * N11 with N10's rule, at LD1's size: Home's rows under the top bar fit the LP3's app area, with
     * or without beta. Six rows ("Play in person" and "Settings*" included, PV75, PV98) keep LD1's
     * [Rows.HOME_ROW_PADDING]; seven (Beta feedback, PV76) fit only at [Rows.HOME_ROW_PADDING_SEVEN].
     * A `Heading` row is 38 design px at a line height of 1.35 (33.3 dp on the LP3) and its padding
     * above and below, each on one line; the bar is 40 dp and [Rows.HOME_TOP] sits above the first row.
     */
    @Test
    fun `Home fits one screen on the LP3, beta on or off (N11, N10, LD1)`() {
        val line = AkkuratProxy.size(38f) * 1.35f
        val room = 360f - 2 * 24f
        fun height(rows: List<HomeRow>): Float = 40f + Rows.HOME_TOP.value + rows.sumOf { row ->
            val lines = if (AkkuratProxy.width(row.text, 38f) <= room) 1 else 2
            (lines * line + 2 * Rows.homeRowPadding(rows.size).value).toDouble()
        }.toFloat()
        for (beta in listOf(false, true)) {
            val rows = HomeRows.of(true, whatsNew = true, beta = beta)
            assertEquals(if (beta) 7 else 6, rows.size)
            assertTrue(height(rows) <= 389f, "beta $beta: ${height(rows)} dp of 389")
        }
        assertEquals(Rows.HOME_ROW_PADDING, Rows.homeRowPadding(6), "six rows keep LD1's spacing")
    }

    @Test
    fun `Chess opens on the place last used, the Puzzle board over the Puzzles page (N16, A10)`() {
        assertEquals(listOf(Place.HOME, Place.PUZZLES, Place.PUZZLE), Navigation.launch(Mode.PUZZLES, friendsOn = true))
        assertEquals(listOf(Place.HOME, Place.COMPUTER), Navigation.launch(Mode.GAME, friendsOn = true))
        assertEquals(listOf(Place.HOME, Place.PLAY_FRIEND), Navigation.launch(Mode.FRIEND, friendsOn = true))
        assertEquals(listOf(Place.HOME, Place.IN_PERSON), Navigation.launch(Mode.IN_PERSON, friendsOn = false))
        // With the Relay URL empty the friend mode shows the Puzzle (Y6), over its page.
        assertEquals(listOf(Place.HOME, Place.PUZZLES, Place.PUZZLE), Navigation.launch(Mode.FRIEND, friendsOn = false))
    }

    @Test
    fun `the launch stack follows mode txt, and a missing file opens the Puzzle (R4 10)`() {
        val puzzle = listOf(Place.HOME, Place.PUZZLES, Place.PUZZLE)
        for ((written, stack) in listOf(null to puzzle, "PUZZLES" to puzzle, "GAME" to listOf(Place.HOME, Place.COMPUTER), "IN_PERSON" to listOf(Place.HOME, Place.IN_PERSON), "FRIEND" to listOf(Place.HOME, Place.PLAY_FRIEND), "nonsense" to puzzle)) {
            val dir = Files.createTempDirectory("mode").toFile()
            try {
                if (written != null) dir.resolve(ModeOwner.FILE).writeText(written)
                assertEquals(stack, Navigation.launch(ModeOwner.of(dir).mode.value, friendsOn = true), "mode.txt $written")
            } finally {
                ModeOwner.forget(dir)
                dir.deleteRecursively()
            }
        }
    }

    @Test
    fun `a Home row leads one step up, Puzzles to its page, Play the computer to the Game in progress or the new-game page (N11, R4 11)`() {
        assertEquals(Place.COMPUTER, Navigation.open(HomeEntry.PLAY_COMPUTER, gameInProgress = true))
        assertEquals(Place.NEW_GAME, Navigation.open(HomeEntry.PLAY_COMPUTER, gameInProgress = false))
        assertEquals(Place.IN_PERSON, Navigation.open(HomeEntry.PLAY_IN_PERSON, gameInProgress = false, inPersonInProgress = true))
        assertEquals(Place.IN_PERSON_NEW_GAME, Navigation.open(HomeEntry.PLAY_IN_PERSON, gameInProgress = true, inPersonInProgress = false))
        assertEquals(Place.PUZZLES, Navigation.open(HomeEntry.PUZZLES, false), "the page, not the board (N12)")
        assertEquals(Place.PLAY_FRIEND, Navigation.open(HomeEntry.PLAY_FRIEND, false))
        assertEquals(Place.GAMES, Navigation.open(HomeEntry.GAMES, false))
        assertEquals(Place.SETTINGS, Navigation.open(HomeEntry.SETTINGS, false), "Settings, where About now is (PV72)")
        for (entry in HomeEntry.entries) for (inProgress in listOf(true, false)) {
            assertTrue(Navigation.open(entry, inProgress) != Place.HOME, "no row leads back to Home")
        }
    }

    @Test
    fun `the Puzzles page's rows lead to the board and to its pages (N16)`() {
        assertEquals(Place.PUZZLE, PuzzlesRows.open(PuzzlesEntry.START))
        assertEquals(Place.MISSED, PuzzlesRows.open(PuzzlesEntry.MISSED))
        assertEquals(Place.PAST_PUZZLES, PuzzlesRows.open(PuzzlesEntry.PAST_PUZZLES))
        assertEquals(Place.PLAYER_RATING, PuzzlesRows.open(PuzzlesEntry.PLAYER_RATING))
    }

    @Test
    fun `the places write mode txt, the pages never (N2, N16)`() {
        assertEquals(Mode.PUZZLES, Navigation.mode(Place.PUZZLES))
        assertEquals(Mode.PUZZLES, Navigation.mode(Place.PUZZLE))
        assertEquals(Mode.GAME, Navigation.mode(Place.COMPUTER))
        assertEquals(Mode.FRIEND, Navigation.mode(Place.PLAY_FRIEND))
        assertEquals(Mode.IN_PERSON, Navigation.mode(Place.IN_PERSON))
        for (page in listOf(Place.HOME, Place.NEW_GAME, Place.IN_PERSON_NEW_GAME, Place.PLAYER_RATING, Place.MISSED, Place.PAST_PUZZLES, Place.GAMES, Place.SETTINGS)) {
            assertNull(Navigation.mode(page), "$page")
        }
    }

    /**
     * The SDK's back stack as LightActivity keeps it: a level's [HomeNavigator] pushes a screen with the
     * callback its page runs when it goes back with a result; [done] is that (a page popped, then its
     * callback), [back] system Back (popped, no result). Each screen that opens places (Home, the
     * Puzzles page) has a navigator of its own, pushing onto the same stack. [modes] records what
     * reaches `mode.txt`.
     */
    private class Stack {
        val places = mutableListOf(Place.HOME)
        val modes = mutableListOf<Mode>()
        private val callbacks = mutableListOf<(() -> Unit)?>(null)
        private fun navigator() = HomeNavigator(setMode = { modes += it }) { place, onDone ->
            places += place
            callbacks += onDone
        }

        /** Home's navigator, and the Puzzles page's (a screen of its own, the same stack). */
        val home = navigator()
        val puzzles = navigator()

        fun done() {
            places.removeAt(places.lastIndex)
            callbacks.removeAt(callbacks.lastIndex)?.invoke()
        }

        fun back() {
            places.removeAt(places.lastIndex)
            callbacks.removeAt(callbacks.lastIndex)
        }
    }

    @Test
    fun `the launch puts the whole launch stack over Home and writes no mode, and back walks down the levels (N16)`() {
        for (mode in Mode.entries) for (friendsOn in listOf(true, false)) {
            val stack = Stack()
            stack.home.launch(mode, friendsOn)
            val launched = Navigation.launch(mode, friendsOn)
            assertEquals(launched, stack.places, "$mode, Relay ${if (friendsOn) "set" else "empty"}")
            assertEquals(emptyList(), stack.modes, "the launch reads mode.txt, never writes it")
            for (depth in launched.indices.reversed().drop(1)) {
                stack.back()
                assertEquals(launched.take(depth + 1), stack.places, "back from the launch's top goes one level down")
            }
            assertEquals(listOf(Place.HOME), stack.places)
        }
    }

    @Test
    fun `Start replaces the new-game page with the board, so back from the board goes to Home (N2)`() {
        val stack = Stack()
        stack.home.open(Place.NEW_GAME)
        assertEquals(listOf(Place.HOME, Place.NEW_GAME), stack.places)
        assertEquals(emptyList(), stack.modes, "the page writes no mode")
        stack.done()
        assertEquals(listOf(Place.HOME, Place.COMPUTER), stack.places)
        assertEquals(listOf(Mode.GAME), stack.modes)
        stack.back()
        assertEquals(listOf(Place.HOME), stack.places, "not back to the form")

        // System back from the form carries no result: Home, and no board.
        stack.home.open(Place.NEW_GAME)
        stack.back()
        assertEquals(listOf(Place.HOME), stack.places)
    }

    @Test
    fun `Start game on the In-person new-game page puts the In-person board in its place (N2, PV98)`() {
        val stack = Stack()
        stack.home.open(Navigation.open(HomeEntry.PLAY_IN_PERSON, gameInProgress = false, inPersonInProgress = false))
        assertEquals(listOf(Place.HOME, Place.IN_PERSON_NEW_GAME), stack.places)
        assertEquals(emptyList(), stack.modes, "the page writes no mode")
        stack.done()
        assertEquals(listOf(Place.HOME, Place.IN_PERSON), stack.places)
        assertEquals(listOf(Mode.IN_PERSON), stack.modes)
        stack.back()
        assertEquals(listOf(Place.HOME), stack.places, "not back to the form")
    }

    @Test
    fun `from the Puzzles page, a Missed replay and Reset rating replace their page with the board (N16)`() {
        for (page in listOf(Place.MISSED, Place.PLAYER_RATING)) {
            val stack = Stack()
            stack.home.open(Place.PUZZLES)
            stack.puzzles.open(page)
            assertEquals(listOf(Place.HOME, Place.PUZZLES, page), stack.places)
            stack.done()
            assertEquals(listOf(Place.HOME, Place.PUZZLES, Place.PUZZLE), stack.places, "$page")
            assertEquals(listOf(Mode.PUZZLES, Mode.PUZZLES), stack.modes, "$page: the Puzzles page, then the board")
            stack.back()
            assertEquals(listOf(Place.HOME, Place.PUZZLES), stack.places, "back from the board goes to the Puzzles page")
            stack.back()
            assertEquals(listOf(Place.HOME), stack.places)
        }
    }

    @Test
    fun `the Puzzles page's first row puts the board over it, and Past Puzzles only goes back (N16)`() {
        val stack = Stack()
        stack.home.open(Place.PUZZLES)
        stack.puzzles.open(PuzzlesRows.open(PuzzlesEntry.START))
        assertEquals(listOf(Place.HOME, Place.PUZZLES, Place.PUZZLE), stack.places)
        stack.back()
        stack.puzzles.open(Place.PAST_PUZZLES)
        stack.done()
        assertEquals(listOf(Place.HOME, Place.PUZZLES), stack.places, "Past Puzzles replaces nothing")
    }

    @Test
    fun `the stack is never deeper than root, place, page, detail (N16)`() {
        // The deepest: Home, the Puzzles page, the board (its Menu the detail over it).
        for (page in Place.entries) {
            val stack = Stack()
            stack.home.open(Place.PUZZLES)
            stack.puzzles.open(page)
            if (stack.places.size == 3) stack.done()
            assertTrue(stack.places.size <= 3, "${stack.places}")
        }
    }

    @Test
    fun `a place opened from Home writes its mode, a page doesn't, and Games and Settings replace nothing (N2)`() {
        val stack = Stack()
        for ((place, mode) in listOf(Place.PUZZLES to Mode.PUZZLES, Place.COMPUTER to Mode.GAME, Place.IN_PERSON to Mode.IN_PERSON, Place.PLAY_FRIEND to Mode.FRIEND)) {
            stack.home.open(place)
            assertEquals(mode, stack.modes.last(), "$place")
            stack.back()
        }
        for (page in listOf(Place.GAMES, Place.SETTINGS)) {
            stack.home.open(page)
            stack.done()
            assertEquals(listOf(Place.HOME), stack.places, "$page goes back to Home")
        }
        assertEquals(4, stack.modes.size, "only the four places wrote")
        stack.home.open(Place.HOME)
        assertEquals(listOf(Place.HOME), stack.places, "Home is never pushed over itself")
    }
}
