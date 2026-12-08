package com.yarosz.chess

import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightGrid
import com.yarosz.chess.board.BarLayout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Play online's one-time pages fit the LP3 without scrolling (owner, 2026-12-06, PV52): the notice
 * (PV1, PV49) above its OK, and the Notifications page's line and four switches above Continue.
 * Measured with [AkkuratProxy] as `StripFitTest` measures the strips: it is never narrower than
 * Akkurat on the LP3, so a line count here is at least the phone's.
 */
class OnlinePagesFitTest {

    /** The LP3's app area: 1080 x 1168 px at 3 px per dp (the status bar is LightOS's). */
    private val width = 360f
    private val appHeight = AkkuratProxy.LP3_APP_HEIGHT_PX / 3f

    /** What a page body has between LightOS's top bar (3 units) and its bottom bar (4 units). */
    private val body: Float = appHeight - BarLayout.topBarHeight(width.dp).value - ActionBarLayout.HEIGHT_UNITS * width / LightGrid.WIDTH

    private val room = width - 2 * NoticeLayout.PADDING_H.value
    private val lineHeight = AkkuratProxy.size(NoticeLayout.DESIGN_PX * NoticeLayout.LINE_HEIGHT)

    /** Greedy word wrap at [NoticeLayout]'s size, as Android breaks a line without hyphens. */
    private fun wrap(text: String): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        for (word in text.split(' ')) {
            val longer = if (line.isEmpty()) word else "$line $word"
            if (line.isEmpty() || AkkuratProxy.width(longer, NoticeLayout.DESIGN_PX) <= room) line = longer else {
                lines += line
                line = word
            }
        }
        return lines + line
    }

    /** A [NoticeLine]'s height in dp. */
    private fun height(text: String): Float = wrap(text).size * lineHeight + 2 * NoticeLayout.PADDING_V.value

    @Test
    fun `the one-time pages use LightOS Copy at its size`() {
        val theme = File("../light-sdk/sdk/ui/src/main/kotlin/com/thelightphone/sdk/ui/LightTheme.kt").readText()
        val copy = Regex("""copy = TextStyle\((.*?)\n    \)""", RegexOption.DOT_MATCHES_ALL).find(theme)!!.groupValues[1]
        assertTrue("fontSize = 30.sp" in copy, copy)
        assertEquals(30f, NoticeLayout.DESIGN_PX)
        assertEquals(24f, NoticeLayout.PADDING_H.value, "a page line's margins")
    }

    /** The owner's wording (PV1, amended by PV49 and for 0.7.1 on 2026-12-07) is not changed to make it fit. */
    @Test
    fun `the notice keeps the owner's words`() {
        assertEquals(
            "Online games go through a server run by Chess's developer, on Cloudflare. " +
                "Like any server, it receives your IP address. Cloudflare keeps a record of addresses for at least a month. " +
                "Chess uses your address only in scrambled form to limit abuse, and can't recover it after a day. " +
                "Finished games are published at chessfax.com without names, with the privacy statement.",
            UiCopy.PRIVACY_FRIENDS,
        )
    }

    /**
     * The proxy's greedy wrap breaks earlier than the LP3 and counts 13 lines for 0.7.1's notice; the
     * Chess emulator draws it in 11 (checked by screenshot, 2026-12-07). So this test uses the measured
     * count, which `the notice keeps the owner's words` ties to the text: change the words and both
     * tests ask for a new measurement. 11 lines at 24.3 dp plus 16 dp of padding: 283 dp of the
     * body's 296. At `Copy`'s own 1.5 line height the same 11 lines take 337 dp and would scroll.
     */
    @Test
    fun `the notice fits above OK without scrolling`() {
        val measuredLines = 11
        val h = measuredLines * lineHeight + 2 * NoticeLayout.PADDING_V.value
        assertTrue(h <= body, "the notice's $measuredLines lines take $h dp, in $body dp")
        assertTrue(wrap(UiCopy.PRIVACY_FRIENDS).size >= measuredLines, "the proxy never counts fewer lines than the LP3 draws")
        val loose = measuredLines * AkkuratProxy.size(NoticeLayout.DESIGN_PX * 1.5f) + 2 * NoticeLayout.PADDING_V.value
        assertTrue(loose > body, "at Copy's 1.5 line height it would fit too ($loose dp): undo the tighter lines")
    }

    /** What's new (PV63) has the top bar and no bottom bar: its lines fit above the screen's edge. */
    @Test
    fun `What's new shows all its lines without scrolling`() {
        val page = appHeight - BarLayout.topBarHeight(width.dp).value
        val h = UiCopy.WHATS_NEW.sumOf { height(it).toDouble() }.toFloat()
        assertTrue(h <= page, "What's new is $h dp, in $page dp")
    }

    @Test
    fun `the Notifications page shows its line and all four switches above Continue`() {
        assertEquals(3, wrap(UiCopy.NOTIFICATIONS_SETUP).size, wrap(UiCopy.NOTIFICATIONS_SETUP).joinToString("\n"))
        val h = height(UiCopy.NOTIFICATIONS_SETUP) + NotificationGroup.entries.size * Rows.HEIGHT.value
        assertTrue(h <= body, "the Notifications page is $h dp, in $body dp")
        for (group in NotificationGroup.entries) {
            for (on in listOf(true, false)) {
                val row = UiCopy.switchRow(group, on)
                assertTrue(AkkuratProxy.width(row) <= room, "\"$row\" takes one line")
            }
        }
    }
}
