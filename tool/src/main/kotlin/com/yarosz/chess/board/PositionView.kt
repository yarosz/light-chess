package com.yarosz.chess.board

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Piece
import com.yarosz.chess.rules.PieceType
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.Square

/** 8 × 39 dp: 117 px squares on the LP3 (R1.8). */
val POSITION_VIEW_SIZE: Dp = 312.dp

private fun gray(level: Int, alpha: Float = 1f) = Color(Shades.argb(level, alpha))

/**
 * A Move to animate as it lands, over [ms]: the piece on [move]'s destination slides in from its
 * origin (for castling, the king; the rook jumps). A new [id] starts the slide again. Puzzles slide
 * in [MS] (A5), Games against the computer in [ENGINE_MS] (F11): the opponent's Moves, and the
 * user's own made by tap-tap (Z1). [takesBack]: a wrong Move going home (PD1), so [move] runs from where
 * it stood to where it came from.
 */
data class Motion(val move: Move, val id: Int, override val ms: Int = MS, val takesBack: Boolean = false) : Slide {
    override val travels: List<Travel> = listOf(Travel(move.from, move.to))
    override val easing: Easing get() = LinearOutSlowInEasing

    companion object {
        const val MS = 250
        const val ENGINE_MS = 200
    }
}

/**
 * How far [motion]'s pieces have slid on this frame, from 0 (on their from squares) to 1 (landed). [value]
 * belongs to [playing], the Slide that last started: a newer one starts only once its
 * effect runs, after the frame that first draws it, so that frame draws it at its start. Before, it
 * drew the last slide's 1: the landed Position for one frame, then the slide.
 */
internal fun slideProgress(motion: Slide?, playing: Slide?, value: Float): Float =
    if (motion != null && playing != motion) 0f else value

/**
 * How the last Move is marked (A5, PV43): [PLAYED], the last-move shade and four corner marks; [UNSENT],
 * a Move of the user's in a Correspondence Game that the Relay hasn't stored yet (chosen, being sent,
 * or a Pending Entry), the corner marks alone over the squares' own shades.
 */
enum class LastMoveMark { PLAYED, UNSENT }

/**
 * Draws [position] in [pieceSet] (P1, P2), the promotion picker included, and reports touches as
 * [Touch]es (R1.6, R1.7).
 * [bottom] is the Side whose first rank is at the bottom. [input] carries the selection, targets,
 * drag and promotion picker; null draws the Position alone (Review, or while input is locked), and
 * touches still arrive as [Touch.Tap]s. [lastMove] gets the last-move shade and corner marks (A5), or the
 * corner marks alone when [lastMoveMark] is [LastMoveMark.UNSENT] (PV43).
 * [hint] gets a ring on the piece to move (the Puzzle Hint, A6, or the Game Hint, B5), and [hintTarget]
 * a target mark on the Game Hint's destination; [motion] slides the pieces that just
 * moved, or that Review steps over (PV105), above the others; it has no default, so every board says.
 * How to play passes [checkRing] false at every step (PV95), and [swellTarget], the
 * selected piece's one target drawn (PV90): its dot swells, or for a capture the piece to take swells,
 * with no ring.
 */
@Composable
fun PositionView(
    position: Position,
    lastMove: Move?,
    input: MoveInput?,
    bottom: Side,
    onTouch: (Touch) -> Unit,
    modifier: Modifier = Modifier,
    description: String,
    motion: Slide?,
    lastMoveMark: LastMoveMark = LastMoveMark.PLAYED,
    hint: Square? = null,
    hintTarget: Square? = null,
    pieceSet: PieceSet = PieceSet.DEFAULT,
    checkRing: Boolean = true,
    swellTarget: Square? = null,
) {
    val beat = if (swellTarget == null) null else rememberBeat()
    val slide = remember { Animatable(1f) }
    var playing by remember { mutableStateOf<Slide?>(null) }
    LaunchedEffect(motion) {
        if (motion == null) {
            playing = null
            slide.snapTo(1f)
        } else {
            slide.snapTo(0f)
            playing = motion
            slide.animateTo(1f, tween(motion.ms, easing = motion.easing))
        }
    }
    val painters = Piece.entries.map { rememberVectorPainter(PieceVectors.vector(pieceSet, it)) }
    val measurer = rememberTextMeasurer()
    var finger by remember { mutableStateOf<Offset?>(null) }
    val touch by rememberUpdatedState(onTouch)

    Canvas(
        modifier
            .size(POSITION_VIEW_SIZE)
            .semantics { contentDescription = description }
            .pointerInput(bottom) {
                fun squareAt(p: Offset): Square? {
                    val cell = size.width / 8f
                    val col = (p.x / cell).toInt()
                    val row = (p.y / cell).toInt()
                    if (p.x < 0 || p.y < 0 || col !in 0..7 || row !in 0..7) return null
                    return squareOf(col, row, bottom)
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val pressed = squareAt(down.position)
                    down.consume()
                    var dragging = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null) {
                            if (dragging) touch(Touch.Cancel)
                            break
                        }
                        if (!change.pressed) {
                            change.consume()
                            if (pressed != null) {
                                touch(if (dragging) Touch.Release(pressed, squareAt(change.position)) else Touch.Tap(pressed))
                            }
                            break
                        }
                        if (!dragging && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            dragging = true
                            if (pressed != null) touch(Touch.Lift(pressed))
                        }
                        if (dragging) {
                            finger = change.position
                            touch(Touch.Over(squareAt(change.position)))
                        }
                        change.consume()
                    }
                    finger = null
                }
            }
    ) {
        val cell = size.width / 8f
        val progress = slideProgress(motion, playing, slide.value)
        // The check ring waits for the Move that gives check to land.
        val checked = checkedKing(position)?.takeIf { checkRing && (motion == null || progress >= 1f) }
        drawSquares(lastMove, lastMoveMark, bottom, cell, measurer, markedSquares(position, lastMove, input, checked, hint, hintTarget))
        checked?.let { king ->
            drawCircle(
                gray(Shades.MARKER), radius = cell * Marks.CHECK_RING_RADIUS, center = centerOf(king, bottom, cell),
                style = Stroke(cell * Marks.CHECK_RING_STROKE),
            )
        }
        input?.selected?.let { square ->
            val inset = cell * Marks.SELECTION_BORDER / 2
            drawRect(
                gray(Shades.MARKER), topLeft = topLeftOf(square, bottom, cell) + Offset(inset, inset),
                size = Size(cell - 2 * inset, cell - 2 * inset), style = Stroke(cell * Marks.SELECTION_BORDER),
            )
        }
        val lifted = input?.dragFrom
        val travels = motion?.travels?.takeIf { progress < 1f }.orEmpty()
        for ((square, piece) in position.pieces) {
            if (square == lifted || travels.any { it.to == square }) continue
            val at = topLeftOf(square, bottom, cell)
            if (square == swellTarget && beat != null) {
                scale(Swell.scale(beat.value, Swell.PIECE), pivot = centerOf(square, bottom, cell)) {
                    drawPiece(painters[piece.ordinal], at, cell)
                }
            } else {
                drawPiece(painters[piece.ordinal], at, cell)
            }
        }
        // Drawn last, so they pass over the pieces on their way.
        for (travel in travels) {
            val piece = position.pieceAt(travel.to)?.takeIf { travel.to != lifted } ?: continue
            val from = topLeftOf(travel.from, bottom, cell)
            drawPiece(painters[piece.ordinal], from + (topLeftOf(travel.to, bottom, cell) - from) * progress, cell)
        }
        hint?.let { square ->
            drawCircle(
                gray(Shades.MARKER), radius = cell * Marks.HINT_RING_RADIUS, center = centerOf(square, bottom, cell),
                style = Stroke(cell * Marks.HINT_RING_STROKE),
            )
        }
        hintTarget?.let { target ->
            val center = centerOf(target, bottom, cell)
            if (position.pieceAt(target) != null) {
                drawCircle(
                    gray(Shades.MARKER), radius = cell * Marks.CAPTURE_RING_RADIUS, center = center,
                    style = Stroke(cell * Marks.CAPTURE_RING_STROKE),
                )
            } else {
                drawCircle(gray(Shades.MARKER), radius = cell * Marks.DOT_RADIUS, center = center)
            }
        }
        if (input != null) {
            val captures = input.captures
            for (target in swellTarget?.let { setOf(it) } ?: input.targets) {
                val center = centerOf(target, bottom, cell)
                if (target in captures) {
                    // The guided capture has no ring: the piece to take swells itself (PV87, PV90).
                    if (target != swellTarget) drawCircle(
                        gray(Shades.MARKER), radius = cell * Marks.CAPTURE_RING_RADIUS, center = center,
                        style = Stroke(cell * Marks.CAPTURE_RING_STROKE),
                    )
                } else {
                    val dot = if (target == swellTarget && beat != null) Swell.scale(beat.value, Swell.DOT) else 1f
                    drawCircle(gray(Shades.MARKER), radius = cell * Marks.DOT_RADIUS * dot, center = center)
                }
            }
            input.dragOver?.takeIf { lifted != null }?.let { over ->
                val inset = cell * Marks.DRAG_OUTLINE / 2
                drawRect(
                    gray(Shades.MARKER), topLeft = topLeftOf(over, bottom, cell) + Offset(inset, inset),
                    size = Size(cell - 2 * inset, cell - 2 * inset), style = Stroke(cell * Marks.DRAG_OUTLINE),
                )
            }
            val at = finger
            val piece = lifted?.let { position.pieceAt(it) }
            if (at != null && piece != null) {
                // One square above the finger, so the finger doesn't hide it (R1.6).
                val top = (at.y - cell * 1.5f).coerceAtLeast(0f)
                drawPiece(painters[piece.ordinal], Offset(at.x - cell / 2, top), cell)
            }
            input.promotion?.let { drawPicker(it, painters, bottom, cell) }
        }
    }
}

/** The square at screen cell ([col], [row]) from the top left, with [bottom]'s first rank at the bottom. */
fun squareOf(col: Int, row: Int, bottom: Side): Square =
    if (bottom == Side.WHITE) Square.of(col, 7 - row) else Square.of(7 - col, row)

private fun topLeftOf(square: Square, bottom: Side, cell: Float): Offset {
    val col = if (bottom == Side.WHITE) square.file else 7 - square.file
    val row = if (bottom == Side.WHITE) 7 - square.rank else square.rank
    return Offset(col * cell, row * cell)
}

private fun centerOf(square: Square, bottom: Side, cell: Float) = topLeftOf(square, bottom, cell) + Offset(cell / 2, cell / 2)

private fun checkedKing(position: Position): Square? {
    if (!position.inCheck) return null
    val king = Piece.of(position.sideToMove, PieceType.KING)
    return position.pieces.firstOrNull { it.second == king }?.first
}

/**
 * The squares whose mark crosses the coordinate drawn in their corner, so it is left out (K1): the last
 * Move's corner marks (A5), the selection border, the drag outline, the check ring, the ring on the
 * piece to move (Puzzle Hint or Game Hint), and the capture rings: every capture target, and the Game
 * Hint's destination ([hintTarget]) when a piece stands there. Target dots stay in the middle of their
 * square and leave the coordinate. A new mark drawn by [PositionView] that reaches a square's edge
 * belongs here too.
 */
internal fun markedSquares(
    position: Position,
    lastMove: Move?,
    input: MoveInput?,
    checkedKing: Square?,
    hint: Square?,
    hintTarget: Square?,
): Set<Square> = buildSet {
    lastMove?.let { add(it.from); add(it.to) }
    input?.selected?.let(::add)
    input?.dragOver?.takeIf { input.dragFrom != null }?.let(::add)
    input?.let { addAll(it.captures) }
    hintTarget?.takeIf { position.pieceAt(it) != null }?.let(::add)
    listOfNotNull(checkedKing, hint).forEach(::add)
}

private fun DrawScope.drawSquares(lastMove: Move?, mark: LastMoveMark, bottom: Side, cell: Float, measurer: TextMeasurer, quiet: Set<Square>) {
    val marked = lastMove?.let { setOf(it.from, it.to) } ?: emptySet()
    for (row in 0 until 8) for (col in 0 until 8) {
        val square = squareOf(col, row, bottom)
        val topLeft = Offset(col * cell, row * cell)
        val shade = when {
            square in marked && mark == LastMoveMark.PLAYED -> Shades.LAST_MOVE
            square.isLight -> Shades.LIGHT_SQUARE
            else -> Shades.DARK_SQUARE
        }
        drawRect(gray(shade), topLeft = topLeft, size = Size(cell, cell))
        if (square in marked) drawCorners(topLeft, cell)

        // Coordinates inside the edge squares (R1.7): ranks top-left of the left column, files
        // bottom-right of the bottom row; none on a square with a mark (K1).
        if (square in quiet) continue
        val textColor = gray(if (square.isLight) Shades.COORDINATE_ON_LIGHT else Shades.COORDINATE_ON_DARK)
        val style = TextStyle(color = textColor, fontSize = (cell * Marks.COORDINATE_SIZE).toSp(), fontWeight = FontWeight.Medium)
        val inset = cell * Marks.COORDINATE_INSET
        if (col == 0) {
            drawText(measurer, "${square.rank + 1}", topLeft = topLeft + Offset(inset, 0f), style = style)
        }
        if (row == 7) {
            val label = measurer.measure("${'a' + square.file}", style)
            drawText(
                label,
                topLeft = topLeft + Offset(cell - inset - label.size.width, cell - label.size.height.toFloat()),
            )
        }
    }
}

/** Four L-shaped corner marks inside a last-move square (A5), alone on an unsent Move's (PV43). */
private fun DrawScope.drawCorners(topLeft: Offset, cell: Float) {
    val w = cell * Marks.CORNER_STROKE
    val l = cell * Marks.CORNER_LENGTH
    val color = gray(Shades.MARKER)
    for ((x, y) in listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)) {
        val cx = topLeft.x + x * (cell - w)
        val cy = topLeft.y + y * (cell - l)
        drawRect(color, topLeft = Offset(cx, cy), size = Size(w, l))
        val hx = topLeft.x + x * (cell - l)
        val hy = topLeft.y + y * (cell - w)
        drawRect(color, topLeft = Offset(hx, hy), size = Size(l, w))
    }
}

private fun DrawScope.drawPiece(painter: VectorPainter, topLeft: Offset, cell: Float) {
    val inset = cell * Marks.PIECE_INSET
    translate(topLeft.x + inset, topLeft.y + inset) {
        with(painter) { draw(Size(cell - 2 * inset, cell - 2 * inset)) }
    }
}

/** The four-piece promotion picker over the promotion file, the rest of the board dimmed (R1.6). */
private fun DrawScope.drawPicker(choice: MoveInput.PromotionChoice, painters: List<VectorPainter>, bottom: Side, cell: Float) {
    drawRect(gray(Shades.MARKER, Shades.DIM_ALPHA), size = size)
    choice.squares.forEachIndexed { i, square ->
        val topLeft = topLeftOf(square, bottom, cell)
        drawRect(gray(Shades.PICKER), topLeft = topLeft, size = Size(cell, cell))
        drawRect(gray(Shades.MARKER), topLeft = topLeft, size = Size(cell, cell), style = Stroke(cell * Marks.DRAG_OUTLINE))
        val piece = Piece.of(choice.side, PieceType.PROMOTIONS[i])
        drawPiece(painters[piece.ordinal], topLeft, cell)
    }
}
