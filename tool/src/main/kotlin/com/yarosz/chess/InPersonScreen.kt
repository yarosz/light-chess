package com.yarosz.chess

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.yarosz.chess.board.ActionRow
import com.yarosz.chess.board.BarLayout
import com.yarosz.chess.board.BoardTopBar
import com.yarosz.chess.board.MoveInput
import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.board.PositionView
import com.yarosz.chess.board.Review
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.board.StripLayout
import com.yarosz.chess.board.Touch
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.board.rememberGlide
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.InPersonState

/**
 * The In-person board's top bar and action row (PV100), as [GameStrip] is the computer's: "White to
 * move" with Takeback once a Move is on the board; at a Result, the Result naming the Side, with
 * Takeback when a Move made it, then Next; in Review, Latest alone and no Menu mark (N21).
 */
data class InPersonStrip(
    val status: String,
    val buttons: List<GameButton>,
    val statusLines: Int = 1,
    val menu: Boolean = true,
) {
    companion object {
        fun of(state: InPersonState, reviewPly: Int?): InPersonStrip {
            val game = state.game?.game ?: return InPersonStrip(UiCopy.NEW_GAME, emptyList(), menu = false)
            val takeback = listOf(GameButton.TAKEBACK).filter { state.canTakeBack }
            return when {
                reviewPly != null -> InPersonStrip(UiCopy.review(reviewPly, game.ply), listOf(GameButton.LATEST), menu = false)
                state.over -> InPersonStrip(UiCopy.inPersonResult(game.result), takeback + GameButton.NEXT, StripLayout.STATUS_MAX_LINES)
                else -> InPersonStrip(UiCopy.toMove(game.position.sideToMove), takeback)
            }
        }

        /** A button's spoken description on this board: Takeback's names no "you" (PV100). */
        fun description(button: GameButton): String =
            if (button == GameButton.TAKEBACK) UiCopy.IN_PERSON_TAKEBACK_DESCRIPTION else button.description
    }
}

/**
 * The In-person board's touches and Review over the process's [InPersonOwner]. Input is live for
 * whichever Side is to move (PV98).
 */
class InPersonViewModel(private val owner: InPersonOwner) : BoardViewModel<Unit>() {
    private var input by mutableStateOf<MoveInput?>(null)
    private var review by mutableStateOf(Review())

    fun input(state: InPersonState): MoveInput? {
        val game = state.game ?: return null
        if (!state.inPlay) return null
        val position = game.game.position
        val current = input
        if (current != null && current.position == position) return current
        return MoveInput(position, setOf(position.sideToMove))
    }

    /** A Takeback or a new Game below the reviewed Ply ends Review. */
    fun review(state: InPersonState): Review {
        val ply = review.ply ?: return review
        val game = state.game ?: return Review()
        return if (ply >= game.game.ply) Review() else review
    }

    fun touch(touch: Touch) {
        owner.touched()
        val state = owner.state.value ?: return
        if (review(state).active) {
            if (touch is Touch.Tap) review = Review()
            return
        }
        val step = input(state)?.touch(touch) ?: return
        input = step.input
        step.move?.let { owner.play(it, slide = step.slides) }
    }

    fun leaveReview() {
        owner.touched()
        review = Review()
    }

    /** Reversed while the screen is turned (PV99), so the wheel feels the same to the player across the table. */
    override fun onWheel(key: Wheel): Boolean {
        val state = owner.state.value ?: return false
        val game = state.game ?: return false
        val next = review(state).wheel(key.turned(state.view.turned), game.game.ply) ?: return false
        owner.touched()
        review = next
        return true
    }

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) = owner.resume()

    override fun onAppPause() = owner.pause()
}

/**
 * The In-person board (PV98-PV100), a place one step from Home laid out as the computer's (E1, E2).
 * Its Facing (PV99) sets the bottom Side and, for Slide it across, whether the whole screen is turned to
 * face Black, the player across the table; the board is centred for it, so the squares never move. With
 * no Game at all it goes back to Home.
 */
class InPersonScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, InPersonViewModel>(sealedActivity) {

    override val viewModelClass: Class<InPersonViewModel>
        get() = InPersonViewModel::class.java

    private val inPerson: InPersonOwner by lazy { InPersonOwner.of(lightContext.filesDir) }

    /** For the Piece Set only (P2, M1). */
    private val owner: PuzzleOwner by lazy { PuzzleOwner.of(lightContext.filesDir, lightContext::readAsset) }

    override fun createViewModel() = InPersonViewModel(inPerson)

    override fun onScreenDestroy() = inPerson.pause()

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val inPersonState by inPerson.state.collectAsState()
        val pieceSet by owner.pieceSet.collectAsState()
        val awake by inPerson.awake.collectAsState()
        LightTheme(colors = themeColors) {
            Box(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                AndroidView(factory = { View(it) }, modifier = Modifier.size(0.dp), update = { it.keepScreenOn = awake })
                val state = inPersonState ?: return@Box
                val set = pieceSet ?: return@Box
                if (state.game == null) {
                    LaunchedEffect(Unit) { goBack() }
                    return@Box
                }
                BoxWithConstraints(Modifier.fillMaxSize().turned(state.view.turned)) {
                    Board(state, set, if (state.data.facing == Facing.ACROSS) BarLayout.centredBoardTop(maxHeight) else BarLayout.topBarHeight(maxWidth))
                }
            }
        }
    }

    @Composable
    private fun Board(state: InPersonState, pieceSet: PieceSet, boardTop: Dp) {
        val vm = viewModel
        val game = state.game?.game ?: return
        val motion by inPerson.motion.collectAsState()
        val review = vm.review(state)
        val positions = game.positions
        val shown = review.ply ?: positions.lastIndex
        val glide = rememberGlide(game.moves, positions, shown)
        val strip = InPersonStrip.of(state, review.ply)
        val buttons = strip.buttons.map { button ->
            StripButton(button.label, InPersonStrip.description(button)) {
                when (button) {
                    GameButton.TAKEBACK -> inPerson.takeback()
                    GameButton.NEXT -> { inPerson.touched(); navigateTo({ MenuScreen(it, MenuPage.IN_PERSON_NEW_GAME, overGame = false) }) }
                    GameButton.LATEST -> vm.leaveReview()
                    GameButton.HINT, GameButton.MOVE_NOW -> {}
                }
            }
        }
        val menu = StripButton(UiCopy.MENU_DESCRIPTION) { inPerson.touched(); navigateTo({ MenuScreen(it, MenuPage.IN_PERSON_MENU, overGame = false) }) }
        val live = review.ply == null
        val view = state.view
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top,
        ) {
            Box(Modifier.height(boardTop)) {
                BoardTopBar(strip.status, StripButton(UiCopy.BACK_DESCRIPTION) { goBack() }, menu.takeIf { strip.menu })
            }
            PositionView(
                position = positions[shown],
                lastMove = game.moves.getOrNull(shown - 1),
                input = if (live) vm.input(state) else null,
                bottom = view.bottom,
                onTouch = vm::touch,
                description = UiCopy.BOARD_DESCRIPTION,
                motion = glide ?: motion.takeIf { live },
                pieceSet = pieceSet,
            )
            ActionRow(buttons, Modifier.weight(1f), captured = rememberCapturedRow(game, shown, view.bottom, pieceSet))
        }
    }
}
