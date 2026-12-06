package com.yarosz.chess

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.rememberPermissionRequestLauncher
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

/** The permission Chess asks LightOS for before posting its notification (PV52). */
const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

/**
 * Asks LightOS for POST_NOTIFICATIONS each time [center] says to ([NotificationCenter.asking]): Continue
 * on the one-time Notifications page with a group on, and "Allow notifications". LightOS shows its own
 * question over Chess.
 */
@Composable
fun AskForNotifications(center: NotificationCenter?) {
    if (center == null) return
    val launcher = rememberPermissionRequestLauncher(POST_NOTIFICATIONS) ?: return
    LaunchedEffect(center, launcher) { center.asking.collect { launcher.launch() } }
}

/** The Notifications page's view model: whether LightOS lets Chess post, read each time it shows. */
class NotificationsViewModel(private val center: NotificationCenter) : WheelViewModel<Unit>() {
    var granted by mutableStateOf(center.granted())
        private set

    override fun onWheel(key: Wheel): Boolean = false

    /** Back from LightOS's question: what it answered shows. */
    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        granted = center.granted()
    }
}

/**
 * The Notifications page (PV52), the last row of Play online: one switch per [NotificationGroup], each
 * with what it covers, and "Allow notifications" while LightOS doesn't let Chess post. LightOS has no
 * per-Tool notification settings, so these are Chess's own.
 */
class NotificationsScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, NotificationsViewModel>(sealedActivity) {

    override val viewModelClass: Class<NotificationsViewModel>
        get() = NotificationsViewModel::class.java

    private val friends: FriendOwner by lazy { checkNotNull(FriendOwner.of(lightContext)) { "Play online is off" } }

    private val center: NotificationCenter by lazy { checkNotNull(friends.notifications) { "no notifications" } }

    override fun createViewModel() = NotificationsViewModel(center)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val data by center.data.collectAsState()
        AskForNotifications(center)
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack() }, contentDescription = UiCopy.BACK_DESCRIPTION),
                    center = LightTopBarCenter.Text(UiCopy.NOTIFICATIONS),
                )
                LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
                    NotificationSwitches(data, granted = viewModel.granted, onSwitch = friends::setNotifications, onAllow = center::askAgain)
                }
            }
        }
    }
}

/** The page's rows: "Allow notifications" first while not granted, then each group's switch and what it covers. */
@Composable
fun NotificationSwitches(data: NotificationData, granted: Boolean, onSwitch: (NotificationGroup, Boolean) -> Unit, onAllow: () -> Unit) {
    if (!granted) MenuRow(UiCopy.ALLOW_NOTIFICATIONS, onClick = onAllow)
    for (group in NotificationGroup.entries) {
        val on = data.isOn(group)
        MenuRow(UiCopy.switchRow(group, on)) { onSwitch(group, !on) }
        MenuLine(UiCopy.groupNote(group), lighten = true)
    }
}

/**
 * The one-time Notifications page, after Play online's notice (PV52, owner 2026-12-06): what Chess
 * will notify about, the four switches from [data] (their defaults the first time), and Continue alone
 * in the bar. The switches change only here until Continue, which saves them ([onContinue]) and asks
 * LightOS when one is on. Back leaves them unsaved, and the page shows again next time.
 */
@Composable
fun NotificationSetup(data: NotificationData, onBack: () -> Unit, onContinue: (Map<NotificationGroup, Boolean>) -> Unit) {
    var switches by remember { mutableStateOf(NotificationGroup.entries.associateWith(data::isOn)) }
    Column(Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = onBack, contentDescription = UiCopy.BACK_DESCRIPTION),
            center = LightTopBarCenter.Text(UiCopy.NOTIFICATIONS),
        )
        LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
            NoticeLine(UiCopy.NOTIFICATIONS_SETUP)
            for (group in NotificationGroup.entries) {
                val on = switches.getValue(group)
                MenuRow(UiCopy.switchRow(group, on)) { switches = switches + (group to !on) }
            }
        }
        ActionBar(listOf(StripButton(UiCopy.CONTINUE, UiCopy.CONTINUE, onClick = { onContinue(switches) })))
    }
}
