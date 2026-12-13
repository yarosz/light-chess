package com.yarosz.chess

import androidx.compose.ui.unit.dp
import com.yarosz.chess.board.BarLayout
import com.yarosz.chess.board.PieceSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Settings page (PV72): Home's row, its rows, and that it fits the LP3. */
class SettingsTest {

    private fun texts(pieceSet: PieceSet?, notifications: Boolean) = SettingsMenu.of(pieceSet, notifications).map { it.text }

    @Test
    fun `Settings lists Pieces, Notifications, What's new, How to play and About, for everyone (PV75, PV88)`() {
        assertEquals(listOf("Pieces · Geometric", "Notifications", "What's new", "How to play", "About"), texts(PieceSet.DEFAULT, notifications = true))
        assertEquals(SettingsEntry.entries - SettingsEntry.BETA_FEEDBACK, SettingsMenu.of(PieceSet.DEFAULT, true).map { it.entry })
    }

    @Test
    fun `with beta on and Play online, Beta feedback is Settings' row above About (PV76)`() {
        val items = SettingsMenu.of(PieceSet.DEFAULT, true, betaFeedback = true)
        assertEquals(listOf("Pieces · Geometric", "Notifications", "What's new", "How to play", "Beta feedback", "About"), items.map { it.text })
        assertEquals(SettingsEntry.entries, items.map { it.entry }, "one row per entry, in the enum's order")
    }

    @Test
    fun `What's new has the asterisk while a release is unseen`() {
        assertEquals("What's new*", SettingsMenu.of(PieceSet.DEFAULT, true, whatsNew = true)[2].text)
    }

    @Test
    fun `the Pieces row is the board Menus' row, drawn with its set and with no gap (N17, N19)`() {
        val pieces = SettingsMenu.of(PieceSet.ROUNDED, true).first()
        assertEquals(MenuItem(UiCopy.piecesRow(PieceSet.ROUNDED), SettingsEntry.PIECES, pieces = PieceSet.ROUNDED), pieces)
        assertTrue(SettingsMenu.of(PieceSet.ROUNDED, true).none { it.gap })
    }

    @Test
    fun `without Play online's notifications there is no Notifications row`() {
        assertEquals(listOf("Pieces · Geometric", "What's new", "How to play", "About"), texts(PieceSet.DEFAULT, notifications = false))
    }

    @Test
    fun `before the Piece Set is read there is no Pieces row (M4)`() {
        assertEquals(listOf("Notifications", "What's new", "How to play", "About"), texts(null, notifications = true))
        assertEquals(listOf("What's new", "How to play", "About"), texts(null, notifications = false))
    }

    @Test
    fun `every row can be tapped and none is lightened`() {
        for (item in SettingsMenu.of(PieceSet.DEFAULT, true, whatsNew = true)) {
            assertTrue(item.entry != null && !item.lighten, item.text)
        }
    }

    @Test
    fun `Home's Settings row opens the Settings page, which writes no mode and replaces nothing`() {
        val row = HomeRows.of(unseen = false).single { it.entry == HomeEntry.SETTINGS }
        assertEquals("Settings", row.text)
        assertEquals("Settings", row.description, "TalkBack reads the row's text")
        val place = Navigation.open(HomeEntry.SETTINGS, gameInProgress = false)
        assertEquals(Place.SETTINGS, place)
        val modes = mutableListOf<Mode>()
        val pushed = mutableListOf<Place>()
        HomeNavigator({ modes += it }) { p, onDone ->
            pushed += p
            assertEquals(null, onDone, "back only returns to Home")
        }.open(place)
        assertEquals(listOf(Place.SETTINGS), pushed)
        assertEquals(emptyList(), modes)
    }

    /**
     * The six rows (How to play's, PV82, and Beta feedback's with beta on, PV76) fit under the top bar with no scrolling. A row is `Copy` at its 1.5 line height and 12 dp above and below, at least [Rows.HEIGHT];
     * the Pieces row's drawn set is [Rows.PIECE] tall, 12 dp after the text. Each row holds one line in
     * the page's 24 dp margins, for every Piece Set. Measured with [AkkuratProxy], as `OnlinePagesFitTest`.
     */
    @Test
    fun `Settings' six rows, Beta feedback's included, fit the LP3 without scrolling`() {
        val width = 360f
        val page = AkkuratProxy.LP3_APP_HEIGHT_PX / 3f - BarLayout.topBarHeight(width.dp).value
        val room = width - 2 * 24f
        val row = maxOf(Rows.HEIGHT.value, maxOf(AkkuratProxy.size(COPY_PX * 1.5f), Rows.PIECE.value) + 2 * 12f)
        for (set in PieceSet.entries) {
            val items = SettingsMenu.of(set, notifications = true, whatsNew = true, betaFeedback = true)
            assertEquals(6, items.size)
            assertTrue(items.size * row <= page, "${items.size} rows take ${items.size * row} dp, in $page dp")
            for (item in items) {
                val drawn = if (item.pieces != null) 12f + Rows.PREVIEW.size * Rows.PIECE.value else 0f
                val w = AkkuratProxy.width(item.text, COPY_PX) + drawn
                assertTrue(w <= room, "\"${item.text}\" is $w dp of $room")
            }
        }
    }

    private companion object {
        const val COPY_PX = 30f
    }
}
