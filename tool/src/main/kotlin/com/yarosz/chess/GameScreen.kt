package com.yarosz.chess

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.yarosz.chess.board.MoveInput
import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.board.PositionView
import com.yarosz.chess.board.LatestMove
import com.yarosz.chess.board.Motion
import com.yarosz.chess.board.UnseenMove
import com.yarosz.chess.board.UnseenMoves
import com.yarosz.chess.board.UnseenMoveClock
import com.yarosz.chess.board.Review
import com.yarosz.chess.board.ActionRow
import com.yarosz.chess.board.BoardTopBar
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.board.Touch
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.board.rememberGlide
import com.yarosz.chess.games.GameState
import com.yarosz.chess.games.Phase

/**
 * The computer's board: the touches in progress ([MoveInput]) and Review over the process's
 * [GameOwner], which runs the computer. The computer thinks while the board or its Menu shows, and
 * stops when the board leaves for Home (N2, R4.11) or the Tool pauses (B6).
 */
class GameViewModel(private val game: GameOwner) : BoardViewModel<Unit>() {
    private var input by mutableStateOf<MoveInput?>(null)
    private var review by mutableStateOf(Review())

    /** The Game [review] belongs to, by its seed: a new Game starts at its latest Position. */
    private var reviewFor by mutableStateOf<Long?>(null)

    /** The input for the user's Move in [state]; null while the computer thinks or the Game is over (contradiction 3). */
    fun input(state: GameState): MoveInput? {
        val record = state.record ?: return null
        if (state.phase != Phase.USER) return null
        val position = record.game.position
        val current = input
        if (current != null && current.position == position) return current
        return MoveInput(position, setOf(record.userSide))
    }

    fun review(state: GameState): Review {
        val ply = review.ply ?: return review
        val record = state.record ?: return Review()
        return if (reviewFor != record.seed || ply >= record.game.ply) Review() else review
    }

    /**
     * The computer's Move as the board plays it (PV103): live, it slides in over its 200 ms (F11); a reply
     * that landed under the board's Menu holds, then slides, when the board shows again.
     */
    private val unseen = UnseenMoves(liveMs = Motion.ENGINE_MS, known = game::drawnPly, drew = game::drew)

    /** What the board plays of the computer's latest Move now, or null: only while its Ply is still the Game's latest. */
    val unseenMove: UnseenMove? get() = unseen.now?.takeIf { it.ply == game.state.value?.record?.game?.ply }

    private fun latest(state: GameState): LatestMove {
        val record = state.record ?: return LatestMove(0, null, theirs = false, game = NO_GAME)
        val played = record.game
        val theirs = played.ply > 0 && played.positions[played.ply - 1].sideToMove != record.userSide
        return LatestMove(played.ply, played.moves.lastOrNull(), theirs, record.seed ?: 0)
    }

    /** The Game or Review changed: the board's Unseen Move follows (PV103). */
    fun moved() {
        val state = game.state.value
        unseen.moved(state?.let(::latest), state != null && review(state).active)
    }

    /** Follows the Game while the board is composed, so the computer's reply slides in live. */
    suspend fun follow() {
        game.state.map { it?.let(::latest) }.distinctUntilChanged().collect { moved() }
    }

    /** The hold of the Unseen Move [id] is over: the reply slides in. */
    fun slide(id: Int) = unseen.holdOver(id)

    /** The Unseen Move [id] has landed. */
    fun land(id: Int) = unseen.landed(id)

    /** A button on the visible board: what plays lands first, and counts as seen. */
    fun cut() {
        moved()
        unseen.cut()
    }

    fun touch(touch: Touch) {
        game.touched()
        moved()
        if (unseen.cut()) return
        val state = game.state.value ?: return
        if (review(state).active) {
            if (touch is Touch.Tap) review = Review()
            return moved()
        }
        val step = input(state)?.touch(touch) ?: return
        input = step.input
        step.move?.let { game.play(it, slide = step.slides) }
    }

    fun leaveReview() {
        game.touched()
        review = Review()
        moved()
    }

    override fun onWheel(key: Wheel): Boolean {
        val state = game.state.value ?: return false
        val record = state.record ?: return false
        moved()
        if (unseen.cut()) {
            game.touched()
            return true
        }
        val next = review(state).wheel(key, record.game.ply) ?: return false
        game.touched()
        review = next
        reviewFor = record.seed
        moved()
        return true
    }

    /** The board showing, or the Tool opening on it: the computer resumes if it was thinking (B6). */
    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        arrived()
        game.resume()
    }

    /** The board came on screen (PV103): a reply that landed while it was covered plays. */
    fun arrived() {
        val state = game.state.value
        unseen.show(state?.let(::latest), state != null && review(state).active)
    }

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) = covered()

    /** Another screen covers the board (its Menu): nothing plays under it, nor counts as seen. */
    fun covered() = unseen.hide()

    override fun onAppPause() {
        unseen.hide()
        game.pause()
    }

    private companion object {
        /** The key of "no Game yet", so a first Game counts as a new one (PV103). */
        const val NO_GAME = Long.MIN_VALUE
    }
}

/**
 * The computer's board (v2 PR 4; N2: a place, one step from Home): the user's Side at the bottom, the
 * top bar's arrow, status and Menu mark and the action row's buttons by context (layout E, E1-E2). With no Game at all (a lost file)
 * it goes back to Home.
 */
class GameScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, GameViewModel>(sealedActivity) {

    override val viewModelClass: Class<GameViewModel>
        get() = GameViewModel::class.java

    private val game: GameOwner by lazy { GameOwner.of(lightContext.filesDir, lightContext::readAsset) }

    /** For the Piece Set only: it is kept in `puzzles.json` and every board draws it (P2, M1). */
    private val owner: PuzzleOwner by lazy { PuzzleOwner.of(lightContext.filesDir, lightContext::readAsset) }

    override fun createViewModel() = GameViewModel(game)

    /** Leaving the board for Home stops the computer's search until the board shows again (N2, R4.11). */
    override fun onScreenDestroy() = game.pause()

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val gameState by game.state.collectAsState()
        val pieceSet by owner.pieceSet.collectAsState()
        val awake by game.awake.collectAsState()
        LightTheme(colors = themeColors) {
            Box(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                AndroidView(factory = { View(it) }, modifier = Modifier.size(0.dp), update = { it.keepScreenOn = awake })
                // The board waits for its file and for the Piece Set (read before any Band, M4), so the
                // first frame of a Game draws the chosen set.
                val state = gameState ?: return@Box
                val set = pieceSet ?: return@Box
                if (state.record == null) {
                    LaunchedEffect(Unit) { goBack() }
                    return@Box
                }
                LaunchedEffect(Unit) { viewModel.follow() }
                GameView(state, set)
            }
        }
    }

    @Composable
    private fun GameView(state: GameState, pieceSet: PieceSet) {
        val vm = viewModel
        val record = state.record ?: return
        val motion by game.motion.collectAsState()
        val review = vm.review(state)
        val positions = record.game.positions
        val unseenMove = vm.unseenMove
        val shown = review.ply ?: unseenMove?.drawnPly ?: positions.lastIndex
        val glide = rememberGlide(record.game.moves, positions, review.ply ?: positions.lastIndex)
        val strip = GameStrip.of(state, review.ply)
        val buttons = strip.buttons.map { button ->
            StripButton(button.label, button.description) {
                vm.cut()
                when (button) {
                    GameButton.HINT -> game.hint()
                    GameButton.MOVE_NOW -> game.moveNow()
                    GameButton.TAKEBACK -> game.takeback()
                    GameButton.NEXT -> { game.touched(); navigateTo({ MenuScreen(it, MenuPage.NEW_GAME, overGame = true) }) }
                    GameButton.LATEST -> vm.leaveReview()
                }
            }
        }
        val menu = StripButton(UiCopy.MENU_DESCRIPTION) { vm.cut(); game.touched(); navigateTo({ MenuScreen(it, MenuPage.MENU, overGame = true) }) }
        val live = review.ply == null
        // E1, E2: the top bar (the arrow, the status, the Menu mark), the board, then the action row.
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top,
        ) {
            // A Game the replayed reply ended shows its Result once the Move lands; it is spoken at once.
            UnseenMoveClock(unseenMove, vm::slide, vm::land)
            BoardTopBar(strip.status, StripButton(UiCopy.BACK_DESCRIPTION) { vm.cut(); goBack() }, menu.takeIf { strip.menu }, quiet = unseenMove != null && record.game.result != null)
            PositionView(
                position = positions[shown],
                lastMove = record.game.moves.getOrNull(shown - 1),
                input = if (live && unseenMove == null) vm.input(state) else null,
                bottom = state.bottom,
                onTouch = vm::touch,
                description = UiCopy.BOARD_DESCRIPTION,
                hint = state.hint?.from.takeIf { live },
                hintTarget = state.hint?.to.takeIf { live },
                motion = if (unseenMove != null) unseenMove.motion else glide ?: motion.takeIf { live },
                pieceSet = pieceSet,
            )
            ActionRow(buttons, Modifier.weight(1f), captured = rememberCapturedRow(record.game, shown, state.bottom, pieceSet))
        }
    }
}
