package com.yarosz.chess

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.correspondence.Stage
import kotlinx.coroutines.delay

/** The Play a friend list's view model: it syncs when it shows (W7) and leaves the wheel with LightOS. */
class FriendListViewModel(private val friends: FriendOwner) : LightViewModel<Unit>() {

    /** On screen, the notification goes (PV52); each row keeps its asterisk until its board shows (PV62). */
    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        friends.attend(this, true)
        friends.sync()
    }

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) = friends.attend(this, false)

    /** A board just left keeps its socket 10 s (U1); a pause here closes it now. */
    override fun onAppPause() = friends.pause()
}

/**
 * The Play a friend list (W6, N7): a place one step from Home, with LightOS's top bar (the back arrow
 * to Home and the title) and no Menu. A row opens its Game's board or invite, or for a Game the Relay
 * deleted its Menu (W13); the bottom bar's corners open the ways to start a Game (PV77).
 */
class FriendListScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, FriendListViewModel>(sealedActivity) {

    override val viewModelClass: Class<FriendListViewModel>
        get() = FriendListViewModel::class.java

    private val friends: FriendOwner by lazy { checkNotNull(FriendOwner.of(lightContext)) { "Play a friend is off" } }

    override fun createViewModel() = FriendListViewModel(friends)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val state by friends.state.collectAsState()
        val now by produceState(friends.serverNow()) {
            while (true) {
                delay(30_000L)
                value = friends.serverNow()
            }
        }
        val center = friends.notifications
        val notificationData = center?.data?.collectAsState()?.value
        // Outside the pages below: Continue's question must outlive the page that asked it (PV52).
        AskForNotifications(center)
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                when (OnlinePage.of(state.noticeShown, notificationData)) {
                    OnlinePage.NOTICE -> OnlineNotice(onBack = { goBack() }, onOk = friends::noticeSeen)
                    OnlinePage.NOTIFICATIONS -> NotificationSetup(
                        data = notificationData ?: NotificationData(),
                        onBack = { goBack() },
                        onContinue = friends::finishNotificationSetup,
                    )
                    OnlinePage.LIST -> FriendList(
                        state = state,
                        now = now,
                        unseen = notificationData?.unseenGames.orEmpty(),
                        onBack = { goBack() },
                        onRow = { row -> open(row, state) },
                        onCorner = { corner ->
                            when (corner) {
                                OnlineCorner.FIND_GAME -> navigateTo({ FriendScreen(it, FriendPage.FIND) }, ::openNext)
                                OnlineCorner.CODE -> navigateTo({ FriendScreen(it, FriendPage.CODE) }, ::openNext)
                                OnlineCorner.FAX -> navigateTo({ FaxScreen(it, FaxPage.LIST) }, ::openNext)
                            }
                        },
                        onFax = { row ->
                            val page = if (row.tap == FaxTap.SENT) FaxPage.SENT else FaxPage.INCOMING
                            navigateTo({ FaxScreen(it, page, contactId = row.contactId) }, ::openNext)
                        },
                    )
                }
            }
        }
    }

    private fun open(row: FriendRow, state: FriendState) {
        val seat = row.seat
        val gameId = row.gameId
        when {
            seat != null -> {
                // A Seat the Relay hasn't confirmed: a tap sends it again (W9).
                val code = seat.code
                if (code != null) friends.redeem(code) {} else seat.rematchOf?.let { friends.acceptRematch(it) }
            }
            gameId == null -> {}
            // A Game the Relay deleted (W13), or a lost invite to a Contact: nothing more can happen to it, so its Menu, with Remove game (PV101).
            row.menu -> navigateTo({ FriendScreen(it, FriendPage.MENU, gameId) }, ::openNext)
            row.sentTo != null -> openSent(row.sentTo)
            state.game(gameId)?.stage == Stage.WAITING -> navigateTo({ FriendScreen(it, FriendPage.INVITE, gameId) }, ::openNext)
            else -> openGame(gameId)
        }
    }

    /** This phone's invite to a Contact: its Sent page, with CANCEL (PV79). */
    private fun openSent(contactId: String) = navigateTo({ FaxScreen(it, FaxPage.SENT, contactId = contactId) }, ::openNext)

    private fun openGame(gameId: String) = navigateTo({ FriendGameScreen(it, gameId) }, ::openNext)

    /** A Play a friend screen closed, maybe into a Game's board (a code just joined, a rematch accepted). */
    private fun openNext(exit: FriendExit?) {
        exit?.open?.let(::openGame)
    }
}

/**
 * Play online's ways to start a Game, one per bottom-bar corner from left to right, with the line the
 * empty page gives each and its spoken label (PV77). With fax numbers on (PV79) [FAX] takes [CODE]'s
 * corner and opens Fax numbers, where codes live as Add someone; at five it stays alone.
 */
enum class OnlineCorner(val label: String, val help: String, val description: String = label) {
    FIND_GAME(UiCopy.FIND_GAME, UiCopy.FIND_GAME_HELP),
    CODE(UiCopy.CODE, UiCopy.CODE_HELP),
    FAX(UiCopy.FAX_CORNER, UiCopy.FAX_CORNER_HELP, UiCopy.FAX_NUMBERS),
    ;

    companion object {
        fun of(faxNumbers: Boolean, full: Boolean): List<OnlineCorner> = when {
            faxNumbers && full -> listOf(FAX)
            full -> emptyList()
            faxNumbers -> listOf(FIND_GAME, FAX)
            else -> listOf(FIND_GAME, CODE)
        }
    }
}

/**
 * What Play online's list shows (PV77), top to bottom: [notes], Find an opponent's row while it has a
 * Ticket, the Contacts' invites to this phone and this phone's invites still being sent (PV79), then
 * the Games in E7's order, an invite to a Contact among the waiting ones ("Invite to Ben · Expires in
 * 47h"), so each slot the title counts is a row. Rows that take no slot come on top of it: a
 * Contact's invite to this phone (the yes takes one), a Stopped Game and a finished one. With nothing on the page, [notes] say what
 * each corner does; at the cap of five the bar keeps only FAX # or empties, and the owner's one
 * lightened line says why ([lightNotes]). An invite this phone said yes to shows once, as its Seat
 * being taken. [faxUnseen] puts the asterisk on FAX # for a new Contact or an invite of this phone's
 * that lapsed unseen; an invite to this phone carries its own asterisk on its row.
 */
data class OnlineList(
    val title: String,
    val ticket: FriendRow?,
    val invites: List<FaxRow>,
    val rows: List<FriendRow>,
    val notes: List<String>,
    val lightNotes: Boolean,
    val corners: List<OnlineCorner>,
    val faxUnseen: Boolean = false,
) {
    companion object {
        fun of(state: FriendState, now: Long, unseen: Set<String> = emptySet()): OnlineList {
            val full = state.full
            val fax = state.faxNumbers
            val ticket = findRow(state.ticket, state.reach, unseen)
            val accepting = state.seats.mapNotNull { it.contactId }.toSet()
            val invites = if (fax) FaxNumbers.incomingRows(state.contacts, now).filter { it.contactId !in accepting } + FaxNumbers.openingRows(state.contacts, state.reach) else emptyList()
            val rows = FriendRows.of(state.games, state.seats, now, state.reach, unseen)
            val corners = OnlineCorner.of(fax, full)
            val notes = when {
                full -> listOf(UiCopy.AT_FIVE)
                ticket == null && invites.isEmpty() && rows.isEmpty() -> listOf(UiCopy.NO_ONLINE_GAMES) + corners.map { it.help }
                else -> emptyList()
            }
            return OnlineList(
                title = UiCopy.playOnlineTitle(state.slotsUsed),
                ticket = ticket,
                invites = invites,
                rows = rows,
                notes = notes,
                lightNotes = full,
                corners = corners,
                faxUnseen = fax && FaxNumbers.listUnseen(state.contacts),
            )
        }
    }
}

/**
 * Play online (owner, 2026-12-04, one path; PV77): [OnlineList] under the top bar, and its corners in
 * LightOS's bottom bar. The Notifications page is under Settings (PV72). A Game in [unseen] has an
 * asterisk after its code (PV62), and Find an opponent after its name (PV61).
 */
@Composable
fun FriendList(
    state: FriendState,
    now: Long,
    unseen: Set<String> = emptySet(),
    onBack: () -> Unit,
    onRow: (FriendRow) -> Unit,
    onCorner: (OnlineCorner) -> Unit,
    onFax: (FaxRow) -> Unit = {},
) {
    val list = OnlineList.of(state, now, unseen)
    Column(Modifier.fillMaxSize()) {
        OnlineTopBar(onBack, list.title)
        LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
            for (note in list.notes) MenuLine(note, lighten = list.lightNotes, vertical = Rows.ROW_PADDING)
            list.ticket?.let { MenuRow(it.text, description = it.description) { onCorner(OnlineCorner.FIND_GAME) } }
            for (row in list.invites) MenuRow(row.text, description = row.description) { onFax(row) }
            for (row in list.rows) MenuRow(row.text, description = row.description) { onRow(row) }
        }
        if (list.corners.isNotEmpty()) {
            ActionBar(
                list.corners.map { corner ->
                    val fresh = corner == OnlineCorner.FAX && list.faxUnseen
                    StripButton(UiCopy.corner(corner.label, fresh), UiCopy.cornerDescription(corner.description, fresh)) { onCorner(corner) }
                },
            )
        }
    }
}

/** Play online's top bar: LightOS's back arrow and the title. */
@Composable
private fun OnlineTopBar(onBack: () -> Unit, title: String = UiCopy.PLAY_ONLINE) {
    LightTopBar(
        leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = onBack, contentDescription = UiCopy.BACK_DESCRIPTION),
        center = LightTopBarCenter.Text(title),
    )
}

/**
 * What Play online shows when it opens: the one-time notice until OK (PV1), then once the one-time
 * Notifications page until Continue (PV52, owner 2026-12-06), then the list. [notifications] is null
 * without notifications (no [Notifier]): no Notifications page. A 0.7.0 user who accepted the notice
 * has no `notifications.json`, so sees the page once.
 */
enum class OnlinePage {
    NOTICE,
    NOTIFICATIONS,
    LIST;

    companion object {
        fun of(noticeShown: Boolean, notifications: NotificationData?): OnlinePage = when {
            !noticeShown -> NOTICE
            notifications != null && !notifications.setupShown -> NOTIFICATIONS
            else -> LIST
        }
    }
}

/**
 * The one-time notice when Play online first opens (PV1's About line, PV49), with OK alone in the bar.
 * It fits the LP3 without scrolling ([NoticeLayout], owner 2026-12-06); the scroll view stays for a
 * larger font scale.
 */
@Composable
fun OnlineNotice(onBack: () -> Unit, onOk: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        OnlineTopBar(onBack)
        LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
            NoticeLine(UiCopy.PRIVACY_FRIENDS)
        }
        ActionBar(listOf(StripButton(UiCopy.OK, UiCopy.OK, onClick = onOk)))
    }
}
