package com.yarosz.chess.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.yarosz.chess.MenuLine
import com.yarosz.chess.MenuRow
import com.yarosz.chess.NoticeLine

/**
 * For review: what the Mac asked the owner to look at (`review.json`). Tapping an item makes it the one the next
 * memos belong to and goes back, so the owner can walk to it and hold. An item shows done once it has a memo.
 */
class ReviewListScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val list by Kit.list.collectAsState()
        val done by Kit.done.collectAsState()
        LaunchedEffect(Unit) { Kit.reload() }
        com.thelightphone.sdk.ui.LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack() }, contentDescription = "Back"),
                    center = LightTopBarCenter.Text("For review"),
                )
                LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
                    NoticeLine("Choose one, go to it, then hold anywhere and talk.", lighten = true)
                    if (list.items.isEmpty()) MenuLine("Nothing to review", lighten = true)
                    for (item in list.items) {
                        val mark = when {
                            Kit.chosen?.id == item.id -> " · chosen"
                            item.id in done -> " · done"
                            else -> ""
                        }
                        MenuRow(item.title + mark) {
                            Kit.chosen = item
                            Kit.say("Hold anywhere to talk")
                            goBack()
                        }
                        MenuLine(item.ask, lighten = true)
                        if (item.where.isNotEmpty()) MenuLine(item.where, lighten = true)
                    }
                }
            }
        }
    }
}
