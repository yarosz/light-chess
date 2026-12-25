package com.yarosz.chess

import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.correspondence.Halt
import com.yarosz.chess.correspondence.HaltReason
import com.yarosz.chess.correspondence.LogCodes
import com.yarosz.chess.games.Confirm
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.GameChoices
import com.yarosz.chess.games.GameData
import com.yarosz.chess.games.GameFlow
import com.yarosz.chess.games.GameRecord
import com.yarosz.chess.games.GameState
import com.yarosz.chess.games.InPersonFlow
import com.yarosz.chess.games.InPersonState
import com.yarosz.chess.games.SideChoice
import com.yarosz.chess.puzzles.MissedEntry
import com.yarosz.chess.puzzles.PuzzleData
import com.yarosz.chess.puzzles.PuzzleDifficulty
import com.yarosz.chess.puzzles.PuzzleFlow
import com.yarosz.chess.puzzles.Stage
import com.yarosz.chess.puzzles.TestPacks
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Resignation
import com.yarosz.chess.rules.Side
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import java.io.File
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What each board's Menu holds (N5, N17, N18) and what each strip carries beside its status (N3, N4, N9). */
class MenuTest {
    private val scenes = FriendScenes()

    @AfterTest
    fun cleanUp() = scenes.clean()

    /** Everything Home, Settings and the Puzzles page offer but Pieces (N11, N12, PV72): none of it belongs in a board's Menu (N5). */
    private val places = setOf(
        UiCopy.PUZZLES, UiCopy.PLAY_COMPUTER, UiCopy.PLAY_ONLINE, UiCopy.HISTORY, UiCopy.SETTINGS, UiCopy.NOTIFICATIONS, UiCopy.ABOUT, UiCopy.PLAYER_RATING, UiCopy.MISSED,
        UiCopy.PAST_PUZZLES,
    )

    private fun noPlaces(texts: List<String>) {
        for (text in texts) {
            assertFalse(text in places || text.startsWith(UiCopy.PLAYER_RATING) || text.startsWith(UiCopy.PUZZLES) ||
                text.startsWith(UiCopy.MISSED) || text.startsWith(UiCopy.PLAY_ONLINE) || text.startsWith("Puzzle "), "\"$text\" is a place")
        }
    }

    /** N17: Pieces is the last row, set apart from the actions, naming [set]. */
    private fun <A> piecesLast(menu: List<MenuItem<A>>, entry: A, set: PieceSet) {
        assertEquals(MenuItem(UiCopy.piecesRow(set), entry, gap = true, pieces = set), menu.last())
        assertEquals(1, menu.count { it.pieces != null }, "one Pieces row")
        assertTrue(menu.dropLast(1).none { it.gap }, "only Pieces is set apart")
    }

    private val level8 = GameFlow.start(GameState(), GameChoices(level = 8, side = SideChoice.WHITE), 1L, "2026.09.30")

    private fun inPerson(facing: Facing = Facing.PASS, vararg ucis: String): InPersonState =
        ucis.fold(InPersonFlow.start(InPersonFlow.open(null), facing, "2026.12.12")) { state, uci ->
            InPersonFlow.play(state, checkNotNull(state.game!!.game.position.moveFromUci(uci)) { uci })
        }

    @Test
    fun `the In-person Menu holds Agree to a draw, Resign, Takeback, the Facing, Moves and New game, then Pieces (PV99, PV100)`() {
        val fresh = InPersonMenu.of(inPerson())
        assertEquals(listOf("Agree to a draw", "Resign", "Phone · Hand it over", "Moves", "New game"), fresh.map { it.text }, "no Takeback before a Move")
        val played = InPersonMenu.of(inPerson(Facing.PASS, "e2e4"))
        assertEquals(
            listOf(InPersonMenuEntry.AGREE_DRAW, InPersonMenuEntry.RESIGN, InPersonMenuEntry.TAKEBACK, InPersonMenuEntry.FACING, InPersonMenuEntry.MOVES, InPersonMenuEntry.NEW_GAME),
            played.mapNotNull { it.entry },
        )
        noPlaces(played.map { it.text })
        for (set in PieceSet.entries) {
            val withPieces = InPersonMenu.of(inPerson(Facing.PASS, "e2e4"), set)
            assertEquals(played, withPieces.dropLast(1), "the actions unchanged")
            piecesLast(withPieces, InPersonMenuEntry.PIECES, set)
        }
    }

    @Test
    fun `the In-person Menu's Phone row stays in one place for every Facing (PV99)`() {
        assertEquals("Phone · Slide it across", InPersonMenu.of(inPerson(Facing.ACROSS)).single { it.entry == InPersonMenuEntry.FACING }.text)
        for (ucis in listOf(emptyArray<String>(), arrayOf("e2e4"), arrayOf("f2f3", "e7e5", "g2g4", "d8h4"))) {
            val rows = Facing.entries.map { InPersonMenu.of(inPerson(it, *ucis)).map { row -> row.entry } }
            assertEquals(1, rows.toSet().size, "the same rows after ${ucis.toList()}")
        }
    }

    @Test
    fun `Slide it across turns the In-person Menu and every page under it, and no other page (PV99)`() {
        val inPersonPages = setOf(MenuPage.IN_PERSON_MENU, MenuPage.IN_PERSON_NEW_GAME, MenuPage.IN_PERSON_FACING, MenuPage.IN_PERSON_MOVES)
        val black = inPerson(Facing.ACROSS, "e2e4")
        val resigned = InPersonFlow.resign(InPersonFlow.resign(black))
        for (page in MenuPage.entries) {
            assertEquals(page in inPersonPages, page.turned(black), "$page on Black's Move")
            for (state in listOf(inPerson(Facing.ACROSS), inPerson(Facing.PASS, "e2e4"), resigned, null)) assertFalse(page.turned(state), "$page")
        }
    }

    @Test
    fun `the In-person Menu asks Resign's second tap, and at a Result drops the in-play rows (B5, PV100)`() {
        val confirming = InPersonMenu.of(InPersonFlow.resign(inPerson()))
        assertEquals(MenuItem(UiCopy.RESIGN_CONFIRM, InPersonMenuEntry.RESIGN), confirming[1])

        val mated = InPersonMenu.of(inPerson(Facing.PASS, "f2f3", "e7e5", "g2g4", "d8h4"))
        assertEquals(listOf("Takeback", "Phone · Hand it over", "Moves", "New game"), mated.map { it.text }, "the mating Move can be taken back")
        val resigned = InPersonMenu.of(InPersonFlow.resign(InPersonFlow.resign(inPerson(Facing.PASS, "e2e4"))))
        assertEquals(listOf("Phone · Hand it over", "Moves", "New game"), resigned.map { it.text }, "no Takeback after a resignation")
        assertTrue(InPersonMenu.of(InPersonFlow.open(null)).isEmpty(), "no Game, no Menu")
    }

    @Test
    fun `the computer's Menu holds this board's actions only, in N5's order`() {
        val thinking = GameFlow.play(level8, level8.record!!.game.position.moveFromUci("e2e4")!!)
        val turn = GameFlow.computerReply(thinking, null)!!
        val yours = GameFlow.computerMoved(thinking, turn, "e7e5", 0)
        val menu = GameMenu.of(yours)
        assertEquals(
            listOf(GameMenuEntry.OFFER_DRAW, GameMenuEntry.RESIGN, GameMenuEntry.TAKEBACK, GameMenuEntry.FLIP, GameMenuEntry.MOVES, GameMenuEntry.THINK_TIME, GameMenuEntry.NEW_GAME),
            menu.mapNotNull { it.entry },
        )
        assertEquals(listOf("Offer draw", "Resign", "Takeback", "Flip board", "Moves", "Think Time · 3 s", "New game"), menu.map { it.text })
        noPlaces(menu.map { it.text })

        // N17: then Pieces, last and set apart, once the Piece Set is read (M4).
        for (set in PieceSet.entries) {
            val withPieces = GameMenu.of(yours, set)
            assertEquals(menu, withPieces.dropLast(1), "the actions unchanged")
            piecesLast(withPieces, GameMenuEntry.PIECES, set)
        }
        val over = GameState(GameData(), GameRecord(Game.of() + Resignation(Side.WHITE), Side.WHITE, level = 3))
        piecesLast(GameMenu.of(over, PieceSet.GEOMETRIC), GameMenuEntry.PIECES, PieceSet.GEOMETRIC)
    }

    @Test
    fun `while the computer thinks, the draw offer waits for the user's Move, lightened`() {
        val thinking = GameFlow.play(level8, level8.record!!.game.position.moveFromUci("e2e4")!!)
        val first = GameMenu.of(thinking).first()
        assertEquals(MenuItem<GameMenuEntry>(UiCopy.OFFER_DRAW_ON_YOUR_MOVE, lighten = true), first)
        noPlaces(GameMenu.of(thinking).map { it.text })
    }

    @Test
    fun `Resign asks for a second tap in place, and a Game that is over keeps only what still applies`() {
        val asking = level8.copy(confirming = Confirm.RESIGN)
        assertTrue(GameMenu.of(asking).any { it.text == UiCopy.RESIGN_CONFIRM && it.entry == GameMenuEntry.RESIGN })
        val over = GameState(GameData(), GameRecord(Game.of() + Resignation(Side.WHITE), Side.WHITE, level = 3))
        assertEquals(listOf(GameMenuEntry.FLIP, GameMenuEntry.MOVES, GameMenuEntry.NEW_GAME), GameMenu.of(over).mapNotNull { it.entry })
        assertTrue(GameMenu.of(GameState()).isEmpty(), "no Game, no Menu")
    }

    @Test
    fun `at a Result the computer's Move made, Takeback is the Menu's first row and the action row reads Takeback, Next (X1)`() {
        val level3 = GameFlow.start(GameState(), GameChoices(level = 3, side = SideChoice.WHITE), 1L, "2026.10.03")
        var mated = level3
        for ((user, computer) in listOf("f2f3" to "e7e5", "g2g4" to "d8h4")) {
            mated = GameFlow.play(mated, mated.record!!.game.position.moveFromUci(user)!!)
            mated = GameFlow.computerMoved(mated, GameFlow.computerReply(mated, null)!!, computer, 0)
        }
        assertTrue(mated.record!!.game.isOver)
        assertEquals(
            listOf(GameMenuEntry.TAKEBACK, GameMenuEntry.FLIP, GameMenuEntry.MOVES, GameMenuEntry.NEW_GAME),
            GameMenu.of(mated).mapNotNull { it.entry },
        )
        assertEquals(listOf(GameButton.TAKEBACK, GameButton.NEXT), GameStrip.of(mated, null).buttons)
        assertTrue(GameStrip.of(mated, null).menu)
        assertEquals(listOf(GameButton.LATEST), GameStrip.of(mated, 0).buttons, "Review keeps Latest alone (R4.16)")
        assertFalse(GameStrip.of(mated, 0).menu, "no Menu, so no Takeback, in Review (N21)")
    }

    @Test
    fun `a Correspondence Game's Menu holds its actions, Moves and Rename, and no place (N5)`() {
        val yours = scenes.yourMove()
        val menu = FriendMenu.of(yours, FriendState(games = listOf(yours), cancelServed = true), confirming = null, now = scenes.now)
        assertEquals(listOf(FriendMenuEntry.CANCEL_GAME, FriendMenuEntry.RESIGN, FriendMenuEntry.MOVES, FriendMenuEntry.RENAME), menu.mapNotNull { it.entry })
        assertEquals(UiCopy.OFFER_DRAW_AFTER_MOVE, menu.first().text, "no draw offer before the user's Move (W2)")
        noPlaces(menu.map { it.text })

        val theirs = scenes.theirMove()
        assertEquals(
            listOf(FriendMenuEntry.OFFER_DRAW, FriendMenuEntry.RESIGN, FriendMenuEntry.MOVES, FriendMenuEntry.RENAME),
            FriendMenu.of(theirs, FriendState(games = listOf(theirs)), null, now = scenes.now).mapNotNull { it.entry },
        )
        val chosen = FriendState(games = listOf(yours), chosen = mapOf(yours.gameId to yours.log!!.game.position.moveFromUci("e2e4")!!))
        assertEquals(FriendMenuEntry.SEND_AND_OFFER_DRAW, FriendMenu.of(yours, chosen, null, now = scenes.now).first().entry)
        assertEquals(UiCopy.RESIGN_CONFIRM, FriendMenu.of(yours, FriendState(games = listOf(yours)), FriendConfirm.RESIGN, now = scenes.now).first { it.entry == FriendMenuEntry.RESIGN }.text)

        // N17: over the Game's board, Pieces last and set apart.
        val withPieces = FriendMenu.of(yours, FriendState(games = listOf(yours), cancelServed = true), null, PieceSet.ROUNDED, now = scenes.now)
        assertEquals(menu, withPieces.dropLast(1))
        piecesLast(withPieces, FriendMenuEntry.PIECES, PieceSet.ROUNDED)
        for (reason in HaltReason.entries) {
            val stopped = scenes.stopped(reason)
            piecesLast(FriendMenu.of(stopped, FriendState(games = listOf(stopped)), null, PieceSet.GEOMETRIC, now = scenes.now), FriendMenuEntry.PIECES, PieceSet.GEOMETRIC)
        }
        val over = scenes.over()
        val forgetting = FriendMenu.of(over, FriendState(games = listOf(over)), FriendConfirm.HIDE, PieceSet.GEOMETRIC, now = scenes.now)
        assertEquals(UiCopy.HIDE_CONFIRM, forgetting[forgetting.lastIndex - 2].text, "Hide game stays the last action, above its note and Pieces")
    }

    @Test
    fun `a stopped Game's Menu opens with why and when it is removed, and offers Remove game (W13, PV101)`() {
        val lines = mapOf(
            HaltReason.OUT_OF_SYNC to "This game stopped: the two phones disagree.",
            HaltReason.GONE to "ChessFax stopped keeping this game: it went 30 days without a move.",
            HaltReason.SEAT_LOST to "This phone lost its seat in this game. It can't be played here again.",
            HaltReason.CANCELLED to UiCopy.GAME_CANCELLED_ROW,
        )
        assertEquals(HaltReason.entries - HaltReason.NEEDS_UPDATE, lines.keys.toList())
        for ((reason, line) in lines) {
            val stopped = scenes.stopped(reason, ago = 17 * 3_600_000L)
            val menu = FriendMenu.of(stopped, FriendState(games = listOf(stopped)), null, now = scenes.now)
            assertEquals(MenuItem<FriendMenuEntry>(line, lighten = true), menu[0], "$reason: the halt line first")
            assertEquals(MenuItem<FriendMenuEntry>("Removed in 31h.", lighten = true), menu[1], "$reason: then when it is removed")
            assertEquals(listOf(FriendMenuEntry.MOVES, FriendMenuEntry.RENAME, FriendMenuEntry.REMOVE), menu.mapNotNull { it.entry }, "$reason")
            assertEquals(UiCopy.REMOVE_GAME, menu.single { it.entry == FriendMenuEntry.REMOVE }.text)
            noPlaces(menu.map { it.text })
            val removing = FriendMenu.of(stopped, FriendState(games = listOf(stopped)), FriendConfirm.REMOVE, now = scenes.now)
            assertEquals(listOf(UiCopy.REMOVE_CONFIRM, "Removes it from Chess now."), removing.takeLast(2).map { it.text }, "$reason")
            assertTrue(removing.last().lighten)
        }
        val over = scenes.over()
        assertEquals(listOf(FriendMenuEntry.MOVES, FriendMenuEntry.RENAME, FriendMenuEntry.HIDE), FriendMenu.of(over, FriendState(games = listOf(over)), null, now = scenes.now).mapNotNull { it.entry })
        val forgetting = FriendMenu.of(over, FriendState(games = listOf(over)), FriendConfirm.HIDE, now = scenes.now)
        assertEquals(UiCopy.HIDE_CONFIRM, forgetting[forgetting.lastIndex - 1].text)
    }

    @Test
    fun `a Game stopped as Update Chess has no countdown, no Remove game and no Hide game, since an update brings it back (PV96, PV101)`() {
        for (game in listOf(scenes.stopped(HaltReason.NEEDS_UPDATE), scenes.over().copy(halt = Halt(HaltReason.NEEDS_UPDATE)))) {
            val menu = FriendMenu.of(game, FriendState(games = listOf(game)), null, PieceSet.GEOMETRIC, now = scenes.now)
            assertEquals(UiCopy.UPDATE_CHESS_ROW, menu.first().text, "the halt line first")
            assertTrue(menu.none { it.text.startsWith("Removed in") }, "${game.stage}: no countdown")
            assertTrue(menu.none { it.entry == FriendMenuEntry.HIDE || it.entry == FriendMenuEntry.REMOVE }, "${game.stage}")
        }
    }

    @Test
    fun `a finished Game the Relay deleted keeps Hide game and History, with no countdown (PV96 over PV101)`() {
        val over = scenes.over()
        val gone = over.copy(halt = Halt(HaltReason.GONE, stoppedAt = scenes.now - 47 * 3_600_000L))
        val menu = FriendMenu.of(gone, FriendState(games = listOf(gone)), null, now = scenes.now)
        assertEquals(listOf(FriendMenuEntry.MOVES, FriendMenuEntry.RENAME, FriendMenuEntry.HIDE), menu.mapNotNull { it.entry })
        assertTrue(menu.none { it.text.startsWith("Removed in") })
        assertNull(gone.leavesAt, "never removed by itself")
    }

    @Test
    fun `the countdown is Time Left's units (PV101, owner's copy)`() {
        val h = 3_600_000L
        for (ms in listOf(48 * h, 47 * h + 31 * 60_000L, 31 * h, 3 * h, 59 * 60_000L, 1L)) {
            assertEquals("Removed in ${UiCopy.timeLeft(ms)}.", UiCopy.removedIn(ms))
        }
        assertEquals("Removed in 31h.", UiCopy.removedIn(31 * h))
        assertEquals("Removed in 2d.", UiCopy.removedIn(48 * h), "Time Left counts days from 48 h")
        assertEquals("Removed in 47h.", UiCopy.removedIn(47 * h))
        assertEquals("Removed in 59m.", UiCopy.removedIn(59 * 60_000L))
    }

    @Test
    fun `Hide game says what it does before the second tap does it (PV96)`() {
        val over = scenes.over()
        assertTrue(FriendMenu.of(over, FriendState(games = listOf(over)), null, now = scenes.now).none { it.text == UiCopy.HIDE_GAME_NOTE })
        val hiding = FriendMenu.of(over, FriendState(games = listOf(over)), FriendConfirm.HIDE, now = scenes.now)
        assertEquals("Takes it off Play online. History keeps it.", hiding.last().text)
        assertTrue(hiding.last().lighten)
        assertEquals(null, hiding.last().entry)
    }

    @Test
    fun `a Correspondence Game's Menu draws its notes lightened and its tappable rows white, whatever stopped it`() {
        val games = HaltReason.entries.map(scenes::stopped) + listOf(scenes.over(), scenes.yourMove(), scenes.theirMove())
        for (game in games) {
            val menu = FriendMenu.of(game, FriendState(games = listOf(game)), null, PieceSet.GEOMETRIC, codes, now = scenes.now)
            for (item in menu) assertEquals(item.entry == null, item.lighten, "\"${item.text}\" (${game.halt?.reason ?: game.stage})")
        }
    }

    @Test
    fun `Cancel game shows before Resign while the log holds no Move, asks for a second tap, and goes with the first Move (PV81)`() {
        val yours = scenes.yourMove()
        val state = FriendState(games = listOf(yours), cancelServed = true)
        val menu = FriendMenu.of(yours, state, null, now = scenes.now)
        val cancel = menu.indexOfFirst { it.entry == FriendMenuEntry.CANCEL_GAME }
        assertEquals(UiCopy.CANCEL_GAME, menu[cancel].text)
        assertEquals(FriendMenuEntry.RESIGN, menu[cancel + 1].entry)
        assertEquals(UiCopy.CANCEL_GAME_CONFIRM, FriendMenu.of(yours, state, FriendConfirm.CANCEL_GAME, now = scenes.now)[cancel].text)
        assertEquals(UiCopy.CANCEL_GAME, FriendMenu.of(yours, state, FriendConfirm.RESIGN, now = scenes.now)[cancel].text)
        val past = checkNotNull(yours.deadline)
        assertTrue(FriendMenu.of(yours, state, null, now = past).none { it.entry == FriendMenuEntry.CANCEL_GAME }, "not once the Deadline shown has passed")
        assertTrue(FriendMenu.of(yours, state.copy(sending = setOf(yours.gameId)), null, now = scenes.now).none { it.entry == FriendMenuEntry.CANCEL_GAME })
        for (game in listOf(scenes.theirMove(), scenes.notSent(), scenes.over(), scenes.yourMove().copy(cancelling = true))) {
            val rows = FriendMenu.of(game, FriendState(games = listOf(game), cancelServed = true), null, now = scenes.now)
            assertTrue(rows.none { it.entry == FriendMenuEntry.CANCEL_GAME || it.text.startsWith("You can cancel") }, "$game")
        }
        val waiting = scenes.yourMove().copy(cancelling = true)
        assertEquals(listOf(FriendMenuEntry.MOVES, FriendMenuEntry.RENAME), FriendMenu.of(waiting, FriendState(games = listOf(waiting), cancelServed = true), null, now = scenes.now).mapNotNull { it.entry }, "no Resign or offer while the cancel waits to send")
        val v1 = scenes.started(createsOn = Major.V1).let { it.a.game(it.id) }
        assertTrue(FriendMenu.of(v1, FriendState(games = listOf(v1), cancelServed = true), null, now = scenes.now).none { it.entry == FriendMenuEntry.CANCEL_GAME }, "a v1 Game has no cancel")
    }

    @Test
    fun `a cancel waiting to send shows Saved on the board and in the list, as a waiting Move does (PV81, PV41)`() {
        val move = scenes.notSent()
        for (cancel in listOf(scenes.yourMove().copy(cancelling = true), scenes.theirMove().copy(cancelling = true))) {
            for (reach in Reach.entries) {
                assertEquals(FriendStrip.of(move, scenes.now, reach = reach).status, FriendStrip.of(cancel, scenes.now, reach = reach).status, "$reach")
                val row = FriendRows.of(listOf(cancel), emptyList(), scenes.now, reach).single()
                val moveRow = FriendRows.of(listOf(move), emptyList(), scenes.now, reach).single()
                assertEquals(moveRow.text.substringAfter(" · "), row.text.substringAfter(" · "), "$reach")
                assertTrue(UiCopy.saved(reach) in row.text, row.text)
            }
        }
    }

    @Test
    fun `Cancel game shows only while the Relay's health says 3_5 or later (PV81)`() {
        val yours = scenes.yourMove()
        fun shown(served: Boolean) = FriendMenu.of(yours, FriendState(games = listOf(yours), cancelServed = served), null, now = scenes.now).any { it.entry == FriendMenuEntry.CANCEL_GAME }
        assertTrue(shown(true))
        assertFalse(shown(false), "unknown, older, or rolled back")
        val black = scenes.started(daysPerMove = 1).let { it.b.game(it.id).copy(rated = true) }
        val waiting = FriendMenu.of(black, FriendState(games = listOf(black)), null, now = checkNotNull(black.startedAt))
        assertTrue(waiting.none { it.text.startsWith("You can cancel") }, "no promise of a cancel the Relay can't make")
    }

    @Test
    fun `in a rated Game White's Menu has no cancel, and Black's says when it opens, then offers it (PV81)`() {
        val pair = scenes.started(daysPerMove = 1)
        val white = pair.a.game(pair.id).copy(rated = true)
        val black = pair.b.game(pair.id).copy(rated = true)
        val start = checkNotNull(black.startedAt)
        for (now in listOf(start, start + Protocol.DAY_MS / 2)) {
            assertTrue(FriendMenu.of(white, FriendState(games = listOf(white), cancelServed = true), null, now = now).none { it.entry == FriendMenuEntry.CANCEL_GAME || it.text.startsWith("You can cancel") })
        }
        val before = FriendMenu.of(black, FriendState(games = listOf(black), cancelServed = true), null, now = start + 3 * 3_600_000L)
        assertEquals(MenuItem<FriendMenuEntry>(UiCopy.cancelOpensIn(9 * 3_600_000L), lighten = true), before.first { it.text.startsWith("You can cancel") })
        assertEquals("You can cancel in 9h", UiCopy.cancelOpensIn(9 * 3_600_000L))
        assertTrue(before.none { it.entry == FriendMenuEntry.CANCEL_GAME })
        val open = FriendMenu.of(black, FriendState(games = listOf(black), cancelServed = true), null, now = start + Protocol.DAY_MS / 2)
        assertTrue(open.any { it.entry == FriendMenuEntry.CANCEL_GAME } && open.none { it.text.startsWith("You can cancel") })
    }

    @Test
    fun `a Game the Opponent cancelled says so first, never deleted, and says when the user's first Move was dropped (PV81)`() {
        val cancelled = scenes.stopped(HaltReason.CANCELLED)
        val menu = FriendMenu.of(cancelled, FriendState(games = listOf(cancelled)), null, now = scenes.now)
        assertEquals(MenuItem<FriendMenuEntry>(UiCopy.GAME_CANCELLED_ROW, lighten = true), menu.first(), "a note, lightened: only tappable rows are white")
        assertEquals(listOf(FriendMenuEntry.MOVES, FriendMenuEntry.RENAME, FriendMenuEntry.REMOVE), menu.mapNotNull { it.entry })
        assertTrue(menu.none { "deleted" in it.text })
        val dropped = cancelled.copy(halt = Halt(HaltReason.CANCELLED, pendingDropped = true))
        assertEquals(MenuItem<FriendMenuEntry>(UiCopy.GAME_CANCELLED_MOVE_DROPPED_ROW, lighten = true), FriendMenu.of(dropped, FriendState(games = listOf(dropped)), null, now = scenes.now).first())
        assertEquals(UiCopy.GAME_CANCELLED, FriendStrip.of(cancelled, scenes.now).status)
        val row = FriendRows.of(listOf(cancelled), emptyList(), scenes.now).single()
        assertTrue(UiCopy.GAME_CANCELLED in row.text && "deleted" !in row.text, row.text)
        assertTrue(row.menu, "the row opens its Menu, as a deleted Game's does")
    }

    @Test
    fun `an invite's Menu has Rename and nothing that is a place, and no Pieces, the invite draws no board (N5, N17)`() {
        val invite = scenes.waiting()
        val menu = FriendMenu.of(invite, FriendState(games = listOf(invite)), null, now = scenes.now)
        assertEquals(listOf(FriendMenuEntry.RENAME), menu.mapNotNull { it.entry })
        noPlaces(menu.map { it.text })
        assertTrue(menu.none { it.pieces != null || it.text.startsWith(UiCopy.PIECES) })
    }

    @Test
    fun `the Puzzle board's Menu, Difficulty, Pieces, then the id and address of the Puzzle on screen, in grey (N17, N18, PD2)`() {
        val flow = PuzzleFlow(TestPacks.of("A", listOf(TestPacks.line("r1500", 1500), TestPacks.line("m1500", 1500))), Random(3))
        val rated = flow.open(PuzzleData(seeded = true, packSha256 = "A", finished = listOf("m1500"), missed = listOf(MissedEntry("m1500", 1500))))
        assertEquals("r1500", rated.attempt!!.puzzle.id)
        val menu = PuzzleMenu.of(rated.attempt, PieceSet.GEOMETRIC, rated.data.difficulty)
        assertEquals(
            listOf(
                MenuItem("Difficulty · Easier", PuzzleMenuEntry.DIFFICULTY),
                MenuItem(UiCopy.piecesRow(PieceSet.GEOMETRIC), PuzzleMenuEntry.PIECES, pieces = PieceSet.GEOMETRIC),
                MenuItem<PuzzleMenuEntry>("Puzzle r1500", lighten = true),
                MenuItem<PuzzleMenuEntry>("lichess.org/training/r1500", lighten = true),
            ),
            menu,
        )
        // Each tap on Difficulty names the next value in place, Hardest wrapping to Easiest.
        val names = generateSequence(rated) { flow.nextDifficulty(it) }.take(6)
            .map { PuzzleMenu.of(it.attempt, PieceSet.GEOMETRIC, it.data.difficulty).first().text }.toList()
        assertEquals(
            listOf("Easier", "Normal", "Harder", "Hardest", "Easiest", "Easier").map { "Difficulty · $it" },
            names,
        )
        // A Missed replay's Menu names the replay's Puzzle, not the rated one under it.
        val replay = flow.replayMissed(rated, "m1500")
        assertEquals(listOf("Pieces · Rounded", "Puzzle m1500", "lichess.org/training/m1500"), PuzzleMenu.of(replay.attempt, PieceSet.ROUNDED, null).map { it.text })
        // Difficulty waits for the save file, Pieces for the Piece Set (M4); the lines wait for a Puzzle.
        assertEquals(listOf("Puzzle r1500", "lichess.org/training/r1500"), PuzzleMenu.of(rated.attempt, null, null).map { it.text })
        assertEquals(1, PuzzleMenu.of(null, PieceSet.GEOMETRIC, null).size)
        noPlaces(menu.filter { it.entry != null }.map { it.text })
    }

    private val codes = checkNotNull(LogCodes.parse(File("src/main/assets/${LogCodes.ASSET}").readBytes()))

    /**
     * PV39: a finished v2 Game with a Move shows its Log code as the Menu's last line, grey and text
     * only, after Pieces as the Puzzle board's id lines are (N18). A v1 Game (PV5), one with no Move
     * (PV6) and one still being played have none.
     */
    @Test
    fun `a finished v2 Game's Menu ends with its Log code, a grey line that does nothing (PV39)`() {
        val finished = scenes.finished()
        val line = MenuItem<FriendMenuEntry>(UiCopy.logCode(codes.of(finished.gameId)), lighten = true)
        assertTrue(Regex("""Log code: [a-z-]+\u00A0[a-z-]+\u00A0[a-z-]+""").matches(line.text), line.text)
        val state = FriendState(games = listOf(finished))
        val overBoard = FriendMenu.of(finished, state, null, PieceSet.GEOMETRIC, codes, now = scenes.now)
        assertEquals(line, overBoard.last())
        piecesLast(overBoard.dropLast(1), FriendMenuEntry.PIECES, PieceSet.GEOMETRIC)
        assertEquals(line, FriendMenu.of(finished, state, null, null, codes, now = scenes.now).last(), "without the board too")
        assertEquals(FriendMenu.of(finished, state, null, PieceSet.GEOMETRIC, now = scenes.now), overBoard.dropLast(1), "no word list, no line")

        for (game in listOf(scenes.finished(Major.V1), scenes.over(), scenes.yourMove(), scenes.theirMove(), scenes.waiting())) {
            val menu = FriendMenu.of(game, FriendState(games = listOf(game)), null, PieceSet.GEOMETRIC, codes, now = scenes.now)
            assertTrue(menu.none { it.text.startsWith("Log code") }, "$game")
        }
    }

    @Test
    fun `Games Review's Menu ends with a finished v2 Game's Log code (PV39)`() {
        val finished = scenes.finished()
        fun rowCode(game: com.yarosz.chess.correspondence.CorrespondenceGame) =
            FinishedGames.merge(emptyList(), listOf(game), java.time.ZoneOffset.UTC, codes).single().logCode
        assertEquals(codes.of(finished.gameId), rowCode(finished))
        assertEquals(null, rowCode(scenes.finished(Major.V1)), "v1 (PV5)")
        assertEquals(null, rowCode(scenes.over()), "no Move (PV6)")
        assertEquals(null, FinishedGames.merge(emptyList(), listOf(finished), java.time.ZoneOffset.UTC).single().logCode, "no word list")
        val code = codes.of(finished.gameId)
        assertEquals(
            listOf(MenuItem(UiCopy.piecesRow(PieceSet.ROUNDED), PiecesMenuEntry.PIECES, pieces = PieceSet.ROUNDED), MenuItem(UiCopy.logCode(code), lighten = true)),
            GameReviewMenu.of(PieceSet.ROUNDED, code),
        )
        assertEquals(listOf(MenuItem<PiecesMenuEntry>(UiCopy.logCode(code), lighten = true)), GameReviewMenu.of(null, code))
    }

    @Test
    fun `Games Review's Menu is Pieces alone (N17)`() {
        assertEquals(listOf(MenuItem(UiCopy.piecesRow(PieceSet.ROUNDED), PiecesMenuEntry.PIECES, pieces = PieceSet.ROUNDED)), GameReviewMenu.of(PieceSet.ROUNDED))
        assertTrue(GameReviewMenu.of(null).isEmpty(), "it waits for the Piece Set (M4)")
    }

    /**
     * N19: the Pieces row's text and its three drawn pieces fit one Menu line at the LP3's 360 dp, in
     * every set, so the preview never pushes the label onto a second line.
     */
    @Test
    fun `the Pieces row with its preview fits one Menu line (N19)`() {
        val room = 360f - 2 * 24f
        assertEquals(3, Rows.PREVIEW.size)
        assertTrue(Rows.PREVIEW.all { it.side == Side.WHITE })
        for (set in PieceSet.entries) {
            val text = UiCopy.piecesRow(set)
            val width = AkkuratProxy.width(text) + 12f + Rows.PREVIEW.size * Rows.PIECE.value
            assertTrue(width <= room, "\"$text\" and its pieces take $width dp of $room")
        }
        // The drawn pieces are no taller than the row's text line, so the row keeps its height.
        assertTrue(Rows.PIECE.value <= 29f)
    }

    @Test
    fun `while a wrong Move stands the strip reads Try again with Hint and Solution, as after it is taken back (PD1)`() {
        val flow = PuzzleFlow(TestPacks.of("A", listOf(TestPacks.line("r1500", 1500))), Random(1))
        val ready = flow.advance(flow.advance(flow.open(PuzzleData(seeded = true, packSha256 = "A"))))
        val a = ready.attempt!!
        val wrong = flow.play(ready, a.position.legalMoves.first { it != a.puzzle.solution[0] && !a.position.play(it).isCheckmate })
        assertEquals(Stage.WRONG, wrong.attempt!!.stage)
        val standing = PuzzleStrip.of(wrong, wrong.attempt!!, null)
        assertEquals(PuzzleStrip(UiCopy.TRY_AGAIN, listOf(PuzzleButton.HINT, PuzzleButton.SOLUTION)), standing)
        val back = flow.advance(wrong)
        assertEquals(Stage.PLAY, back.attempt!!.stage)
        assertEquals(standing, PuzzleStrip.of(back, back.attempt!!, null), "no change when it is taken back")
    }

    /** PD2: the Difficulty row holds one Menu line at the LP3's 360 dp, in every value. */
    @Test
    fun `the Difficulty row fits one Menu line (PD2)`() {
        val room = 360f - 2 * 24f
        for (difficulty in PuzzleDifficulty.entries) {
            val text = UiCopy.difficultyRow(difficulty)
            val width = AkkuratProxy.width(text)
            assertTrue(width <= room, "\"$text\" takes $width dp of $room")
        }
    }

    @Test
    fun `the Puzzle board has the Menu mark in every state, beside its own buttons (N17)`() {
        // The mark is not a text button, by label or by the label a script taps ("Open the Menu").
        for (button in PuzzleButton.entries) {
            assertFalse(button.label == UiCopy.MENU_TITLE || button.description == UiCopy.MENU_DESCRIPTION, "$button is a Menu")
        }
        val own = setOf(PuzzleButton.HINT, PuzzleButton.SOLUTION, PuzzleButton.NEXT, PuzzleButton.LATEST)
        for (stage in Stage.entries) for (review in listOf(null, UiCopy.review(3, 5))) for (first in listOf(false, true)) {
            for (wrong in listOf(false, true)) for (side in Side.entries) {
                val strip = PuzzleStrip.of(stage, review, "Solved +12", justWrong = wrong, first = first, solver = side)
                assertTrue(strip.buttons.size <= 3)
                assertTrue(strip.menu, "the mark in $stage, Review ${review != null}")
                assertTrue(own.containsAll(strip.buttons), "${strip.buttons} in $stage")
                assertTrue(strip.buttons.none { it.label in places || it.description == UiCopy.MENU_DESCRIPTION }, "${strip.buttons} in $stage")
            }
        }
        assertTrue(PuzzleStrip.FINISHED.buttons.isEmpty(), "the end of the Pack: the arrow and the status only")
        assertFalse(PuzzleStrip.FINISHED.menu, "and no board, so no Menu")
        assertEquals(listOf(PuzzleButton.HINT, PuzzleButton.SOLUTION), PuzzleStrip.of(Stage.PLAY, null, "", false, false, Side.WHITE).buttons)
        assertEquals(listOf(PuzzleButton.NEXT), PuzzleStrip.of(Stage.DONE, null, "Solved +12", false, false, Side.WHITE).buttons)
        assertEquals(listOf(PuzzleButton.LATEST, PuzzleButton.NEXT), PuzzleStrip.of(Stage.DONE, "Review · 3 of 5", "", false, false, Side.WHITE).buttons)
        assertEquals(UiCopy.FIRST_PUZZLE, PuzzleStrip.of(Stage.PLAY, null, "", false, true, Side.WHITE).status)
        assertTrue(PuzzleStrip.of(Stage.PLAY, null, "", false, true, Side.WHITE).buttons.isEmpty())
    }

    @Test
    fun `the computer's strip has the Menu mark but in Review, and a replay's has it in Review too (N4, N21)`() {
        assertTrue(GameStrip.of(level8, null).menu)
        assertEquals(listOf(GameButton.HINT), GameStrip.of(level8, null).buttons)
        val thinking = GameFlow.play(level8, level8.record!!.game.position.moveFromUci("e2e4")!!)
        assertTrue(GameStrip.of(thinking, null).menu)
        assertEquals(listOf(GameButton.MOVE_NOW), GameStrip.of(thinking, null).buttons)
        assertFalse(GameStrip.of(thinking, 0).menu, "Review hides the Menu, whose actions act on the live Game (N21)")
        val over = GameRecord(Game.of() + Resignation(Side.WHITE), Side.WHITE, level = 3)
        assertEquals(listOf(GameButton.NEXT), GameStrip.of(GameState(GameData(), over), null).buttons)
        assertTrue(GameStrip.of(GameState(GameData(), over), null).menu)
        val review = GameStrip.gamesReview(over, null)
        assertTrue(review.buttons.isEmpty() && review.menu, "Games Review's strip is the arrow, the Result and the mark (N3, N17)")
        val reviewing = GameStrip.gamesReview(over, 0)
        assertTrue(reviewing.menu, "Games Review's Menu is Pieces alone, which acts on no Game: the mark stays in Review (N21)")
        assertEquals(listOf(GameButton.LATEST), reviewing.buttons)
    }

    @Test
    fun `a Correspondence Game's strip has the Menu mark in every state but Review, the offers included (N9)`() {
        val now = scenes.now
        val offered = FriendStrip.of(scenes.drawOffered(), now)
        assertEquals(UiCopy.DRAW_QUESTION, offered.status)
        assertEquals("Draw?", offered.status)
        assertEquals(listOf(FriendButton.ACCEPT_DRAW, FriendButton.DECLINE_DRAW), offered.buttons)
        assertTrue(offered.menu)
        val (_, rematch) = scenes.rematch()
        val theirs = FriendStrip.of(rematch, now)
        assertEquals("Rematch?", theirs.status)
        assertEquals(listOf(FriendButton.ACCEPT_REMATCH, FriendButton.DECLINE_REMATCH), theirs.buttons)
        assertTrue(theirs.menu)
        val yours = scenes.yourMove()
        assertTrue(FriendStrip.of(yours, now).menu)
        assertTrue(FriendStrip.of(yours, now, chosen = yours.log!!.game.position.moveFromUci("e2e4")).let { it.menu && it.buttons == listOf(FriendButton.SEND, FriendButton.UNDO) })
        for (reason in HaltReason.entries) assertTrue(FriendStrip.of(scenes.stopped(reason), now).menu)
        assertFalse(FriendStrip.of(scenes.theirMove(), now, reviewPly = 0).menu, "Review hides the Menu, whose actions act on the live Game (N21)")
        // The Play a friend list's row keeps "Draw offered" (N9).
        val drawRow = FriendRows.of(listOf(scenes.drawOffered()), emptyList(), now).single().text
        assertTrue(drawRow.endsWith(UiCopy.DRAW_OFFERED), drawRow)
    }

    @Test
    fun `the invite's strip has the Menu mark, and Cancel alone while it asks again`() {
        val invite = scenes.waiting()
        val strip = FriendStrip.invite(invite, scenes.now)
        assertEquals(listOf(FriendButton.CANCEL), strip.buttons)
        assertTrue(strip.menu)
        assertFalse(FriendStrip.invite(invite, scenes.now, confirming = true).menu)
    }
}
