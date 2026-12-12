package com.yarosz.chess

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import com.thelightphone.sdk.ui.lightClickable
import com.yarosz.chess.board.StripLayout
import kotlin.math.PI
import kotlin.math.sin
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.designVerticalPxToSp
import com.yarosz.chess.board.BarLayout
import com.yarosz.chess.board.BoardTopBar
import com.yarosz.chess.board.Motion
import com.yarosz.chess.board.MoveInput
import com.yarosz.chess.board.POSITION_VIEW_SIZE
import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.board.PositionView
import com.yarosz.chess.board.Shades
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.board.rememberBeat
import com.yarosz.chess.board.Touch
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.Square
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

    fun reply() {
        onboarding = onboarding.reply()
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
}

/**
 * How to play's row under the board (PV82, PV87): the caption's line, LightOS `Fine` (25 design px at
 * a line height of 1.15, as the top bar's title), then the room Latest's label rides in. Latest
 * ripples (owner): each letter lifts [RIPPLE_LIFT] and settles, [RIPPLE_STAGGER_MS] after the one
 * before, over [RIPPLE_RISE_MS], then all rest for [RIPPLE_REST_MS]. The label's whole travel, its
 * ink at rest plus the lift, is centred in the room, so a lifted letter never reaches the caption
 * and a settled one never the app area's bottom. `StripFitTest` checks both on the LP3.
 */
object OnboardingLayout {
    const val CAPTION_LINE_DESIGN_PX = BarLayout.TITLE_DESIGN_PX * BarLayout.TITLE_LINE_HEIGHT

    /**
     * The owner's mock lifts 14 px at 1080 wide; the LP3's row has 17.4 dp of room under the caption
     * for 13.8 dp of ink, so 3.6 dp (about 11 px) is the most that keeps 0.5 dp clear either side.
     */
    val RIPPLE_LIFT: Dp = 3.6.dp
    const val RIPPLE_STAGGER_MS = 90
    const val RIPPLE_RISE_MS = 450
    const val RIPPLE_REST_MS = 1_000

    /**
     * The wheel tab's ridges, as a fraction of their pitch below the first: they move a third of a pitch
     * per Ply the way the rim moves, down (later in the Game) when a turn back moves it up. A third,
     * not a half: two phases half a pitch apart look the same, whichever way they move.
     */
    fun ridgePhase(shownPly: Int, backTurnsDown: Boolean): Float =
        Math.floorMod(if (backTurnsDown) -shownPly else shownPly, RIDGE_PHASES) / RIDGE_PHASES.toFloat()

    private const val RIDGE_PHASES = 3

    /** One ripple of a [letters]-letter label and its rest. */
    fun ripplePeriodMs(letters: Int): Int = (letters - 1) * RIPPLE_STAGGER_MS + RIPPLE_RISE_MS + RIPPLE_REST_MS

    /** How far letter [index] is lifted at [ms] into the period, 0 to 1: up and back down, as half a sine. */
    fun rippleLift(index: Int, ms: Float): Float {
        val t = (ms - index * RIPPLE_STAGGER_MS) / RIPPLE_RISE_MS
        return if (t <= 0f || t >= 1f) 0f else sin(PI.toFloat() * t)
    }

    /** Latest's baseline from the row's top: the row [rowHeight] tall, the caption's line [captionLine], `Button` [em]. */
    fun latestBaseline(rowHeight: Dp, captionLine: Dp, em: Dp): Dp {
        val ink = em * (BarLayout.BUTTON_INK_ASCENT + BarLayout.BUTTON_INK_DESCENT)
        val travel = ink + RIPPLE_LIFT
        return captionLine + (rowHeight - captionLine - travel) / 2 + RIPPLE_LIFT + em * BarLayout.BUTTON_INK_ASCENT
    }

    /** Latest's ink from the row's top: its top with a letter fully lifted, and its bottom at rest. */
    fun latestInk(rowHeight: Dp, captionLine: Dp, em: Dp): Pair<Dp, Dp> {
        val baseline = latestBaseline(rowHeight, captionLine, em)
        return baseline - em * BarLayout.BUTTON_INK_ASCENT - RIPPLE_LIFT to baseline + em * BarLayout.BUTTON_INK_DESCENT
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
        LaunchedEffect(o.step, o.replying) {
            when {
                o.step == OnboardingStep.INTRO -> {
                    delay(Onboarding.INTRO_MS)
                    vm.introElapsed()
                }
                o.replying -> {
                    delay(Onboarding.REPLY_MS)
                    vm.reply()
                }
                o.step == OnboardingStep.DONE -> goBack(Unit)
            }
        }
        // Each Move played slides in, the player's and Chess's.
        val motion = remember(o.ply) { OperaGame.game.moves[o.ply - 1].takeIf { o.ply > OperaGame.START_PLY }?.let { Motion(it, o.ply) } }
        LightTheme(colors = themeColors) {
            Box(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Top,
                ) {
                    BoardTopBar(
                        o.title,
                        StripButton(UiCopy.BACK_DESCRIPTION) { vm.arrow() },
                        backSwell = if (o.pulse == OnboardingPulse.ARROW) rememberBeat() else null,
                    )
                    Box(Modifier.size(POSITION_VIEW_SIZE)) {
                        PositionView(
                            position = o.position,
                            lastMove = OperaGame.game.moves.getOrNull(o.shownPly - 1),
                            input = o.selected?.let { MoveInput(o.position, selected = it) },
                            bottom = Side.WHITE,
                            onTouch = vm::touch,
                            description = UiCopy.BOARD_DESCRIPTION,
                            pieceSet = pieceSet ?: PieceSet.DEFAULT,
                            checkRing = o.checkRingShows,
                            motion = motion.takeIf { o.step == OnboardingStep.PLAY || o.step == OnboardingStep.INTRO },
                            swellTarget = o.swellTarget,
                        )
                        o.markedPiece?.let { PieceMarker(it) }
                    }
                    // The row under the board (PV87): the caption on its top line, where a Game's board has
                    // its Captured Pieces (E12), and the instruction or Latest centred in the room below.
                    Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        val captionLine = with(LocalDensity.current) { OnboardingLayout.CAPTION_LINE_DESIGN_PX.designVerticalPxToSp().toDp() }
                        Box(Modifier.fillMaxWidth().height(captionLine), contentAlignment = Alignment.TopCenter) {
                            LightText(UiCopy.ONBOARDING_CAPTION, LightTextVariant.Fine, lighten = true, align = TextAlign.Center, maxLines = 1)
                        }
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            val hint = o.hint
                            when {
                                hint != null -> Instruction(hint)
                                o.latestShows -> LatestButton(captionLine, rippling = o.pulse == OnboardingPulse.LATEST) { vm.latest() }
                            }
                        }
                    }
                }
                WheelTab(o.wheelTab, o.shownPly)
            }
        }
    }
}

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

/** The marker bobbing over the piece to move (PV90), White at the bottom, drawn over the board. */
@Composable
private fun PieceMarker(square: Square) {
    val beat = rememberBeat()
    val dark = Color(Shades.argb(Shades.MARKER))
    Canvas(Modifier.size(POSITION_VIEW_SIZE)) {
        val cell = size.width / 8
        val x = square.file * cell + cell / 2
        val tip = (7 - square.rank) * cell - cell * 0.05f + cell * 0.12f * beat.value
        val half = cell * 0.2f
        val triangle = Path().apply {
            moveTo(x - half, tip - cell * 0.3f)
            lineTo(x + half, tip - cell * 0.3f)
            lineTo(x, tip)
            close()
        }
        drawPath(triangle, dark, style = Stroke(cell * 0.06f))
        drawPath(triangle, Color.White)
    }
}

/**
 * Latest under the caption (PV87): the board's own button, LightOS `Button` in caps with no outline,
 * its target the room's full height. While it is asked for, its letters ripple ([OnboardingLayout]).
 */
@Composable
private fun LatestButton(captionLine: Dp, rippling: Boolean, onClick: () -> Unit) {
    val label = ActionBarLayout.label(UiCopy.LATEST)
    val em = with(LocalDensity.current) { LightThemeTokens.typography.button.fontSize.value.designVerticalPxToSp().toDp() }
    val clock = if (rippling) {
        val period = OnboardingLayout.ripplePeriodMs(label.length)
        rememberInfiniteTransition(label = "ripple").animateFloat(
            0f, period.toFloat(), infiniteRepeatable(tween(period, easing = LinearEasing), RepeatMode.Restart), label = "ms",
        )
    } else {
        null
    }
    Box(
        Modifier
            .fillMaxHeight()
            .lightClickable(onClickLabel = UiCopy.LATEST_DESCRIPTION, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = UiCopy.LATEST_DESCRIPTION }
            .padding(horizontal = StripLayout.BUTTON_PADDING),
    ) {
        Row(Modifier.latestLine(captionLine, em)) {
            label.forEachIndexed { i, letter ->
                LightText(
                    letter.toString(),
                    LightTextVariant.Button,
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        translationY = -OnboardingLayout.RIPPLE_LIFT.toPx() * (clock?.let { OnboardingLayout.rippleLift(i, it.value) } ?: 0f)
                    },
                )
            }
        }
    }
}

/**
 * Places Latest's label so its baseline is [OnboardingLayout.latestBaseline] from the top of the row
 * under the board, which begins [captionLine] above the room this label fills.
 */
private fun Modifier.latestLine(captionLine: Dp, em: Dp): Modifier = layout { measurable, constraints ->
    val text = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    if (!constraints.hasBoundedHeight) return@layout layout(text.width, text.height) { text.place(0, 0) }
    val room = constraints.maxHeight
    val baseline = (OnboardingLayout.latestBaseline(room.toDp() + captionLine, captionLine, em) - captionLine).roundToPx()
    layout(text.width, room) { text.place(0, baseline - text[FirstBaseline]) }
}

/**
 * The wheel tab (PV82): a small rounded tab at the left edge beside the LP3's wheel, its ridges rolling
 * a notch with each Ply, and an arrow bobbing the way to turn, or at the wheel for a click (PV89). It
 * slides in while [turn] is set.
 */
@Composable
private fun WheelTab(turn: Wheel?, shownPly: Int) {
    var last by remember { mutableStateOf(Wheel.BACK) }
    if (turn != null) last = turn
    val slide by animateDpAsState(if (turn != null) 0.dp else -TAB_REACH, tween(TAB_SLIDE_MS), label = "tab")
    if (turn == null && slide <= -TAB_REACH) return
    val bob by rememberBeat()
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
        var y = w / 2 + pitch * OnboardingLayout.ridgePhase(shownPly, WHEEL_BACK_TURNS_DOWN)
        while (y < size.height - w / 2) {
            drawLine(color, Offset(stroke * 2, y), Offset(w - stroke * 2, y), strokeWidth = stroke)
            y += pitch
        }
        val ax = w + (size.width - w) / 2
        val reach = 4.dp.toPx()
        val path = if (last == Wheel.CLICK) {
            // For a click, it points at the wheel and pokes toward it, its tip clear of the tab's outline.
            val tipX = w + CLICK_TIP_REST.toPx() - CLICK_POKE.toPx() * bob
            val cy = size.height / 2
            Path().apply {
                moveTo(tipX + reach, cy - reach)
                lineTo(tipX, cy)
                lineTo(tipX + reach, cy + reach)
            }
        } else {
            val ay = size.height / 2 + (if (down) 1 else -1) * reach * bob
            val tip = if (down) reach else -reach
            Path().apply {
                moveTo(ax - reach, ay - tip)
                lineTo(ax, ay + tip)
                lineTo(ax + reach, ay - tip)
            }
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/**
 * Which way the rim of the LP3's wheel moves under the thumb on a turn back, as the screen draws it: up,
 * so false. Review steps back on KEYCODE_WHEEL_CCW (317), counterclockwise as Light names it, seen from
 * outside the phone (PV89). The owner checked it by hand on the LP3 (2026-12-12): "I can confirm the
 * current behavior of CCW and CW matches both in game and in how to play. The arrow is wrong in how to
 * play." The arrow had been inferred from the keycode's name and drawn down.
 */
private const val WHEEL_BACK_TURNS_DOWN = false

private const val TAB_SLIDE_MS = 500
private val TAB_TOP = 60.dp
private val TAB_HEIGHT = 80.dp
private val TAB_WIDTH = 14.dp
private val TAB_REACH = 24.dp
private val CLICK_TIP_REST = 4.5.dp
private val CLICK_POKE = 3.dp
