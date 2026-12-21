package com.yarosz.chess.games

import com.yarosz.chess.FinishedGames
import com.yarosz.chess.rules.DrawReason
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.WinReason
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** In-person Games (PV98-PV100): the turn flow for both Sides, Takeback, Agree to a draw, Resign, Facing, the save file and History. */
class InPersonFlowTest {

    private fun started(facing: Facing = Facing.PASS, from: InPersonState = InPersonFlow.open(null)): InPersonState =
        InPersonFlow.start(from, facing, "2026.12.12")

    private fun InPersonState.move(vararg ucis: String): InPersonState = ucis.fold(this) { state, uci ->
        val move = checkNotNull(state.game!!.game.position.moveFromUci(uci)) { uci }
        InPersonFlow.play(state, move).also { assertTrue(it !== state, "$uci was refused") }
    }

    /** Fool's mate: Black mates on its second Move. */
    private fun mated(): InPersonState = started().move("f2f3", "e7e5", "g2g4", "d8h4")

    @Test
    fun `both Sides move on one phone, White first`() {
        val state = started().move("e2e4", "e7e5")
        assertEquals(2, state.game!!.game.ply)
        assertEquals(Side.WHITE, state.game!!.game.position.sideToMove)
        assertNotNull(state.data.current)
        assertTrue(state.data.finished.isEmpty())
    }

    @Test
    fun `an illegal Move and a Move after the Result are refused`() {
        val state = started()
        val blacksReply = checkNotNull(Game.of().plus(Position.START.moveFromUci("e2e4")!!).position.moveFromUci("e7e5"))
        assertSame(state, InPersonFlow.play(state, blacksReply))
        val over = mated()
        val any = over.game!!.game.positions[0].legalMoves.first()
        assertSame(over, InPersonFlow.play(over, any))
    }

    @Test
    fun `Takeback takes back the last Move, whichever Side played it, and counts it`() {
        val state = started().move("e2e4", "e7e5")
        val back = InPersonFlow.takeback(state)
        assertEquals(1, back.game!!.game.ply)
        assertEquals(Side.BLACK, back.game!!.game.position.sideToMove)
        assertEquals(1, back.game!!.takebacks)
        val again = InPersonFlow.takeback(back)
        assertEquals(0, again.game!!.game.ply)
        assertFalse(again.canTakeBack)
        assertSame(again, InPersonFlow.takeback(again))
    }

    @Test
    fun `Takeback at a checkmate reopens the Game and takes it off History`() {
        val over = mated()
        assertEquals(Result.Win(Side.BLACK, WinReason.CHECKMATE), over.game!!.game.result)
        assertEquals(1, over.data.history().size)
        assertTrue(over.canTakeBack)
        val back = InPersonFlow.takeback(over)
        assertFalse(back.over)
        assertEquals(3, back.game!!.game.ply)
        assertTrue(back.data.finished.isEmpty())
        assertNotNull(back.data.current)
    }

    @Test
    fun `no Takeback after a resignation or an agreed draw`() {
        val resigned = InPersonFlow.resign(InPersonFlow.resign(started().move("e2e4")))
        assertTrue(resigned.over)
        assertFalse(resigned.canTakeBack)
        val agreed = InPersonFlow.agreeDraw(started().move("e2e4"))
        assertFalse(agreed.canTakeBack)
    }

    @Test
    fun `Agree to a draw ends the Game at once, by agreement`() {
        val state = InPersonFlow.agreeDraw(started().move("e2e4"))
        assertEquals(Result.Draw(DrawReason.AGREEMENT), state.game!!.game.result)
        assertNull(state.data.current)
        assertEquals(1, state.data.history().size)
        assertSame(state, InPersonFlow.agreeDraw(state))
    }

    @Test
    fun `Resign asks for a second tap and resigns the Side to move`() {
        val state = started().move("e2e4")
        val asked = InPersonFlow.resign(state)
        assertEquals(Confirm.RESIGN, asked.confirming)
        assertFalse(asked.over)
        assertNull(InPersonFlow.cancelConfirm(asked).confirming)
        val resigned = InPersonFlow.resign(asked)
        assertEquals(Result.Win(Side.WHITE, WinReason.RESIGNATION), resigned.game!!.game.result)
    }

    @Test
    fun `a new Game files the one in progress as unfinished and remembers the Facing`() {
        val first = started().move("e2e4")
        val second = started(Facing.FIXED, first)
        assertEquals(0, second.game!!.game.ply)
        assertEquals(Facing.FIXED, second.data.facing)
        val filed = second.data.history().single()
        assertNull(filed.game.result)
        assertEquals(1, filed.game.ply)
    }

    @Test
    fun `Pass puts the Side to move at the bottom, pieces upright`() {
        assertEquals(FacingView(Side.WHITE), Facing.PASS.view(Side.WHITE, flipped = false))
        assertEquals(FacingView(Side.BLACK), Facing.PASS.view(Side.BLACK, flipped = false))
    }

    @Test
    fun `Slide it across keeps White at the bottom, the pieces upright for White to move and upside down for Black`() {
        for (flipped in listOf(false, true)) {
            assertEquals(FacingView(Side.WHITE, upsideDown = false), Facing.ACROSS.view(Side.WHITE, flipped), "White to move, flipped $flipped")
            assertEquals(FacingView(Side.WHITE, upsideDown = true), Facing.ACROSS.view(Side.BLACK, flipped), "Black to move, flipped $flipped")
        }
    }

    @Test
    fun `Slide it across turns the pieces with every Move and Takeback`() {
        val e4 = started(Facing.ACROSS).move("e2e4")
        assertEquals(FacingView(Side.WHITE, upsideDown = true), e4.view)
        assertEquals(FacingView(Side.WHITE, upsideDown = false), e4.move("e7e5").view)
        assertEquals(FacingView(Side.WHITE, upsideDown = false), InPersonFlow.takeback(e4).view)
    }

    @Test
    fun `Fixed stays put whoever is to move, and only Flip board turns it`() {
        for (toMove in Side.entries) {
            assertEquals(FacingView(Side.WHITE), Facing.FIXED.view(toMove, flipped = false))
            assertEquals(FacingView(Side.BLACK), Facing.FIXED.view(toMove, flipped = true))
        }
        assertEquals(Side.BLACK, InPersonFlow.flip(started(Facing.FIXED)).view.bottom)
        for (facing in listOf(Facing.PASS, Facing.ACROSS)) {
            val state = started(facing)
            assertSame(state, InPersonFlow.flip(state), "$facing has no Flip board")
        }
    }

    @Test
    fun `Pass is the default, and the board is drawn from the latest Position`() {
        assertEquals(Facing.PASS, InPersonData().facing)
        assertEquals(FacingView(Side.BLACK), started().move("e2e4").view)
    }

    @Test
    fun `switching to Fixed keeps the board where it is drawn, from Pass and from Slide it across`() {
        for ((facing, bottom) in listOf(Facing.PASS to Side.BLACK, Facing.ACROSS to Side.WHITE)) {
            val fixed = InPersonFlow.setFacing(started(facing).move("e2e4"), Facing.FIXED)
            assertEquals(Facing.FIXED, fixed.data.facing)
            assertEquals(FacingView(bottom), fixed.view, "from $facing")
        }
    }

    @Test
    fun `a save file from before Across the table reads, and an unknown Facing reads as Pass`() {
        val old = """{"schemaVersion":1,"current":null,"finished":[],"facing":"FIXED","flipped":true}"""
        assertEquals(InPersonData(facing = Facing.FIXED, flipped = true), InPersonData.decode(old))
        val later = """{"schemaVersion":2,"facing":"SPINNING","flipped":false}"""
        assertEquals(Facing.PASS, assertNotNull(InPersonData.decode(later)).facing)
        assertEquals(Facing.ACROSS, InPersonData.decode(InPersonData(facing = Facing.ACROSS).encode())!!.facing)
    }

    @Test
    fun `the save file round-trips, resumes the Game in progress and reads an unknown field`() {
        val state = started(Facing.FIXED).move("e2e4", "c7c5")
        val decoded = assertNotNull(InPersonData.decode(state.data.encode()))
        assertEquals(state.data, decoded)
        assertEquals(state.game, InPersonFlow.open(decoded).game)
        val newer = state.data.encode().replaceFirst("{", "{\"later\":1,")
        assertEquals(state.game, InPersonFlow.open(InPersonData.decode(newer)).game)
        assertNull(InPersonData.decode("not json"))
    }

    @Test
    fun `a PGN that doesn't read resumes from the FEN checkpoint`() {
        val state = started().move("e2e4")
        val broken = state.data.copy(current = state.data.current!!.copy(pgn = "1. e4 e5 garbage"))
        val resumed = assertNotNull(broken.resume())
        assertEquals(state.game!!.game.position, resumed.game.position)
    }

    @Test
    fun `finished Games are newest first and none is dropped (PV97)`() {
        var state = started()
        repeat(53) { state = InPersonFlow.agreeDraw(started(from = state)) }
        assertEquals(54, state.data.finished.size, "53 draws and the first Game, left Unfinished")
    }

    @Test
    fun `the store writes in-person json and reads it back`() {
        val dir = Files.createTempDirectory("inperson").toFile()
        try {
            val state = started().move("d2d4")
            InPersonStore(dir).save(state.data)
            assertEquals(state.data, InPersonStore(dir).load())
            assertTrue(dir.resolve(InPersonStore.FILE).isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `PGN names White and Black, the Event and the Takebacks, and no Level`() {
        val game = InPersonFlow.takeback(started().move("e2e4", "e7e5")).game!!
        val pgn = Pgn.write(game)
        assertTrue("[Event \"${Pgn.IN_PERSON_EVENT}\"]" in pgn, pgn)
        assertTrue("[White \"White\"]" in pgn && "[Black \"Black\"]" in pgn, pgn)
        assertTrue("[Takebacks \"1\"]" in pgn, pgn)
        assertFalse("Level" in pgn || "Seed" in pgn || "GameHints" in pgn, pgn)
        assertEquals(game, Pgn.readInPerson(pgn))
    }

    @Test
    fun `History lists In-person Games by colour, merged by date, with White at the bottom in Review`() {
        val older = InPersonGame(InPersonFlow.agreeDraw(started().move("e2e4")).game!!.game, date = "2026.12.10")
        val newer = InPersonGame(mated().game!!.game, date = "2026.12.12")
        val computer = checkNotNull(PgnRecord.of(SavedGame(Pgn.write(GameRecord(Game.of(), Side.BLACK, level = 2, date = "2026.12.11")))))
        val rows = FinishedGames.merge(listOf(computer), emptyList(), inPerson = listOf(newer, older).map { checkNotNull(PgnRecord.of(SavedGame(Pgn.write(it)), PgnRecord.IN_PERSON)) })
        assertEquals(
            listOf("2026.12.12 · In person · Black won", "2026.12.11 · Level 2 · Unfinished", "2026.12.10 · In person · Draw"),
            rows.map { it.text },
        )
        assertEquals(Side.WHITE, rows[0].record!!.userSide)
        val sameDay = FinishedGames.merge(listOf(computer), emptyList(), inPerson = listOfNotNull(PgnRecord.of(SavedGame(Pgn.write(newer.copy(date = "2026.12.11"))), PgnRecord.IN_PERSON)))
        assertEquals("2026.12.11 · Level 2 · Unfinished", sameDay.first().text)
    }
}
