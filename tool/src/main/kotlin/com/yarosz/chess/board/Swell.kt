package com.yarosz.chess.board

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter

/**
 * PV87 (owner): How to play rings nothing to call attention. The thing itself swells and back, one
 * beat every [MS] each way, while it is asked for: the back arrow to [ARROW] (the owner's mock, about
 * 1.3), a target dot to [DOT] (a small mark, which at 1.15 hardly reads; 0.24 of the square across), a
 * piece to take to [PIECE] (PV90: a piece fills its square, so a little reads).
 */
object Swell {
    const val ARROW = 1.3f
    const val DOT = 1.5f
    const val PIECE = 1.2f

    /** How to play's Menu mark (PV94): three small squares, so as much as the arrow. */
    const val MENU = 1.3f

    /** One way of a beat. */
    const val MS = 600

    /** A scale at [beat] (0 to 1): its own size, swelling to [ratio]. */
    fun scale(beat: Float, ratio: Float): Float = 1f + (ratio - 1f) * beat
}

/** A beat, 0 to 1 and back over [Swell.MS]. Composed only while something swells, so a still screen draws no frames. */
@Composable
fun rememberBeat(): State<Float> =
    rememberInfiniteTransition(label = "beat").animateFloat(
        0f, 1f, infiniteRepeatable(tween(Swell.MS), RepeatMode.Reverse), label = "beat",
    )

/** [inner] tinted [tint], scaled about its centre to [Swell.ARROW] on [beat]: LightOS's back arrow, swelling (PV87). */
class SwellPainter(private val inner: Painter, private val tint: Color, private val beat: State<Float>) : Painter() {
    override val intrinsicSize: Size get() = inner.intrinsicSize

    override fun DrawScope.onDraw() {
        scale(Swell.scale(beat.value, Swell.ARROW)) {
            with(inner) { draw(size, colorFilter = ColorFilter.tint(tint)) }
        }
    }
}
