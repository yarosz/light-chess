package com.yarosz.chess

import com.yarosz.chess.board.Review
import com.yarosz.chess.board.Touch
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Square

/**
 * Morphy's Opera Game, Paris 1858 (PV82): the Game How to play opens on, one Move before its end.
 * Replayed through the rules core, so every Move is checked legal and the last one, Rd8, is mate.
 */
object OperaGame {
    private val UCI = listOf(
        "e2e4", "e7e5", "g1f3", "d7d6", "d2d4", "c8g4", "d4e5", "g4f3", "d1f3", "d6e5", "f1c4",
        "g8f6", "f3b3", "d8e7", "b1c3", "c7c6", "c1g5", "b7b5", "c3b5", "c6b5", "c4b5", "b8d7",
        "e1c1", "a8d8", "d1d7", "d8d7", "h1d1", "e7e6", "b5d7", "f6d7", "b3b8", "d7b8", "d1d8",
    )

    val game: Game = UCI.fold(Game.of()) { game, uci -> game + requireNotNull(game.position.moveFromUci(uci)) { uci } }

    /** The Ply the player starts from, White to move: one Move before mate. */
    val START_PLY: Int = game.ply - 1

    val ROOK: Square = Square.parse("d1")!!
    val MATE_SQUARE: Square = Square.parse("d8")!!
}

/** How to play's steps (PV82), in order. Each one names what the player is asked to do next. */
enum class OnboardingStep {
    /** Play Rd8, the last Move. */
    MATE,

    /** Mate has been played; the wheel tab is about to slide in ([Onboarding.INTRO_MS]). */
    INTRO,

    /** Turn the wheel back three Plies. */
    BACK,

    /** Turn the wheel forward one Ply. */
    FORWARD,

    /** Click the wheel, which goes to the latest Position (PV89). */
    CLICK,

    /** Tap Latest, which pulses. */
    LATEST,

    /** Tap the back arrow, which pulses. */
    ARROW,

    /** The arrow was tapped, at the end or to skip the rest: Chess goes Home. */
    DONE,
}

/** What swells on How to play's screen (PV87): one thing at most, the next thing to touch. */
enum class OnboardingPulse {
    /** The marker over the rook on d1, before it is selected. */
    ROOK,

    /** d8's target dot swelling, after the selected rook was sent somewhere else. */
    MATE_SQUARE,
    LATEST,
    ARROW,
}

/**
 * How to play (PV82): a short guided run through the board, the wheel's Review and the back arrow on
 * [OperaGame]. Pure and immutable; each event returns the next [Onboarding].
 *
 * [review] is the board's own Review over the whole Game once mate is played. [selected] is the rook
 * while it is selected, and [missed] says the selected rook was sent to a square other than d8.
 */
data class Onboarding(
    val step: OnboardingStep = OnboardingStep.MATE,
    val review: Review = Review(),
    val selected: Square? = null,
    val missed: Boolean = false,
) {
    /** The Ply on the board. */
    val shownPly: Int
        get() = if (step == OnboardingStep.MATE) OperaGame.START_PLY else review.ply ?: LATEST_PLY

    val position: Position get() = OperaGame.game.positions[shownPly]

    val title: String
        get() = when {
            step == OnboardingStep.MATE -> UiCopy.YOUR_MOVE
            review.active -> UiCopy.review(shownPly, LATEST_PLY)
            else -> UiCopy.CHECKMATE
        }

    /** The italic line under the caption, or null. Once Latest pulses, no hint ever returns. */
    val hint: String?
        get() = when (step) {
            OnboardingStep.MATE -> UiCopy.ONBOARDING_TAP
            OnboardingStep.BACK -> UiCopy.ONBOARDING_BACK
            OnboardingStep.FORWARD -> if (review.active) UiCopy.ONBOARDING_FORWARD else UiCopy.ONBOARDING_BACK_AGAIN
            OnboardingStep.CLICK -> if (review.active) UiCopy.ONBOARDING_CLICK else UiCopy.ONBOARDING_BACK_AGAIN
            OnboardingStep.LATEST -> if (review.active) null else UiCopy.ONBOARDING_BACK_AGAIN
            OnboardingStep.INTRO, OnboardingStep.ARROW, OnboardingStep.DONE -> null
        }

    val pulse: OnboardingPulse?
        get() = when (step) {
            OnboardingStep.MATE -> when {
                selected == null -> OnboardingPulse.ROOK
                missed -> OnboardingPulse.MATE_SQUARE
                else -> null
            }
            OnboardingStep.LATEST -> OnboardingPulse.LATEST.takeIf { review.active }
            OnboardingStep.ARROW -> OnboardingPulse.ARROW
            else -> null
        }

    /** The target dot that swells on the board (PV87): d8, after a miss. */
    val swellTarget: Square?
        get() = OperaGame.MATE_SQUARE.takeIf { pulse == OnboardingPulse.MATE_SQUARE }

    /**
     * Whether the board draws its check ring (PV87, owner: one thing draws attention at a time): only
     * while nothing else points, so for the moment of mate before the wheel tab comes, never beside the
     * tab, Latest or the arrow. Every other board keeps its ring.
     */
    val checkRingShows: Boolean get() = pulse == null && wheelTab == null

    /** Latest in the bar: in Review, while no hint takes its line. */
    val latestShows: Boolean get() = review.active && hint == null

    /**
     * The wheel tab beside the wheel, with what its arrow asks for (a turn back or forward, or a click);
     * null while it is away. It steps aside while Latest ripples (PV87: one thing at a time).
     */
    val wheelTab: Wheel?
        get() = when (step) {
            OnboardingStep.BACK -> Wheel.BACK
            OnboardingStep.LATEST -> if (review.active) null else Wheel.BACK
            OnboardingStep.FORWARD -> if (review.active) Wheel.FORWARD else Wheel.BACK
            OnboardingStep.CLICK -> if (review.active) Wheel.CLICK else Wheel.BACK
            else -> null
        }

    fun touch(touch: Touch): Onboarding {
        if (step != OnboardingStep.MATE) return this
        return when (touch) {
            is Touch.Tap -> tap(touch.square)
            // A drag of the rook drops it as a tap would; anything else dragged is a tap where it started.
            is Touch.Release -> if (touch.pressed == OperaGame.ROOK) copy(selected = OperaGame.ROOK).dropOn(touch.over) else tap(touch.pressed)
            is Touch.Lift, is Touch.Over, Touch.Cancel -> this
        }
    }

    private fun tap(square: Square): Onboarding = when {
        selected == null -> if (square == OperaGame.ROOK) copy(selected = square) else this
        square == OperaGame.ROOK -> copy(selected = null, missed = false)
        else -> dropOn(square)
    }

    private fun dropOn(square: Square?): Onboarding = when (square) {
        OperaGame.MATE_SQUARE -> Onboarding(OnboardingStep.INTRO)
        null, OperaGame.ROOK -> this
        else -> copy(missed = true)
    }

    fun introElapsed(): Onboarding = if (step == OnboardingStep.INTRO) copy(step = OnboardingStep.BACK) else this

    /**
     * A wheel press; null leaves it to LightOS. Before mate the board takes every turn and does
     * nothing with it, as a board does with nothing to review (N20); the click goes to LightOS.
     */
    fun wheel(key: Wheel): Onboarding? {
        if (step == OnboardingStep.MATE || step == OnboardingStep.INTRO) return if (key == Wheel.CLICK) null else this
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

    /** Only the wheel's click completes CLICK; the click or Latest completes LATEST. */
    private fun latestFrom(review: Review, clicked: Boolean): Onboarding = copy(
        review = review,
        step = when {
            step == OnboardingStep.CLICK && clicked -> OnboardingStep.LATEST
            step == OnboardingStep.LATEST -> OnboardingStep.ARROW
            else -> step
        },
    )

    /** The back arrow: at any step it skips the rest. */
    fun arrow(): Onboarding = copy(step = OnboardingStep.DONE)

    companion object {
        val LATEST_PLY: Int = OperaGame.game.ply

        /** Plies back before the hint asks to turn forward. */
        const val BACK_PLIES = 3

        /** From mate to the wheel tab sliding in. */
        const val INTRO_MS = 1_800L

        /**
         * Whether Chess opens on How to play at launch (PV82, PV88). Off: a later release turns it on
         * for new players after a check on the LP3, and adds what it needs to know who is new.
         */
        fun offeredAtLaunch(): Boolean = false
    }
}
