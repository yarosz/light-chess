package com.yarosz.chess

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.designVerticalPxToSp
import com.thelightphone.sdk.ui.lightClickable
import com.yarosz.chess.board.BarLayout
import com.yarosz.chess.board.BoardTopBar
import com.yarosz.chess.board.MoveInput
import com.yarosz.chess.board.POSITION_VIEW_SIZE
import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.board.PositionView
import com.yarosz.chess.board.Shades
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.board.Touch
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.rules.Side
import kotlinx.coroutines.delay

/** How to play's board (PV82): a board in view, so it takes the wheel (PV80). */
class OnboardingViewModel : BoardViewModel<Unit>() {
    var onboarding by mutableStateOf(Onboarding())
        private set

    fun touch(touch: Touch) {
        onboarding = onboarding.touch(touch)
    }

    fun introElapsed() {
        onboarding = onboarding.introElapsed()
    }

    fun latest() {
        onboarding = onboarding.latest()
    }

    fun arrow() {
        onboarding = onboarding.arrow()
    }

    override fun onWheel(key: Wheel): Boolean {
        onboarding = onboarding.wheel(key) ?: return false
        return true
    }

    /** System back skips the rest and goes Home, as the arrow does. */
    override fun onBackPressed(): Boolean {
        arrow()
        return true
    }
}

/**
 * How to play (PV82): mate in Morphy's Opera Game, the wheel's Review, Latest and the back arrow, each
 * asked for once. Opened from Settings, it returns Home when done: the screen that opened it pops too.
 */
class OnboardingScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, OnboardingViewModel>(sealedActivity) {

    override val viewModelClass: Class<OnboardingViewModel>
        get() = OnboardingViewModel::class.java

    /** For the Piece Set only: it is kept in `puzzles.json` and every board draws it (P2, M1). */
    private val owner: PuzzleOwner by lazy { PuzzleOwner.of(lightContext.filesDir, lightContext::readAsset) }

    override fun createViewModel() = OnboardingViewModel()

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val pieceSet by owner.pieceSet.collectAsState()
        val vm = viewModel
        val o = vm.onboarding
        LaunchedEffect(o.step) {
            when (o.step) {
                OnboardingStep.INTRO -> {
                    delay(Onboarding.INTRO_MS)
                    vm.introElapsed()
                }
                OnboardingStep.DONE -> goBack(Unit)
                else -> {}
            }
        }
        LightTheme(colors = themeColors) {
            Box(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Top,
                ) {
                    Box {
                        BoardTopBar(o.title, StripButton(UiCopy.BACK_DESCRIPTION) { vm.arrow() })
                        if (o.pulse == OnboardingPulse.ARROW) ArrowHalo()
                    }
                    Box(Modifier.size(POSITION_VIEW_SIZE)) {
                        PositionView(
                            position = o.position,
                            lastMove = OperaGame.game.moves.getOrNull(o.shownPly - 1),
                            input = o.selected?.let { MoveInput(o.position, selected = it) },
                            bottom = Side.WHITE,
                            onTouch = vm::touch,
                            description = UiCopy.BOARD_DESCRIPTION,
                            pieceSet = pieceSet ?: PieceSet.DEFAULT,
                        )
                        BoardPulse(o.pulse)
                    }
                    Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        LightText(UiCopy.ONBOARDING_CAPTION, LightTextVariant.Fine, lighten = true, align = TextAlign.Center, maxLines = 1)
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            val hint = o.hint
                            when {
                                hint != null -> Instruction(hint)
                                o.latestShows -> LatestButton(o.pulse == OnboardingPulse.LATEST) { vm.latest() }
                            }
                        }
                    }
                }
                WheelTab(o.wheelTab, o.shownPly)
            }
        }
    }
}

/** A beat, 0 to 1 and back over [PULSE_MS]. Composed only while something pulses, so a still screen draws no frames. */
@Composable
private fun rememberPulse(): State<Float> =
    rememberInfiniteTransition(label = "pulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(PULSE_MS), RepeatMode.Reverse), label = "beat",
    )

/** An instruction: italic, unlike every title and the caption (PV82). */
@Composable
private fun Instruction(text: String) {
    val base = LightThemeTokens.typography.fine
    Text(
        text = text,
        color = LightThemeTokens.colors.content,
        style = base.copy(
            fontSize = base.fontSize.value.designVerticalPxToSp(),
            lineHeight = base.lineHeight.value.designVerticalPxToSp(),
            fontStyle = FontStyle.Italic,
            textAlign = TextAlign.Center,
        ),
        maxLines = 1,
    )
}

@Composable
private fun LatestButton(pulsing: Boolean, onClick: () -> Unit) {
    val pulse = if (pulsing) rememberPulse() else null
    val color = LightThemeTokens.colors.content
    Box(
        Modifier
            .fillMaxHeight()
            .lightClickable(onClickLabel = UiCopy.LATEST_DESCRIPTION, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = UiCopy.LATEST_DESCRIPTION }
            .drawBehind {
                val beat = pulse?.value ?: return@drawBehind
                val grow = 2.dp.toPx() * beat
                drawRoundRect(
                    color.copy(alpha = 0.4f + 0.6f * beat),
                    topLeft = Offset(-grow, -grow),
                    size = Size(size.width + 2 * grow, size.height + 2 * grow),
                    cornerRadius = CornerRadius(size.height / 2 + grow),
                    style = Stroke(2.dp.toPx()),
                )
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        LightText(ActionBarLayout.label(UiCopy.LATEST), LightTextVariant.Button, maxLines = 1)
    }
}

/** A ring pulsing around the top bar's back arrow, which LightOS's bar draws. */
@Composable
private fun ArrowHalo() {
    val pulse = rememberPulse()
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val unit = BarLayout.unit(screenWidth)
    val color = LightThemeTokens.colors.content
    Canvas(Modifier.width(screenWidth).height(BarLayout.topBarHeight(screenWidth))) {
        val center = Offset((unit * (BarLayout.TOP_BAR_PADDING_UNITS + BarLayout.MARK_TARGET_UNITS / 2)).toPx(), size.height / 2)
        drawCircle(color, radius = (unit * 1.2f).toPx() * (1f + 0.12f * pulse.value), center = center, style = Stroke(2.dp.toPx()))
    }
}

/** The marker bobbing over the rook on d1, or the ring pulsing on d8, drawn over the board. */
@Composable
private fun BoardPulse(pulse: OnboardingPulse?) {
    if (pulse != OnboardingPulse.ROOK && pulse != OnboardingPulse.MATE_SQUARE) return
    val beat = rememberPulse()
    val dark = Color(Shades.argb(Shades.MARKER))
    Canvas(Modifier.size(POSITION_VIEW_SIZE)) {
        val cell = size.width / 8
        val file = OperaGame.ROOK.file
        val x = file * cell + cell / 2
        if (pulse == OnboardingPulse.ROOK) {
            val tip = 7 * cell - cell * 0.05f + cell * 0.12f * beat.value
            val half = cell * 0.2f
            val triangle = Path().apply {
                moveTo(x - half, tip - cell * 0.3f)
                lineTo(x + half, tip - cell * 0.3f)
                lineTo(x, tip)
                close()
            }
            drawPath(triangle, dark, style = Stroke(cell * 0.06f))
            drawPath(triangle, Color.White)
        } else {
            val center = Offset(x, cell / 2)
            val radius = cell * 0.4f * (1f + 0.12f * beat.value)
            drawCircle(dark, radius, center, style = Stroke(cell * 0.12f))
            drawCircle(Color.White, radius, center, style = Stroke(cell * 0.06f))
        }
    }
}

/**
 * The wheel tab (PV82): a small rounded tab at the left edge beside the LP3's wheel, its ridges rolling
 * a notch with each Ply, and an arrow bobbing the way to turn. It slides in while [turn] is set.
 */
@Composable
private fun WheelTab(turn: Wheel?, shownPly: Int) {
    var last by remember { mutableStateOf(Wheel.BACK) }
    if (turn != null) last = turn
    val slide by animateDpAsState(if (turn != null) 0.dp else -TAB_REACH, tween(TAB_SLIDE_MS), label = "tab")
    if (turn == null && slide <= -TAB_REACH) return
    val bob by rememberPulse()
    val color = LightThemeTokens.colors.content
    val background = LightThemeTokens.colors.background
    // The arrow points the way the wheel's rim moves under the thumb for this turn.
    val down = (last == Wheel.BACK) == WHEEL_BACK_TURNS_DOWN
    Canvas(Modifier.offset(x = slide, y = TAB_TOP).width(TAB_REACH).height(TAB_HEIGHT)) {
        val w = TAB_WIDTH.toPx()
        val stroke = 2.dp.toPx()
        drawRoundRect(background, topLeft = Offset(-w, 0f), size = Size(2 * w, size.height), cornerRadius = CornerRadius(w))
        drawRoundRect(color, topLeft = Offset(-w, 0f), size = Size(2 * w, size.height), cornerRadius = CornerRadius(w), style = Stroke(stroke))
        val pitch = 6.dp.toPx()
        val roll = (shownPly % 2) * pitch / 2 * if (WHEEL_BACK_TURNS_DOWN) 1 else -1
        var y = w / 2 + roll
        while (y < size.height - w / 2) {
            drawLine(color, Offset(stroke * 2, y), Offset(w - stroke * 2, y), strokeWidth = stroke)
            y += pitch
        }
        val ax = w + (size.width - w) / 2
        val reach = 4.dp.toPx()
        val ay = size.height / 2 + (if (down) 1 else -1) * reach * bob
        val tip = if (down) reach else -reach
        val path = Path().apply {
            moveTo(ax - reach, ay - tip)
            lineTo(ax, ay + tip)
            lineTo(ax + reach, ay - tip)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/**
 * Which way the LP3's wheel turns to step back, as the thumb sees it: down. Review steps back on
 * KEYCODE_WHEEL_CCW (317); counter-clockwise, seen from the screen, moves the rim of a wheel on the left
 * edge downward. Inferred from the keycode's name, not yet checked by hand on the LP3; flip it here.
 */
private const val WHEEL_BACK_TURNS_DOWN = true

private const val PULSE_MS = 600
private const val TAB_SLIDE_MS = 500
private val TAB_TOP = 60.dp
private val TAB_HEIGHT = 80.dp
private val TAB_WIDTH = 14.dp
private val TAB_REACH = 24.dp
