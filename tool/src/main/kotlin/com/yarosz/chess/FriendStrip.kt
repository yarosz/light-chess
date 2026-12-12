package com.yarosz.chess

import com.yarosz.chess.board.StripLayout
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.Contact
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.HaltReason
import com.yarosz.chess.correspondence.PendingSeat
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.correspondence.OpenTicket
import com.yarosz.chess.relay.InviteCodes
import com.yarosz.chess.relay.Major
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.san

/**
 * The Correspondence Game's strip buttons. There is no Game Hint, Takeback or Move now here: the
 * engine never touches a Correspondence Game (W10, contradiction 6).
 */
enum class FriendButton(val label: String, val description: String) {
    SEND(UiCopy.SEND, UiCopy.SEND_DESCRIPTION),
    UNDO(UiCopy.UNDO, UiCopy.UNDO_DESCRIPTION),
    RETRY(UiCopy.RETRY, UiCopy.RETRY_DESCRIPTION),
    ACCEPT_DRAW(UiCopy.ACCEPT, "Accept the draw"),
    DECLINE_DRAW(UiCopy.DECLINE, "Decline the draw"),
    CLAIM(UiCopy.CLAIM_WIN, UiCopy.CLAIM_WIN_DESCRIPTION),
    REMATCH(UiCopy.REMATCH, UiCopy.REMATCH_DESCRIPTION),
    ACCEPT_REMATCH(UiCopy.ACCEPT, "Accept the rematch"),
    DECLINE_REMATCH(UiCopy.DECLINE, "Decline the rematch"),
    CANCEL(UiCopy.CANCEL, UiCopy.CANCEL_DESCRIPTION),
    LATEST(UiCopy.LATEST, UiCopy.LATEST_DESCRIPTION),
}

/**
 * What a Correspondence Game's strip shows (W4), as pure data so `StripFitTest` checks every case:
 * one line each but for a Result (R4.16). The invite page's is [invite]. A board's top bar has the
 * back arrow at its left (N3); [menu] is whether the Menu mark sits at its right (N4, E1).
 */
data class FriendStrip(val status: String, val buttons: List<FriendButton>, val statusLines: Int = 1, val menu: Boolean = true) {
    companion object {
        /**
         * The strip for [game] at the Relay time [now] (the phone's estimate, V14). [chosen] is the Move
         * waiting for Send or Undo (F11); [sending] a request in flight; [notice] a few seconds' line.
         * [live] (G3, U2): the Relay reports both Seats here, so the plain "Your move · 2d" and "Their
         * move · 2d" read "Live · Your move" and "Live · Their move", without Time Left; every other
         * line keeps its place.
         */
        fun of(
            game: CorrespondenceGame,
            now: Long,
            chosen: Move? = null,
            sending: Boolean = false,
            notice: String? = null,
            reviewPly: Int? = null,
            live: Boolean = false,
            reach: Reach = Reach.ANSWERED,
        ): FriendStrip {
            val log = game.log
            // Review hides the Menu mark (N21): the Menu's actions (Resign, Offer draw) act on the live Game.
            if (reviewPly != null && log != null) return FriendStrip(UiCopy.review(reviewPly, log.game.ply), listOf(FriendButton.LATEST), menu = false)
            game.halt?.let { halt ->
                val status = when (halt.reason) {
                    HaltReason.OUT_OF_SYNC -> UiCopy.OUT_OF_SYNC
                    HaltReason.NEEDS_UPDATE -> UiCopy.UPDATE_CHESS
                    HaltReason.GONE -> UiCopy.GAME_DELETED
                    HaltReason.SEAT_LOST -> UiCopy.SEAT_LOST
                    HaltReason.CANCELLED -> UiCopy.GAME_CANCELLED
                }
                return FriendStrip(status, emptyList())
            }
            if (sending) return FriendStrip(UiCopy.SENDING, emptyList())
            if (game.unsent) return FriendStrip(UiCopy.savedOnBoard(reach), listOf(FriendButton.RETRY))
            if (notice != null) return FriendStrip(notice, emptyList())
            if (log == null) return invite(game, now)
            val position = log.game.position
            if (log.closed) {
                val rematch = log.rematch
                return when {
                    rematch == null -> FriendStrip(UiCopy.friendResult(log.game.result, game.seat.side), listOf(FriendButton.REMATCH), StripLayout.STATUS_MAX_LINES)
                    // PV96: a decline is an answer, said where the offer was made; that Game offers no other.
                    rematch.accepted == false && rematch.offeredBy == game.seat.side -> FriendStrip(UiCopy.REMATCH_DECLINED, emptyList())
                    rematch.accepted != null -> FriendStrip(UiCopy.friendResult(log.game.result, game.seat.side), emptyList(), StripLayout.STATUS_MAX_LINES)
                    rematch.offeredBy == game.seat.side -> FriendStrip(UiCopy.REMATCH_SENT, emptyList())
                    // N9: "Rematch? · Accept · Decline", and the Menu mark.
                    else -> FriendStrip(UiCopy.REMATCH_OFFERED, listOf(FriendButton.ACCEPT_REMATCH, FriendButton.DECLINE_REMATCH))
                }
            }
            // W4's SAN + Send + Undo, and the Menu for W2's "Send and offer draw" (Y7, N4); StripFitTest
            // holds it to one line.
            if (chosen != null) return FriendStrip(position.san(chosen), listOf(FriendButton.SEND, FriendButton.UNDO))
            val left = (game.deadline ?: now) - now
            // v2: the Relay ends the Game once the Deadline has passed, so no claim; a phone that can't
            // reach the Relay says so, never a loss of its own making.
            if (game.major != Major.V1 && left <= 0) return FriendStrip(if (reach != Reach.ANSWERED) UiCopy.unreachable(reach) else UiCopy.TIME_IS_UP, emptyList())
            return when {
                // N9: "Draw? · Accept · Decline", and the Menu mark.
                position.sideToMove == game.seat.side && log.game.openDrawOffer == game.seat.side.opponent ->
                    FriendStrip(UiCopy.DRAW_QUESTION, listOf(FriendButton.ACCEPT_DRAW, FriendButton.DECLINE_DRAW))
                position.sideToMove == game.seat.side -> FriendStrip(if (live) UiCopy.LIVE_YOUR_MOVE else UiCopy.yourMoveLeft(left), emptyList())
                left <= 0 -> FriendStrip(UiCopy.TIME_IS_UP, listOf(FriendButton.CLAIM))
                else -> FriendStrip(if (live) UiCopy.LIVE_THEIR_MOVE else UiCopy.theirMoveLeft(left), emptyList())
            }
        }

        /**
         * The invite page's status and buttons (W4, G2, LD3): "Expires in 48h" with Cancel and the Menu
         * mark; after one tap on Cancel ([confirming]), "Tap again to cancel" with Cancel and no mark; a
         * cancel the Relay hasn't confirmed, "Saved · will send" (by [reach], PV41) with Retry. The
         * status is a line in the page, the mark in its top bar and the button in LightOS's bottom bar.
         */
        fun invite(game: CorrespondenceGame, now: Long, confirming: Boolean = false, notice: String? = null, reach: Reach = Reach.ANSWERED): FriendStrip {
            val invite = game.invite
            return when {
                // A line of the page, not a title: ChessFax's form takes its second line.
                invite?.cancelling == true -> FriendStrip(UiCopy.saved(reach), listOf(FriendButton.RETRY), StripLayout.STATUS_MAX_LINES)
                notice != null -> FriendStrip(notice, emptyList())
                confirming -> FriendStrip(UiCopy.CANCEL_CONFIRM, listOf(FriendButton.CANCEL), menu = false)
                else -> FriendStrip(UiCopy.expiresIn((invite?.expiresAt ?: now) - now), listOf(FriendButton.CANCEL))
            }
        }
    }
}

/**
 * Find an opponent's row on Play online while it has a Ticket, or null (PV77): its state ("No
 * opponent found" once it expired, until Find an opponent shows it), and the asterisk while the
 * Ticket has Unseen News ([unseen], PV61): "Find an opponent* · Waiting".
 */
fun findRow(ticket: OpenTicket?, reach: Reach = Reach.ANSWERED, unseen: Set<String> = emptySet()): FriendRow? {
    val state = when {
        ticket == null -> return null
        ticket.expired -> UiCopy.NO_OPPONENT
        ticket.unsent -> UiCopy.saved(reach)
        else -> UiCopy.WAITING
    }
    val new = ticketUnseen(ticket, unseen)
    return FriendRow(
        UiCopy.friendRow(UiCopy.FIND_OPPONENT, state, new),
        unseen = new,
        description = UiCopy.friendRowDescription(UiCopy.FIND_OPPONENT, state, new),
    )
}

/** Find an opponent's asterisk (PV61): its Ticket's offer, not yet shown on the page, is in [unseen]. */
fun ticketUnseen(ticket: OpenTicket?, unseen: Set<String>): Boolean = NotificationData.TICKET in unseen && ticket?.newOffer != null

/** What Find an opponent's waiting page lists. */
sealed interface FindText {
    val text: String
}

/** A line nothing taps: [lighten] for its status and notes (DESIGN.md, LD3). */
data class FindLine(override val text: String, val lighten: Boolean = false) : FindText

/** The row that asks the question about the offered Switch to [days] again, spoken as [description]. */
data class FindRow(val days: Int, override val text: String, val description: String) : FindText

/** What a button in Find an opponent's bar does while its Ticket waits. */
enum class FindTap { RETRY, CANCEL, YES, NO }

/** A button in Find an opponent's bar: [label] in sentence case (the bar sets it in capitals) and its spoken [description]. */
data class FindButton(val action: FindTap, val label: String, val description: String = label)

/** Find an opponent's page while its Ticket waits, as pure data. */
sealed interface WaitingPage {
    val buttons: List<FindButton>

    /**
     * While the page asks about the offered Switch (PV61; owner, 2026-12-08), only the question, "Play
     * someone waiting at 1 day per move?", with "You are waiting at 3 days." lightened under it, and
     * YES and NO in the bar, spoken with the days. YES switches to [days], the days it shows.
     */
    data class Question(val days: Int, val text: String, val note: String, override val buttons: List<FindButton>) : WaitingPage

    /**
     * "Waiting for an opponent" (or "Saved · will send", PV41), then lightened its days per Move (or
     * "Switching to 1 day per move" while a Switch waits to send), "Expires in 7d", while a Switch is
     * offered the row "Someone is waiting at 1 day ›" that asks about it, and a refusal; CANCEL in the
     * bar, with RETRY while not sent.
     */
    data class Waiting(val lines: List<FindText>, override val buttons: List<FindButton>) : WaitingPage

    companion object {
        /** The question about the offered Switch while [asking] (`FriendViewModel.question` decides), else the waiting page. */
        fun of(ticket: OpenTicket, now: Long, reach: Reach = Reach.ANSWERED, error: String? = null, asking: Boolean = false): WaitingPage {
            val offer = ticket.switchDays
            offer?.takeIf { asking }?.let { other ->
                val own = ticket.daysPerMove
                return Question(
                    other,
                    UiCopy.playSomeoneWaiting(other),
                    UiCopy.youAreWaiting(own),
                    listOf(FindButton(FindTap.YES, UiCopy.YES, UiCopy.yesPlayAt(other)), FindButton(FindTap.NO, UiCopy.NO, UiCopy.noKeepWaitingAt(own))),
                )
            }
            val lines = buildList {
                add(FindLine(if (ticket.unsent) UiCopy.saved(reach) else UiCopy.WAITING_FOR_OPPONENT))
                add(FindLine(ticket.switchingTo?.takeUnless { ticket.cancelling }?.let(UiCopy::switchingTo) ?: UiCopy.daysRow(ticket.daysPerMove), lighten = true))
                ticket.expiresAt?.let { add(FindLine(UiCopy.ticketExpiresIn(it - now), lighten = true)) }
                offer?.let { add(FindRow(it, UiCopy.someoneWaiting(it), UiCopy.someoneWaitingDescription(it))) }
                error?.let { add(FindLine(it, lighten = true)) }
            }
            val buttons = listOfNotNull(
                FindButton(FindTap.RETRY, UiCopy.RETRY, UiCopy.RETRY_DESCRIPTION).takeIf { ticket.unsent },
                FindButton(FindTap.CANCEL, UiCopy.CANCEL).takeIf { !ticket.cancelling },
            )
            return Waiting(lines, buttons)
        }
    }
}

/**
 * One row of the Play a friend page (W6), and what a tap on it opens: the Game's board, its invite, a
 * Seat sent again, or with [menu] the Game's Menu, straight to Remove game for a Game the Relay
 * deleted (W13, PV101).
 */
data class FriendRow(
    val text: String,
    val gameId: String? = null,
    val seat: PendingSeat? = null,
    val invite: Boolean = false,
    val menu: Boolean = false,
    /** Its Game has Unseen News (PV62): the asterisk after its code. */
    val unseen: Boolean = false,
    /** This phone's waiting invite to this Contact: a tap opens its Sent page, with CANCEL (PV79). */
    val sentTo: String? = null,
    /** The spoken label: the asterisk read as "new", Time Left in words. */
    val description: String = text,
)

/**
 * The Play a friend page's rows (W6), in E7's order: the user's Move first, soonest Time Left first;
 * then their move; then invites (and Seats being taken); then finished Games still inside V10's
 * rematch window; then Stopped Games. A Game in [unseen] has an asterisk after its code (PV62).
 */
object FriendRows {
    fun of(
        games: List<CorrespondenceGame>,
        seats: List<PendingSeat>,
        now: Long,
        reach: Reach = Reach.ANSWERED,
        unseen: Set<String> = emptySet(),
    ): List<FriendRow> {
        val saved = UiCopy.saved(reach)
        fun left(game: CorrespondenceGame) = (game.deadline ?: now) - now
        val shown = games.filterNot { it.hidden }
        val stopped = shown.filter { it.stopped }
        val live = shown - stopped.toSet()
        val playing = live.filter { it.stage == Stage.ACTIVE }
        val yours = playing.filter { it.log?.game?.position?.sideToMove == it.seat.side }.sortedBy(::left)
        val theirs = (playing - yours.toSet()).sortedBy(::left)
        // PV96: a rematch of the user's is one row. Sent, it is its new Game's invite (CANCEL); saved
        // and not yet sent, it is the finished Game's "Saved" (RETRY on its board).
        val offers = live.mapNotNull { old -> ownRematch(old)?.let { it to old } }.toMap()
        val invites = live.filter { it.stage == Stage.WAITING && offers[it.gameId]?.unsent != true }
        val listed = invites.map { it.gameId }.toSet()
        val over = live.filter { it.stage == Stage.OVER && inRematchWindow(it, now) && ownRematch(it) !in listed }.sortedByDescending { it.closedAt ?: 0 }
        return buildList {
            fun row(label: String, state: String, game: CorrespondenceGame, invite: Boolean = false, menu: Boolean = false) =
                gameRow(label, state, game, game.gameId in unseen, invite, menu)
            for (g in yours + theirs) add(row(g.label, playingState(g, now, saved), g))
            for (g in invites) {
                val (label, state) = inviteText(g, now, saved)
                add(row(label, state, g, invite = g.invite?.code != null).copy(sentTo = g.contactId.takeIf { g.contactInvite != null }))
            }
            for (s in seats) {
                val label = s.code?.let(InviteCodes::display) ?: s.label
                val state = if (s.needsUpdate) UiCopy.UPDATE_CHESS else saved
                add(FriendRow(UiCopy.friendRow(label, state), seat = s, description = UiCopy.friendRowDescription(label, state)))
            }
            for (g in over) add(row(g.label, overState(g, saved), g))
            // A Game the Relay deleted or the Opponent cancelled, or an invite to a Contact whose Seat was lost: its Menu, with Remove game (PV101).
            for (g in stopped) {
                val dead = g.halt?.reason == HaltReason.GONE || g.halt?.reason == HaltReason.CANCELLED || g.halt?.reason == HaltReason.SEAT_LOST && g.contactInvite != null && g.stage == Stage.WAITING
                add(row(g.label, FriendStrip.of(g, now).status, g, menu = dead))
            }
        }
    }

    /** Home's "Play online*" (PV62): some row of the page has Unseen News, Find an opponent's included (PV61). */
    fun anyUnseen(games: List<CorrespondenceGame>, seats: List<PendingSeat>, ticket: OpenTicket?, now: Long, unseen: Set<String>, contacts: List<Contact> = emptyList()): Boolean =
        ticketUnseen(ticket, unseen) || FaxNumbers.unseen(contacts, now) || unseen.isNotEmpty() && of(games, seats, now, unseen = unseen).any { it.unseen }

    /** The new Game of [game]'s rematch offer of the user's that is unanswered or still to send, or null. */
    private fun ownRematch(game: CorrespondenceGame): String? {
        if (game.stage != Stage.OVER) return null
        game.pending?.rematch?.let { return it.gameId }
        return game.log?.rematch?.takeIf { it.offeredBy == game.seat.side && it.accepted == null }?.ref?.gameId
    }

    /** V10: a Game that is over stays on the page while a rematch can still come. */
    fun inRematchWindow(game: CorrespondenceGame, now: Long): Boolean {
        val rematch = game.log?.rematch
        return when {
            rematch != null -> rematch.accepted == null
            else -> now < (game.closedAt ?: 0) + Correspondence.REMATCH_WINDOW_MS
        }
    }

    private fun playingState(game: CorrespondenceGame, now: Long, saved: String): String {
        val log = game.log ?: return ""
        val left = (game.deadline ?: now) - now
        return when {
            game.unsent -> saved
            game.major != Major.V1 && left <= 0 -> UiCopy.TIME_IS_UP
            log.game.position.sideToMove == game.seat.side ->
                if (log.game.openDrawOffer == game.seat.side.opponent) UiCopy.DRAW_OFFERED else UiCopy.yourMoveLeft(left)
            left <= 0 -> UiCopy.TIME_IS_UP
            else -> UiCopy.theirMoveLeft(left)
        }
    }

    private fun gameRow(label: String, state: String, game: CorrespondenceGame, unseen: Boolean, invite: Boolean, menu: Boolean) = FriendRow(
        UiCopy.friendRow(label, state, unseen), game.gameId, invite = invite, menu = menu, unseen = unseen,
        description = UiCopy.friendRowDescription(label, state, unseen),
    )

    /** An invite's row, as its code (or a rematch's name) and its state. */
    private fun inviteText(game: CorrespondenceGame, now: Long, saved: String): Pair<String, String> {
        val invite = game.invite
        val code = invite?.code
        return when {
            game.contactInvite != null -> UiCopy.inviteTo(game.label) to if (invite?.cancelling == true) saved else UiCopy.expiresIn((invite?.expiresAt ?: now) - now)
            code == null -> game.label to UiCopy.REMATCH_SENT
            invite.cancelling -> InviteCodes.display(code) to saved
            else -> InviteCodes.display(code) to UiCopy.expiresIn(invite.expiresAt - now)
        }
    }

    private fun overState(game: CorrespondenceGame, saved: String): String {
        val log = game.log ?: return ""
        val rematch = log.rematch
        return when {
            game.unsent -> saved
            rematch != null && rematch.accepted == null ->
                if (rematch.offeredBy == game.seat.side) UiCopy.REMATCH_SENT else UiCopy.REMATCH_OFFERED
            else -> UiCopy.resultWord(log.game.result, game.seat.side)
        }
    }
}
