package com.yarosz.chess.review

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.ui.LightColors
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** How long a finger rests, without moving past touch slop, before a memo starts. Chess has no long-press of its own. */
const val HOLD_MS = 1000L

private const val RECORD_AUDIO = "android.permission.RECORD_AUDIO"

private val LocalInFrame = staticCompositionLocalOf { false }

/**
 * Chess preview's stand-in for light-sdk's `LightTheme`: `scripts/preview-build.sh --review` points every
 * `import com.thelightphone.sdk.ui.LightTheme` in its throwaway copy here, so each screen draws inside [ReviewFrame]
 * without a line of Chess changing.
 */
@Composable
fun LightTheme(colors: LightColors, content: @Composable () -> Unit) {
    com.thelightphone.sdk.ui.LightTheme(colors = colors) { ReviewFrame(content) }
}

/**
 * Hold anywhere for [HOLD_MS] to record a memo; release to stop. Watches every touch on the way down
 * ([PointerEventPass.Initial]) without taking it, so Chess sees taps as before; once a hold starts, the rest of that
 * touch is consumed, so the button under it doesn't fire. Records the trail (touches, keys, screens) and about one
 * frame a second.
 */
@Composable
private fun ReviewFrame(content: @Composable () -> Unit) {
    if (LocalInFrame.current) return content()
    val screen = LocalViewModelStoreOwner.current as? SimpleLightScreen<*>
    val name = screen?.let { it::class.simpleName } ?: "Unknown"
    val layer = rememberGraphicsLayer()
    val haptics = LocalHapticFeedback.current
    val ask = rememberPermissionRequestLauncher(RECORD_AUDIO)
    val askNow by rememberUpdatedState(ask)
    val notice by Kit.notice.collectAsState()
    val list by Kit.list.collectAsState()
    val done by Kit.done.collectAsState()
    val focus = remember { FocusRequester() }

    LaunchedEffect(name) {
        Kit.log("screen", name)
        Kit.reload()
        runCatching { focus.requestFocus() }
    }
    LaunchedEffect(layer) {
        var tick = 0
        while (true) {
            delay(1000)
            if (++tick % 5 == 0) Kit.reload()
            if (layer.size != IntSize.Zero) {
                runCatching {
                    val full = layer.toImageBitmap().asAndroidBitmap()
                    val small = withContext(Dispatchers.Default) {
                        val soft = full.copy(Bitmap.Config.ARGB_8888, false)
                        full.recycle()
                        Bitmap.createScaledBitmap(soft, soft.width / 3, soft.height / 3, true).also { soft.recycle() }
                    }
                    Kit.frame(small)
                }
            }
        }
    }

    Box(
        Modifier.fillMaxSize()
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent {
                val key = when (val code = it.key.nativeKeyCode) {
                    317 -> "wheel back"
                    318 -> "wheel forward"
                    319 -> "wheel click"
                    else -> "key $code"
                }
                Kit.log(if (it.type == KeyEventType.KeyDown) "down" else "up", key)
                false
            }
            .pointerInput(name) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val start = down.position
                    var moved = false
                    var last = start
                    val lifted = withTimeoutOrNull(HOLD_MS) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                            last = change.position
                            if (!change.pressed) return@withTimeoutOrNull true
                            if ((change.position - start).getDistance() > viewConfiguration.touchSlop) moved = true
                            if (moved || event.changes.size > 1) return@withTimeoutOrNull false
                        }
                        @Suppress("UNREACHABLE_CODE") true
                    }
                    if (lifted == true) {
                        Kit.log("tap", "%.0f,%.0f".format(start.x, start.y))
                        return@awaitEachGesture
                    }
                    if (lifted == false) {
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                            last = change.position
                            if (!change.pressed) break
                        }
                        Kit.log("drag", "%.0f,%.0f to %.0f,%.0f".format(start.x, start.y, last.x, last.y))
                        return@awaitEachGesture
                    }
                    val spot = Spot(start.x, start.y, start.x / size.width, start.y / size.height, size.width, size.height)
                    val started = Kit.main.launch {
                        val shot = runCatching { layer.toImageBitmap().asAndroidBitmap() }.getOrNull()
                        if (Kit.start(name, spot, shot)) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else {
                            Kit.say("Allow the microphone, then hold again")
                            askNow?.launch()
                        }
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                        }
                    } finally {
                        // In Kit's scope, so the memo ends even when this screen leaves mid-hold.
                        Kit.main.launch {
                            started.join()
                            Kit.stop()
                        }
                    }
                }
            }
    ) {
        Box(Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }) {
            CompositionLocalProvider(LocalInFrame provides true) { content() }
        }
        val open = list.items.count { it.id !in done }
        if (screen != null && name == "HomeScreen" && list.items.isNotEmpty() && notice == null) {
            LightText(
                text = if (open > 0) "Review · $open" else "Review",
                variant = LightTextVariant.Copy,
                lighten = open == 0,
                modifier = Modifier.align(Alignment.TopEnd)
                    .clickable { screen.navigateTo({ ReviewListScreen(it) }) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
        notice?.let { Marker(it, Modifier.align(Alignment.TopCenter)) }
    }
}

@Composable
private fun Marker(text: String, modifier: Modifier) {
    val colors = LightThemeTokens.colors
    val inverse = LightColors(background = colors.content, content = colors.background, contentSecondary = colors.background)
    Box(modifier.padding(top = 8.dp).background(inverse.background, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 6.dp)) {
        com.thelightphone.sdk.ui.LightTheme(colors = inverse) {
            LightText(text = if (text == Kit.LISTENING) "● $text" else text, variant = LightTextVariant.Copy)
        }
    }
}
