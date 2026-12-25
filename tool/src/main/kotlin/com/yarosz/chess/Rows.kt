package com.yarosz.chess

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row as HorizontalRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.designVerticalPxToSp
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.board.PieceVectors
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.board.StripLayout
import com.yarosz.chess.games.Facing
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Piece
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.san

/** The Menu pages' building blocks, shared by the Menu and the Play a friend pages. */
object Rows {
    /** A row's least height. */
    val HEIGHT = 48.dp

    /** A page row's padding above and below: a line set with it keeps the rows' rhythm (PV77). */
    val ROW_PADDING = 12.dp

    /** Home's space above its first row (LD1), from Light's mock-up: its list sits lower than a page's. */
    val HOME_TOP = 16.dp

    /** Home's `Heading` rows' padding above and below (LD1): Light's mock-up spaces them closer than 12 dp would. */
    val HOME_ROW_PADDING = 10.dp

    /**
     * Home's row padding for [rows] rows: LD1's 10 dp up to six; 7 dp for seven (beta on, with Play in
     * person and Beta feedback, PV98), so Home still fits one screen until the owner rules.
     */
    fun homeRowPadding(rows: Int) = if (rows <= 6) HOME_ROW_PADDING else HOME_ROW_PADDING_SEVEN

    val HOME_ROW_PADDING_SEVEN = 7.dp

    /** The Menu's section spacing: what sets the Pieces row apart from a board's actions (N17). */
    val GAP = 16.dp

    /** A drawn piece in the Pieces row (N19): the height of a row's `Copy` line. */
    val PIECE = 24.dp

    /** The pieces the Pieces row draws (N19): White's king, queen and knight, in that order. */
    val PREVIEW = listOf(Piece.WHITE_KING, Piece.WHITE_QUEEN, Piece.WHITE_KNIGHT)
}

/**
 * A Menu's rows from its data (N5, N17): plain lines for the rows without an entry, the Pieces row
 * with its set drawn (N19), a gap before a row that asks for one, and [onTap] for the others.
 */
@Composable
fun <A> MenuItems(items: List<MenuItem<A>>, onTap: (A) -> Unit) {
    for (item in items) {
        if (item.gap) Spacer(Modifier.height(Rows.GAP))
        val entry = item.entry
        val set = item.pieces
        when {
            entry == null -> MenuLine(item.text, item.lighten)
            set != null -> PiecesRow(item.text, set) { onTap(entry) }
            else -> MenuRow(item.text, item.lighten) { onTap(entry) }
        }
    }
}

/**
 * The Pieces row (P2, N17, N19): its text, then [set]'s white king, queen and knight at the text's
 * height, drawn from the board's own vectors, so a tap shows the change on the Menu itself. One
 * target, labelled with its text.
 */
@Composable
fun PiecesRow(label: String, set: PieceSet, onClick: () -> Unit) {
    HorizontalRow(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Rows.HEIGHT)
            .lightClickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightText(text = label, variant = LightTextVariant.Copy, maxLines = 1, modifier = Modifier.padding(end = 12.dp))
        for (piece in Rows.PREVIEW) {
            Image(rememberVectorPainter(PieceVectors.vector(set, piece)), contentDescription = null, modifier = Modifier.size(Rows.PIECE))
        }
    }
}

/**
 * A tappable row; [lighten] for one that does nothing now. [variant] is
 * `Copy` on pages, `Heading` on Home (LD1), the size of LightOS's own top-level lists.
 */
@Composable
fun MenuRow(label: String, lighten: Boolean = false, variant: LightTextVariant = LightTextVariant.Copy, vertical: Dp = Rows.ROW_PADDING, description: String = label, onClick: () -> Unit) {
    LightText(
        text = label,
        variant = variant,
        lighten = lighten,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Rows.HEIGHT)
            .lightClickable(onClickLabel = description, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 24.dp, vertical = vertical),
    )
}

/**
 * A page's text buttons in LightOS's bottom bar (LD2): light-sdk `LightBottomBar`'s geometry (4 grid
 * units tall; one button centred, two at its ends with 2 units of padding), its `Button` text, all
 * caps. Unlike the SDK's bar, a button that can't act now ([StripButton.enabled] false) shows
 * lightened, ignores taps and is disabled for TalkBack (W6).
 */
@Composable
fun ActionBar(buttons: List<StripButton>) {
    require(buttons.size in 1..2) { "the action bar holds one or two text buttons" }
    val padding = if (buttons.size > 1) ActionBarLayout.PADDING_UNITS.gridUnitsAsDp() else 0.dp
    HorizontalRow(
        Modifier.fillMaxWidth().height(ActionBarLayout.HEIGHT_UNITS.gridUnitsAsDp()).padding(horizontal = padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((i, button) in buttons.withIndex()) {
            val align = when {
                buttons.size == 1 -> Alignment.Center
                i == 0 -> Alignment.CenterStart
                else -> Alignment.CenterEnd
            }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = align) {
                LightText(
                    text = ActionBarLayout.label(button.label),
                    variant = LightTextVariant.Button,
                    lighten = !button.enabled,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxHeight()
                        .lightClickable(enabled = button.enabled, onClickLabel = button.description, role = Role.Button, onClick = button.onClick)
                        .semantics { contentDescription = button.description }
                        .wrapContentHeight(Alignment.CenterVertically),
                )
            }
        }
    }
}

/** [ActionBar]'s measures, light-sdk `LightBottomBar`'s own. */
object ActionBarLayout {
    const val HEIGHT_UNITS = 4f
    const val PADDING_UNITS = 2f

    /** LightOS's bar buttons are all caps (LD2); the copy stays in sentence case in `UiCopy`. */
    fun label(text: String): String = text.uppercase(java.util.Locale.ROOT)
}

/** A page's line of text. [onClick]: a line that also takes taps and looks no different (About's version line, PV76). */
@Composable
fun MenuLine(text: String, lighten: Boolean = false, vertical: Dp = 8.dp, onClick: (() -> Unit)? = null) {
    LightText(
        text = text,
        variant = LightTextVariant.Copy,
        lighten = lighten,
        modifier = Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.lightClickable(onClick = onClick) else Modifier)
            .padding(horizontal = 24.dp, vertical = vertical),
    )
}

/**
 * Play online's one-time pages (the notice, PV1 and PV49, and the Notifications page, PV52): the
 * page's `Copy` text at its usual size and margins, with lines set closer, so the whole notice fits
 * the LP3 above its OK without scrolling (owner, 2026-12-06; `OnlinePagesFitTest`).
 */
object NoticeLayout {
    /** LightOS `Copy`: 30 design px, as every page line ([StripLayout.COPY_DESIGN_PX]). */
    const val DESIGN_PX = StripLayout.COPY_DESIGN_PX

    /** 1.25 em between lines, LightOS's own for `Paragraph` and `Subheading`, where `Copy` has 1.5. */
    const val LINE_HEIGHT = 1.25f

    /** A page line's margins ([MenuLine]). */
    val PADDING_H: Dp = 24.dp
    val PADDING_V: Dp = 8.dp
}

/** A paragraph of a one-time page, in [NoticeLayout]. */
@Composable
fun NoticeLine(text: String, lighten: Boolean = false) {
    LightText(
        text = text,
        variant = LightTextVariant.Copy,
        lighten = lighten,
        lineHeight = (NoticeLayout.DESIGN_PX * NoticeLayout.LINE_HEIGHT).designVerticalPxToSp(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = NoticeLayout.PADDING_H, vertical = NoticeLayout.PADDING_V),
    )
}

/** One line of tappable options; the chosen one in the content colour, the others lightened. */
@Composable
fun MenuChoices(labels: List<String>, chosen: Int, onChoose: (Int) -> Unit) {
    HorizontalRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((i, label) in labels.withIndex()) {
            LightText(
                text = label,
                variant = LightTextVariant.Copy,
                lighten = i != chosen,
                underline = i == chosen,
                align = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Rows.HEIGHT)
                    .lightClickable(onClickLabel = label, role = Role.Button) { onChoose(i) }
                    .semantics {
                        contentDescription = label
                        selected = i == chosen
                    }
                    .padding(vertical = 12.dp),
            )
        }
    }
}

/**
 * The In-person Game's Facings (PV99), each its name over its lightened note, one target per Facing:
 * the chosen name marked as [MenuChoices] marks a choice. A choice changes only colour and underline,
 * so nothing moves under the finger.
 */
@Composable
fun FacingChoices(chosen: Facing, onChoose: (Facing) -> Unit) {
    for (facing in Facing.entries) {
        val name = UiCopy.facingName(facing)
        Column(
            Modifier
                .fillMaxWidth()
                .lightClickable(onClickLabel = name, role = Role.Button) { onChoose(facing) }
                .semantics {
                    contentDescription = name
                    selected = facing == chosen
                }
                .padding(horizontal = NoticeLayout.PADDING_H, vertical = FacingChoicesLayout.PADDING_V),
        ) {
            LightText(text = name, variant = LightTextVariant.Copy, lighten = facing != chosen, underline = facing == chosen)
            LightText(
                text = UiCopy.facingNote(facing),
                variant = LightTextVariant.Copy,
                lighten = true,
                lineHeight = (NoticeLayout.DESIGN_PX * NoticeLayout.LINE_HEIGHT).designVerticalPxToSp(),
            )
        }
    }
}

/** [FacingChoices]' measures: the name a `Copy` line, the note in [NoticeLayout]'s closer lines. */
object FacingChoicesLayout {
    /** Above and below each Facing: what lets the new-game page's Facings fit above Start game (`FacingPagesFitTest`). */
    val PADDING_V: Dp = 6.dp
}

/** The Moves page (F11): SAN in two columns, one row per Move number, scrolled by the wheel. */
@Composable
fun MoveList(game: Game) {
    if (game.moves.isEmpty()) {
        MenuLine(UiCopy.NO_MOVES, lighten = true)
        return
    }
    val rows = ArrayList<Triple<Int, String, String>>()
    for ((ply, move) in game.moves.withIndex()) {
        val position = game.positions[ply]
        val san = position.san(move)
        if (position.sideToMove == Side.WHITE || rows.isEmpty()) {
            rows += Triple(position.fullmoveNumber, if (position.sideToMove == Side.WHITE) san else "…", if (position.sideToMove == Side.WHITE) "" else san)
        } else {
            val last = rows.removeAt(rows.lastIndex)
            rows += last.copy(third = san)
        }
    }
    for ((number, white, black) in rows) {
        HorizontalRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
            LightText(text = UiCopy.moveNumber(number), variant = LightTextVariant.Copy, lighten = true, modifier = Modifier.width(56.dp))
            LightText(text = white, variant = LightTextVariant.Copy, modifier = Modifier.width(120.dp))
            LightText(text = black, variant = LightTextVariant.Copy, modifier = Modifier.width(120.dp))
        }
    }
}
