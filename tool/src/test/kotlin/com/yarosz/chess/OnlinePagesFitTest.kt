package com.yarosz.chess

import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightGrid
import com.yarosz.chess.board.BarLayout
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.correspondence.OpenTicket
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Play online's one-time pages fit the LP3 without scrolling (owner, 2026-12-06, PV52): the notice
 * (PV1, PV49) above its OK, and the Notifications page's line and four switches above Continue. So
 * does Find an opponent's question (PV61), at every pair of speeds.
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

    private fun wrap(text: String, designPx: Float = NoticeLayout.DESIGN_PX): List<String> = AkkuratProxy.wrap(text, room, designPx)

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

    /**
     * A release's What's new lines as the Chess emulator draws them, where the proxy's greedy wrap counts
     * more than fit. 0.8.0's three lines take 8 lines on screen (4, 1, 3; screenshot, 2026-12-25), and 11
     * in the proxy. Each count holds only for the lines it was measured with: change the words and the
     * test asks for a new measurement.
     */
    private val measuredWhatsNew = mapOf(
        "0.8.0" to (
            8 to listOf(
                "\"Play in person\" lets two people play on one phone. Pass the phone each turn, or slide it across and the screen rotates.",
                "History keeps every finished game.",
                "Chess tells you when a rematch is declined. A stopped online game shows when it will be removed.",
            )
        ),
    )

    /**
     * What's new (PV63) has the top bar and no bottom bar. Several releases may scroll (PV69), but one
     * release, its "Chess X.Y.Z" label (a one-line [MenuLine] at Copy's 1.5) and its lines, fits above
     * the screen's edge.
     */
    @Test
    fun `each release on What's new fits one screen`() {
        val page = appHeight - BarLayout.topBarHeight(width.dp).value
        for (release in UiCopy.WHATS_NEW) {
            val label = AkkuratProxy.size(NoticeLayout.DESIGN_PX * 1.5f) + 2 * NoticeLayout.PADDING_V.value
            val padding = release.lines.size * 2 * NoticeLayout.PADDING_V.value
            val proxyLines = release.lines.sumOf { wrap(it).size }
            val measured = measuredWhatsNew[release.version]
            val lines = if (measured == null) proxyLines else {
                val (count, words) = measured
                assertEquals(words, release.lines, "${release.version}'s lines changed since they were measured: measure them again")
                assertTrue(proxyLines >= count, "the proxy never counts fewer lines than the emulator draws (${release.version})")
                count
            }
            val h = label + lines * lineHeight + padding
            assertTrue(h <= page, "${release.version}'s What's new is $h dp, in $page dp")
        }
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

    /**
     * Find an opponent's question (owner, 2026-12-08): LightOS `Heading` with its 1.35 line height,
     * then the lightened note in `Copy`, at [QUESTION_GAP], in the body above YES and NO,
     * for every (own, other) pair of 1, 3 and 7 days. The longest, at 7 days, takes two lines. The
     * waiting page's row that asks it again holds one `Copy` line.
     */
    @Test
    fun `Find an opponent's question and its note fit the page at every pair of speeds`() {
        val days = listOf(1, 3, 7)
        for (own in days) for (other in days - own) {
            val ticket = OpenTicket("s", own, 9, waitingDays = listOf(other))
            val row = assertIs<WaitingPage.Waiting>(WaitingPage.of(ticket, 0)).lines.filterIsInstance<FindRow>().single { it.days == other }
            assertEquals(1, wrap(row.text).size, row.text)
            val question = assertIs<WaitingPage.Question>(WaitingPage.of(ticket, 0, asking = true))
            val lines = wrap(question.text, HEADING_PX)
            assertTrue(lines.size <= 2, lines.joinToString("\n"))
            assertEquals(1, wrap(question.note).size, question.note)
            val h = lines.size * AkkuratProxy.size(HEADING_PX * 1.35f) + QUESTION_GAP.value + AkkuratProxy.size(NoticeLayout.DESIGN_PX * 1.5f)
            assertTrue(h <= body, "\"${question.text}\" and its note take $h dp, in $body dp")
        }
    }

    /**
     * "Exchange fax numbers?" on both phones, and the invite received (PV70; owner, 2026-12-08): the heading
     * in at most two `Heading` lines, then the notes in [NoticeLayout]'s lines, above YES and NO, for a default four-character
     * Opponent Label and a name as long as a player can type.
     */
    @Test
    fun `the fax numbers questions fit the page above YES and NO`() {
        val names = listOf("6RSV", "Alexandra Petrov")
        assertEquals(com.yarosz.chess.correspondence.Correspondence.MAX_LABEL, names.last().length)
        for (name in names) {
            // A refused YES says why in the privacy line's place: each refusal an offer can come to.
            val refusals = listOf(Refusal.OFFER_NOT_SENT, Refusal.NOT_ALLOWED, Refusal.NO_SUCH_GAME).map { UiCopy.refusal(it) }
            val pages = ExchangeQuestion.entries.map { Exchange.page(name, it) } +
                ExchangeQuestion.entries.flatMap { q -> refusals.map { r -> Exchange.page(name, q, refused = r) } } +
                ExchangePage(UiCopy.playAt(name, 7), listOf(UiCopy.youPlay(com.yarosz.chess.rules.Side.WHITE, 47 * 3_600_000L)))
            for (page in pages) {
                val heading = wrap(page.heading, HEADING_PX)
                assertTrue(heading.size <= 2, heading.joinToString("\n"))
                val notes = page.notes.sumOf { wrap(it).size } * lineHeight
                val h = heading.size * AkkuratProxy.size(HEADING_PX * 1.35f) + QUESTION_GAP.value + notes + NOTE_GAP.value * (page.notes.size - 1)
                assertTrue(h <= body, "\"${page.heading}\" and its notes take $h dp, in $body dp")
            }
        }
    }

    /** The fax numbers rows and lines hold one `Copy` line with a default four-character Opponent Label (PV70). */
    @Test
    fun `the fax numbers rows hold one line`() {
        val rows = listOf(
            UiCopy.EXCHANGE_FAX_NUMBERS, UiCopy.waitingToSayYes("6RSV"), UiCopy.FAX_NUMBERS,
            UiCopy.friendRow("6RSV", UiCopy.invitesYou(47 * 3_600_000L), unseen = true),
            UiCopy.friendRow(UiCopy.INVITE_SENT, UiCopy.expiresIn(47 * 3_600_000L)),
            UiCopy.friendRow("6RSV", UiCopy.expiresIn(47 * 3_600_000L), unseen = true),
            UiCopy.INVITE_TO_GAME, UiCopy.forgetContact("6RSV"), UiCopy.firstPlayed("2026.12.08"),
            UiCopy.waitingFor("6RSV"), UiCopy.didntAnswer("6RSV"), UiCopy.inviteEnds("6RSV", 47 * 3_600_000L),
            UiCopy.ADD_SOMEONE, UiCopy.GIVE_CODE, UiCopy.ENTER_THEIR_CODE,
        )
        for (row in rows) assertEquals(1, wrap(row).size, row)
    }

    private companion object {
        const val HEADING_PX = 38f
    }
}
