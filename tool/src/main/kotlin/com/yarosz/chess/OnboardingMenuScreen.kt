package com.yarosz.chess

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter

/**
 * How to play's Menu (PV94): a picture of a Game's Menu, its rows as [GameMenu] gives them for a Game
 * on the player's Move, each one inert. It reads no owner, so nothing it shows or does can reach a
 * saved Game; only How to play opens it (`OnboardingMenuTest`). Its back arrow, and system back,
 * return to the board.
 */
object OnboardingMenu {
    val ROWS: List<String> = listOf(UiCopy.OFFER_DRAW, UiCopy.RESIGN, UiCopy.TAKEBACK, UiCopy.FLIP_BOARD, UiCopy.MOVES, UiCopy.NEW_GAME)
}

/** How to play's Menu leaves the wheel with LightOS, as every page does (PV80). */
class OnboardingMenuViewModel : LightViewModel<Unit>() {
    /** A row tapped: it does nothing. How to play's Menu shows a Game's Menu; it never acts (PV94). */
    fun tap(row: String) {}
}

class OnboardingMenuScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, OnboardingMenuViewModel>(sealedActivity) {

    override val viewModelClass: Class<OnboardingMenuViewModel>
        get() = OnboardingMenuViewModel::class.java

    override fun createViewModel() = OnboardingMenuViewModel()

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack() }, contentDescription = UiCopy.BACK_DESCRIPTION),
                    center = LightTopBarCenter.Text(UiCopy.MENU_TITLE),
                )
                LightScrollView(Modifier.weight(1f).fillMaxWidth(), scrollState = rememberScrollState()) {
                    for (row in OnboardingMenu.ROWS) MenuRow(row) { viewModel.tap(row) }
                }
            }
        }
    }
}
