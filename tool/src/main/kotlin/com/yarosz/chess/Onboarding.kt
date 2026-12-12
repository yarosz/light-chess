package com.yarosz.chess

import com.yarosz.chess.board.Review
import com.yarosz.chess.board.Touch
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.Square

/**
 * Morphy's Opera Game, Paris 1858 (PV82): the Game How to play opens on, twelve Plies before its end,
 * Black to play 11...Nbd7 (PV95). Replayed through the rules core, so every Move is checked legal and the last one, Rd8, is mate.
 */
object OperaGame {
    private val UCI = listOf(
        "e2e4", "e7e5", "g1f3", "d7d6", "d2d4", "c8g4", "d4e5", "g4f3", "d1f3", "d6e5", "f1c4",
        "g8f6", "f3b3", "d8e7", "b1c3", "c7c6", "c1g5", "b7b5", "c3b5", "c6b5", "c4b5", "b8d7",
        "e1c1", "a8d8", "d1d7", "d8d7", "h1d1", "e7e6", "b5d7", "f6d7", "b3b8", "d7b8", "d1d8",
    )

    val game: Game = UCI.fold(Game.of()) { game, uci -> game + requireNotNull(game.position.moveFromUci(uci)) { uci } }

    /**
     * The Ply How to play opens on (PV95): after 11.Bxb5+, before 11...Nbd7, which Chess plays first, so
     * the player sees the opponent move (PV93) and then castles.
     */
    const val START_PLY: Int = 21

    /**
     * Who the player moves for (PV90); Chess plays every other Move after [Onboarding.REPLY_MS]. The one
     * place the reply rule lives: playing Black too adds Black to this set and Black's lines to [PIECE_LINES].
     */
    val PLAYER: Set<Side> = setOf(Side.WHITE)

    /** Which piece each of the player's Moves asks for, in order; the target's line comes from the Move (PV95). */
    private val PIECE_LINES = listOf(
        UiCopy.ONBOARDING_TAP_KING,
        UiCopy.ONBOARDING_TAP_ROOK,
        UiCopy.ONBOARDING_TAP_OTHER_ROOK,
        UiCopy.ONBOARDING_TAP_BISHOP,
        UiCopy.ONBOARDING_TAP_QUEEN,
        UiCopy.ONBOARDING_TAP_ROOK,
    )

    /** The player's Moves, by the Ply each is played from. */
    val guides: Map<Int, Guide> = (START_PLY until game.ply)
        .filter { game.positions[it].sideToMove in PLAYER }
        .also { require(it.size == PIECE_LINES.size) { "one piece line per Move the player plays" } }
        .zip(PIECE_LINES) { ply, piece -> ply to Guide(game.moves[ply], piece, targetLine(ply)) }
        .toMap()

    /** The target's line names its square (PV95): a capture names the piece taken, mate says so. */
    private fun targetLine(ply: Int): String {
        val move = game.moves[ply]
        val taken = game.positions[ply].pieceAt(move.to)
        return when {
            game.positions[ply + 1].isCheckmate -> UiCopy.onboardingMate(move.to)
            taken != null -> UiCopy.onboardingTake(taken.type, move.to)
            else -> UiCopy.onboardingMoveTo(move.to)
        }
    }
}

/** One Move the player is walked through (PV90): [pieceHint] while its piece waits, [targetHint] once it is selected. */
data class Guide(val move: Move, val pieceHint: String, val targetHint: String)

/** How to play's steps (PV82), in order. Each one names what the player is asked to do next. */
enum class OnboardingStep {
    /** Play the last twelve Plies, the player's Moves guided, Chess replying (PV90, PV95). */
    PLAY,

    /** Mate has been played; the wheel tab is about to slide in ([Onboarding.INTRO_MS]). */
    INTRO,

    /** Turn the wheel back three Plies. */
    BACK,

    /** Turn the wheel forward one Ply. */
    FORWARD,

    /** Click the wheel, which goes to the latest Position (PV89). */
    CLICK,

    /** Tap the back arrow, which pulses (PV91: straight after the click). */
    ARROW,

    /** The arrow was tapped, at the end or to skip the rest: Chess goes Home. */
    DONE,
}

/** What swells on How to play's screen (PV87): one thing at most, the next thing to touch. */
enum class OnboardingPulse {
    /** The marker over the piece to move, before it is selected (PV90). */
    PIECE,

    /** The selected piece's one target, swelling (PV90). */
    TARGET,
    ARROW,
}

/**
 * How to play (PV82): a short guided run through the board, the wheel's Review and the back arrow on
 * [OperaGame]. Pure and immutable; each event returns the next [Onboarding].
 *
 * While playing, [ply] is the Position on the board and [selected] the guided piece while it is
 * selected. [review] is the board's own Review over the whole Game once mate is played.
 */
data class Onboarding(
    val step: OnboardingStep = OnboardingStep.PLAY,
    val review: Review = Review(),
    val ply: Int = OperaGame.START_PLY,
    val selected: Square? = null,
) {
    /** The player's Move asked for now, or null: Chess is replying, or play is over. */
    val guide: Guide? get() = if (step == OnboardingStep.PLAY) OperaGame.guides[ply] else null

    /** Chess is about to play its Move ([REPLY_MS]). */
    val replying: Boolean get() = step == OnboardingStep.PLAY && guide == null

    /** The Ply on the board. */
    val shownPly: Int
        get() = if (step == OnboardingStep.PLAY) ply else review.ply ?: LATEST_PLY

    val position: Position get() = OperaGame.game.positions[shownPly]

    val title: String
        get() = when {
            step == OnboardingStep.PLAY -> if (replying) UiCopy.THINKING else UiCopy.YOUR_MOVE
            review.active -> UiCopy.review(shownPly, LATEST_PLY)
            else -> UiCopy.CHECKMATE
        }

    /** The italic line under the caption, or null: in Review once the arrow is asked for, Latest takes its place. */
    val hint: String?
        get() = when (step) {
            OnboardingStep.PLAY -> guide?.let { if (selected == null) it.pieceHint else it.targetHint }
            OnboardingStep.BACK -> UiCopy.ONBOARDING_BACK
            OnboardingStep.FORWARD -> if (review.active) UiCopy.ONBOARDING_FORWARD else UiCopy.ONBOARDING_BACK_AGAIN
            OnboardingStep.CLICK -> if (review.active) UiCopy.ONBOARDING_CLICK else UiCopy.ONBOARDING_BACK_AGAIN
            OnboardingStep.ARROW -> if (review.active) null else UiCopy.ONBOARDING_ARROW
            OnboardingStep.INTRO, OnboardingStep.DONE -> null
        }

    val pulse: OnboardingPulse?
        get() = when (step) {
            OnboardingStep.PLAY -> guide?.let { if (selected == null) OnboardingPulse.PIECE else OnboardingPulse.TARGET }
            OnboardingStep.ARROW -> OnboardingPulse.ARROW
            else -> null
        }

    /** The piece the marker points at (PV90), until it is selected. */
    val markedPiece: Square? get() = guide?.move?.from?.takeIf { pulse == OnboardingPulse.PIECE }

    /** The selected piece's target (PV90): the only one drawn, swelling, as soon as the piece is selected. */
    val swellTarget: Square? get() = guide?.move?.to?.takeIf { pulse == OnboardingPulse.TARGET }

    /**
     * The last Move's marks: none on the opening Position (PV95), whose last Move, 11.Bxb5+, the player
     * never saw played.
     */
    val lastMove: Move?
        get() = if (shownPly == OperaGame.START_PLY) null else OperaGame.game.moves.getOrNull(shownPly - 1)

    /** Latest in the bar: in Review, while no hint takes its line. */
    val latestShows: Boolean get() = review.active && hint == null

    /**
     * The wheel tab beside the wheel, with what its arrow asks for (a turn back or forward, or a click);
     * null while it is away.
     */
    val wheelTab: Wheel?
        get() = when (step) {
            OnboardingStep.BACK -> Wheel.BACK
            OnboardingStep.FORWARD -> if (review.active) Wheel.FORWARD else Wheel.BACK
            OnboardingStep.CLICK -> if (review.active) Wheel.CLICK else Wheel.BACK
            else -> null
        }

    /**
     * The guided piece is the only one that moves, and only to its target (PV90): any other touch
     * leaves the pointer where it is, so the player is never stuck.
     */
    fun touch(touch: Touch): Onboarding {
        val move = guide?.move ?: return this
        return when (touch) {
            is Touch.Tap -> tap(touch.square, move)
            // A drag of the guided piece drops it as a tap would; anything else dragged is a tap where it started.
            is Touch.Release -> when {
                touch.pressed != move.from -> tap(touch.pressed, move)
                touch.over == move.to -> played()
                else -> copy(selected = move.from)
            }
            is Touch.Lift, is Touch.Over, Touch.Cancel -> this
        }
    }

    private fun tap(square: Square, move: Move): Onboarding = when {
        square == move.from -> copy(selected = if (selected == null) square else null)
        selected != null && square == move.to -> played()
        else -> this
    }

    /** The next Ply is on the board; after the last, mate, the wheel tab's intro. */
    private fun played(): Onboarding {
        val next = ply + 1
        return if (next == LATEST_PLY) Onboarding(OnboardingStep.INTRO, ply = next) else copy(ply = next, selected = null)
    }

    /** Chess plays its reply. */
    fun reply(): Onboarding = if (replying) played() else this

    fun introElapsed(): Onboarding = if (step == OnboardingStep.INTRO) copy(step = OnboardingStep.BACK) else this

    /**
     * A wheel press; null leaves it to LightOS. While playing the board takes every turn and does
     * nothing with it, as a board does with nothing to review (N20); the click goes to LightOS.
     */
    fun wheel(key: Wheel): Onboarding? {
        if (step == OnboardingStep.PLAY || step == OnboardingStep.INTRO) return if (key == Wheel.CLICK) null else this
        val next = review.wheel(key, LATEST_PLY) ?: return null
        if (key == Wheel.CLICK) return latestFrom(next, clicked = true)
        val moved = copy(review = next)
        if (moved.shownPly == shownPly) return moved
        return when {
            step == OnboardingStep.BACK && moved.shownPly <= LATEST_PLY - BACK_PLIES -> moved.copy(step = OnboardingStep.FORWARD)
            step == OnboardingStep.FORWARD && key == Wheel.FORWARD -> moved.copy(step = OnboardingStep.CLICK)
            else -> moved
        }
    }

    fun latest(): Onboarding = if (review.active) latestFrom(Review(), clicked = false) else this

    /** Only the wheel's click completes CLICK, and the arrow is asked for next (PV91). */
    private fun latestFrom(review: Review, clicked: Boolean): Onboarding = copy(
        review = review,
        step = if (step == OnboardingStep.CLICK && clicked) OnboardingStep.ARROW else step,
    )

    /** The back arrow: at any step it skips the rest. */
    fun arrow(): Onboarding = copy(step = OnboardingStep.DONE)

    companion object {
        val LATEST_PLY: Int = OperaGame.game.ply

        /** Plies back before the hint asks to turn forward. */
        const val BACK_PLIES = 3

        /** From the player's Move to Chess's reply (PV90). */
        const val REPLY_MS = 1_000L

        /** From mate to the wheel tab sliding in. */
        const val INTRO_MS = 1_800L
    }
}
