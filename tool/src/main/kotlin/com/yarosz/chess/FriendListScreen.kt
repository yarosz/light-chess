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
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.correspondence.Stage
import kotlinx.coroutines.delay

/** The Play a friend list's view model: it syncs when it shows (W7) and leaves the wheel with LightOS. */
class FriendListViewModel(private val friends: FriendOwner) : WheelViewModel<Unit>() {
    override fun onWheel(key: Wheel): Boolean = false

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
 * deleted its Menu (W13); LightOS's bottom bar has New game and Join game, which opens Enter code (LD2).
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
                        onFind = { navigateTo({ FriendScreen(it, FriendPage.FIND) }, ::openNext) },
                        onCode = { navigateTo({ FriendScreen(it, FriendPage.CODE) }, ::openNext) },
                        onNotifications = center?.let { { navigateTo({ NotificationsScreen(it) }) } },
                        onFax = { row ->
                            val page = if (row.tap == FaxTap.INCOMING) FaxPage.INCOMING else FaxPage.LIST
                            navigateTo({ FaxScreen(it, page, contactId = row.contactId.ifEmpty { null }) }, ::openNext)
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
            // A Game the Relay deleted (W13): nothing more can happen to it, so its Menu, with Forget game.
            row.menu -> navigateTo({ FriendScreen(it, FriendPage.MENU, gameId) }, ::openNext)
            state.game(gameId)?.stage == Stage.WAITING -> navigateTo({ FriendScreen(it, FriendPage.INVITE, gameId) }, ::openNext)
            else -> openGame(gameId)
        }
    }

    private fun openGame(gameId: String) = navigateTo({ FriendGameScreen(it, gameId) }, ::openNext)

    /** A Play a friend screen closed, maybe into a Game's board (a code just joined, a rematch accepted). */
    private fun openNext(exit: FriendExit?) {
        exit?.open?.let(::openGame)
    }
}

/**
 * Play online (owner, 2026-12-04, one path): the top bar, Find an opponent (with its Ticket's state)
 * and Share or enter a code, then the Games in E7's order. At the cap of five, Share or enter a code is
 * lightened, and "Finish a game first" follows the Fax numbers rows; Find an opponent stays open while its Ticket waits. The last
 * row opens the Notifications page (PV52), with [onNotifications]. A Game in [unseen] has an
 * asterisk after its code (PV62), and Find an opponent after its name (PV61). Once there is a Contact,
 * "Fax numbers" follows Share or enter a code, then each Contact's invite to this phone (PV70), with [onFax];
 * the cap's line says when this phone's invite to a Contact, listed only there, holds one of the five.
 */
@Composable
fun FriendList(
    state: FriendState,
    now: Long,
    unseen: Set<String> = emptySet(),
    onBack: () -> Unit,
    onRow: (FriendRow) -> Unit,
    onFind: () -> Unit,
    onCode: () -> Unit,
    onNotifications: (() -> Unit)? = null,
    onFax: (FaxRow) -> Unit = {},
) {
    val rows = FriendRows.of(state.games, state.seats, now, state.reach, unseen)
    Column(Modifier.fillMaxSize()) {
        OnlineTopBar(onBack)
        LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
            val find = findRow(state.ticket, state.reach, unseen)
            MenuRow(find.text, lighten = state.full && state.ticket?.open != true, description = find.description, onClick = onFind)
            MenuRow(UiCopy.SHARE_OR_ENTER_CODE, lighten = state.full, onClick = onCode)
            for (row in listOfNotNull(FaxNumbers.listRow(state.contacts)) + FaxNumbers.incomingRows(state.contacts, now)) {
                MenuRow(row.text, description = row.description) { onFax(row) }
            }
            if (state.full) MenuLine(FaxNumbers.capLine(state.contacts, state.games), lighten = true)
            for (row in rows) MenuRow(row.text, description = row.description) { onRow(row) }
            if (onNotifications != null) MenuRow(UiCopy.NOTIFICATIONS, onClick = onNotifications)
        }
    }
}

/** Play online's top bar: LightOS's back arrow and the title. */
@Composable
private fun OnlineTopBar(onBack: () -> Unit) {
    LightTopBar(
        leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = onBack, contentDescription = UiCopy.BACK_DESCRIPTION),
        center = LightTopBarCenter.Text(UiCopy.PLAY_ONLINE),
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
