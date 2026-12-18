package com.yarosz.chess

import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightGrid
import com.yarosz.chess.board.BarLayout
import com.yarosz.chess.games.Facing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The three Facings, each a [FacingChoices] block, fit the LP3 without scrolling (owner, 2026-12-17,
 * PV99): on the In-person new-game page above Start game, and on the Facing page the Menu's Board row
 * opens. Measured with [AkkuratProxy] as `OnlinePagesFitTest` measures: a line count here is at least
 * the phone's.
 */
class FacingPagesFitTest {

    private val width = 360f
    private val appHeight = AkkuratProxy.LP3_APP_HEIGHT_PX / 3f
    private val underTopBar = appHeight - BarLayout.topBarHeight(width.dp).value
    private val aboveActionBar = underTopBar - ActionBarLayout.HEIGHT_UNITS * width / LightGrid.WIDTH
    private val room = width - 2 * NoticeLayout.PADDING_H.value

    /** A `Copy` line at LightOS's 1.5 line height: the Facing's name. */
    private val copyLine = AkkuratProxy.size(NoticeLayout.DESIGN_PX * COPY_LINE_HEIGHT)
    private val noteLine = AkkuratProxy.size(NoticeLayout.DESIGN_PX * NoticeLayout.LINE_HEIGHT)

    private fun noteLines(facing: Facing) = AkkuratProxy.wrap(UiCopy.facingNote(facing), room, NoticeLayout.DESIGN_PX).size

    /** One Facing's block: its name, its note, and [FacingChoicesLayout.PADDING_V] above and below. */
    private fun block(facing: Facing): Float = copyLine + noteLines(facing) * noteLine + 2 * FacingChoicesLayout.PADDING_V.value

    private val facings: Float get() = Facing.entries.sumOf { block(it).toDouble() }.toFloat()

    @Test
    fun `each Facing's name holds one line`() {
        for (facing in Facing.entries) assertEquals(1, AkkuratProxy.wrap(UiCopy.facingName(facing), room, NoticeLayout.DESIGN_PX).size, "$facing")
    }

    @Test
    fun `the new-game page's three Facings fit above Start game`() {
        assertTrue(facings <= aboveActionBar, "the Facings take $facings dp, in $aboveActionBar dp")
    }

    /** Over a Game in play, the page also says the Game will be saved as unfinished (LD4), a lightened [NoticeLine] spaced as the notes. */
    @Test
    fun `the new-game page's three Facings and the replace note fit above Start game`() {
        val note = AkkuratProxy.wrap(UiCopy.REPLACE_NOTE, room, NoticeLayout.DESIGN_PX).size * noteLine + 2 * NoticeLayout.PADDING_V.value
        assertTrue(facings + note <= aboveActionBar, "the Facings and the note take ${facings + note} dp, in $aboveActionBar dp")
    }

    @Test
    fun `the Facing page's three Facings fit under the top bar`() {
        assertTrue(facings <= underTopBar, "the Facings take $facings dp, in $underTopBar dp")
    }

    private companion object {
        const val COPY_LINE_HEIGHT = 1.5f
    }
}
