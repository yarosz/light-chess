package com.yarosz.chess

import com.yarosz.chess.correspondence.Contact
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.Origin
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.correspondence.ExchangeAsk
import com.yarosz.chess.correspondence.HaltReason
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * "Exchange fax numbers?" (PV70; owner, 2026-12-08): the question on a finished Game, as pure data for
 * `FaxNumbersTest`. [ASK] on the phone that asks first, [ANSWER] on the phone the other Seat asked.
 */
enum class ExchangeQuestion { ASK, ANSWER }

/** The question page's heading and its lightened notes. */
data class ExchangePage(val heading: String, val notes: List<String>)

object Exchange {
    /**
     * Whether leaving [game]'s finished board by its back arrow asks, once ever for its chain (owner,
     * 2026-12-08): a Game Find an opponent paired, whose player may still offer, in a chain that hasn't
     * asked ([asked]) or been answered from the Menu. Home, or the phone's own keys, leave without it;
     * the Game's Menu row asks while the other phone still reads the Game.
     */
    fun asksOnLeaving(game: CorrespondenceGame, playAgain: PlayAgain?, asked: ExchangeAsk?): Boolean =
        game.origin == Origin.MATCHED && game.stage == Stage.OVER && playAgain == PlayAgain.CAN_OFFER && (asked ?: ExchangeAsk.NONE) == ExchangeAsk.NONE

    /** Whether opening [game]'s board answers the other Seat's ask: once per chain, the first time one of its Games is open after they asked. */
    fun asksOnOpening(game: CorrespondenceGame, playAgain: PlayAgain?, asked: ExchangeAsk?): Boolean =
        game.stage == Stage.OVER && playAgain == PlayAgain.THEY_OFFERED && asked != ExchangeAsk.THEY_ASKED

    /** The question [playAgain] asks: an answer once the other Seat asked. */
    fun question(playAgain: PlayAgain?): ExchangeQuestion = if (playAgain == PlayAgain.THEY_OFFERED) ExchangeQuestion.ANSWER else ExchangeQuestion.ASK

    /** The question's page; after a refused YES, [refused] says why in the privacy line's place (nothing was sent), so the page still fits above YES and NO. */
    fun page(label: String, question: ExchangeQuestion, refused: String? = null) = ExchangePage(
        UiCopy.exchangeQuestion(label),
        listOf(if (question == ExchangeQuestion.ASK) UiCopy.exchangeAskNote(label) else UiCopy.exchangeAnswerNote(label), refused ?: UiCopy.EXCHANGE_PRIVACY),
    )

    /**
     * The Game's Menu's top row once it is over: "Exchange fax numbers" while the player may ask or answer,
     * "Waiting for 6RSV to say yes" (lightened) after their yes; none once the numbers are exchanged or
     * when the Game can't exchange (a Contact Invite's chain, a code Game's rematch, a stopped Game, a
     * first ask past the rematch window, when the other phone no longer reads the Game, or any ask or
     * answer past the chain's exchange deadline, after which the wait shows until its grace ends).
     */
    fun menuItem(game: CorrespondenceGame, playAgain: PlayAgain?): MenuItem<FriendMenuEntry>? {
        if (game.stage != Stage.OVER || game.halt != null) return null
        return when (playAgain) {
            PlayAgain.CAN_OFFER, PlayAgain.THEY_OFFERED -> MenuItem(UiCopy.EXCHANGE_FAX_NUMBERS, FriendMenuEntry.EXCHANGE)
            PlayAgain.OFFERED -> MenuItem(UiCopy.waitingToSayYes(game.label), lighten = true)
            else -> null
        }
    }
}

/** What a Fax numbers row opens: a Contact's page, or its invite to this phone. */
enum class FaxTap { CONTACT, INCOMING, SENT }

/** A row of Play online or of the Fax numbers page for [contactId]. */
data class FaxRow(val text: String, val contactId: String, val tap: FaxTap, val unseen: Boolean = false, val description: String = text)

/** The rows of one Contact's page that act. */
enum class ContactEntry { INVITE, SENT, INCOMING, RENAME, FORGET }

/**
 * Fax numbers (PV70; owner, 2026-12-08): Play online's rows and the pages of the list and one Contact,
 * as pure data for `FaxNumbersTest`. A Contact's own invite to this phone, unless its player said no
 * or it expired, is its incoming invite.
 */
object FaxNumbers {
    private val DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd")

    /** The Contacts this phone's waiting or unsent invites are to: what turning beta off cancels (PV79). */
    fun withdrawnBy(contacts: List<Contact>, games: List<CorrespondenceGame>): List<String> =
        contacts.filter { c -> c.opening != null || games.any { it.contactId == c.id && it.contactInvite != null && it.stage == Stage.WAITING && it.invite?.cancelling != true && it.halt?.reason != HaltReason.SEAT_LOST } }
            .map { it.name }

    /** [contact]'s invite to this phone while it can still be answered. */
    fun incoming(contact: Contact, now: Long) = contact.invitesYou?.takeIf { it.expiresAt > now }

    /** Fax numbers has Unseen News, FAX #'s asterisk: a new Contact, or an invite of this phone's that lapsed unseen. */
    fun listUnseen(contacts: List<Contact>): Boolean = contacts.any { !it.listed || it.unanswered }

    /**
     * Play online's rows for this phone's invites still being sent ("Invite to Ben · Saved · will
     * send"); once the Relay has it, the waiting Game is the row ([FriendRows]). Each opens the Sent page.
     */
    fun openingRows(contacts: List<Contact>, reach: Reach): List<FaxRow> = contacts.filter { it.opening != null }.map { c ->
        val label = UiCopy.inviteTo(c.name)
        val state = if (c.opening?.needsUpdate == true) UiCopy.UPDATE_CHESS else UiCopy.saved(reach)
        FaxRow(UiCopy.friendRow(label, state), c.id, FaxTap.SENT, description = UiCopy.friendRowDescription(label, state))
    }

    /** Play online's rows for the invites Contacts sent this phone: "Mira* · Invites you · 47h". */
    fun incomingRows(contacts: List<Contact>, now: Long): List<FaxRow> = contacts.mapNotNull { c ->
        incoming(c, now)?.let { invite ->
            val state = UiCopy.invitesYou(invite.expiresAt - now)
            FaxRow(UiCopy.friendRow(c.name, state, c.news), c.id, FaxTap.INCOMING, c.news, UiCopy.friendRowDescription(c.name, state, c.news))
        }
    }

    /** Home's "Play online*" and Play online's asterisks: something new about Contacts. */
    fun unseen(contacts: List<Contact>, now: Long): Boolean =
        listUnseen(contacts) || incomingRows(contacts, now).any { it.unseen }

    /**
     * The Fax numbers page: one row per Contact by name, "Ben · Expires in 47h" while this phone's invite
     * waits (the Games list's words), "Mira · Invites you · 47h" while theirs does.
     */
    fun list(contacts: List<Contact>, games: List<CorrespondenceGame>, now: Long, reach: Reach = Reach.ANSWERED): List<FaxRow> = contacts.map { c ->
        val state = sentState(c, games, now, reach)
        val invite = incoming(c, now)
        val unseen = !c.listed || c.unanswered || c.news
        when {
            state != null -> FaxRow(UiCopy.friendRow(c.name, state, unseen), c.id, FaxTap.CONTACT, unseen, UiCopy.friendRowDescription(c.name, state, unseen))
            invite != null -> UiCopy.invitesYou(invite.expiresAt - now).let { s ->
                FaxRow(UiCopy.friendRow(c.name, s, unseen), c.id, FaxTap.INCOMING, unseen, UiCopy.friendRowDescription(c.name, s, unseen))
            }
            else -> FaxRow(UiCopy.corner(c.name, unseen), c.id, FaxTap.CONTACT, unseen, UiCopy.cornerDescription(c.name, unseen))
        }
    }

    /** This phone's invite to [contact]: its waiting Game, at [contact]'s current id(n). */
    fun invitation(contact: Contact, games: List<CorrespondenceGame>): CorrespondenceGame? =
        games.firstOrNull { it.contactId == contact.id && it.contactInvite == contact.inviteId && it.stage == Stage.WAITING }

    /** "Expires in 47h" while this phone's invite to [contact] waits, "Saved · will send" while its open does; null with none. */
    private fun sentState(contact: Contact, games: List<CorrespondenceGame>, now: Long, reach: Reach): String? {
        if (contact.opening != null) return UiCopy.saved(reach)
        val invite = invitation(contact, games)?.invite ?: return null
        return if (invite.cancelling) UiCopy.saved(reach) else UiCopy.expiresIn(invite.expiresAt - now)
    }

    /**
     * One Contact's page: a lightened "Anna didn't answer" after a lapsed invite ([unanswered]: what the
     * page found on showing, so it stays while the page does), then Invite to a game (or the invite that
     * waits, either way; or, after a no to theirs, the lightened "Mira's invite ends in 47h", since no
     * invite can go until it does), Rename, Forget Anna (a second tap, in place, with its note), and
     * "First played 2026.12.08".
     */
    fun contactPage(
        contact: Contact,
        games: List<CorrespondenceGame>,
        now: Long,
        confirmingForget: Boolean,
        reach: Reach = Reach.ANSWERED,
        zone: ZoneId = ZoneId.systemDefault(),
        unanswered: Boolean = contact.unanswered,
    ): List<MenuItem<ContactEntry>> = buildList {
        val sent = sentState(contact, games, now, reach)
        val invite = incoming(contact, now)
        val declined = contact.incoming?.takeIf { invite == null && it.expiresAt > now }
        if (unanswered && sent == null) add(MenuItem(UiCopy.didntAnswer(contact.name), lighten = true))
        add(
            when {
                sent != null -> MenuItem(UiCopy.friendRow(UiCopy.INVITE_SENT, sent), ContactEntry.SENT)
                invite != null -> MenuItem(UiCopy.invitesYou(invite.expiresAt - now), ContactEntry.INCOMING)
                declined != null -> MenuItem(UiCopy.inviteEnds(contact.name, declined.expiresAt - now), lighten = true)
                else -> MenuItem(UiCopy.INVITE_TO_GAME, ContactEntry.INVITE)
            },
        )
        add(MenuItem(UiCopy.RENAME, ContactEntry.RENAME))
        add(MenuItem(if (confirmingForget) UiCopy.FORGET_CONFIRM else UiCopy.forgetContact(contact.name), ContactEntry.FORGET))
        if (confirmingForget) add(MenuItem(UiCopy.forgetNote(contact.name), lighten = true))
        if (contact.madeAt > 0) add(MenuItem(UiCopy.firstPlayed(DATE.format(Instant.ofEpochMilli(contact.madeAt).atZone(zone))), lighten = true, gap = true))
    }

    /**
     * The Sent page's lines: "Waiting for Anna" and "Expires in 48h" (or "Saved · will send"), or "Anna
     * didn't answer" once it lapsed. Taken, it says "Waiting for Anna" until the board
     * opens. [cancellable]: CANCEL shows. [waits]: the invite is still open, so the page reads it.
     */
    data class Sent(val lines: List<String>, val cancellable: Boolean, val waits: Boolean)

    fun sent(contact: Contact, games: List<CorrespondenceGame>, now: Long, reach: Reach = Reach.ANSWERED): Sent {
        val waiting = invitation(contact, games)
        val expiresAt = waiting?.invite?.expiresAt
        val name = UiCopy.waitingFor(contact.name)
        return when {
            contact.opening != null -> Sent(listOf(name, UiCopy.saved(reach)), cancellable = true, waits = true)
            waiting?.invite?.cancelling == true -> Sent(listOf(name, UiCopy.saved(reach)), cancellable = false, waits = false)
            expiresAt != null && expiresAt > now -> Sent(listOf(name, UiCopy.expiresIn(expiresAt - now)), cancellable = true, waits = true)
            // Past its expiry, until a read drops it; the read still catches a yes that came just in time.
            expiresAt != null -> Sent(listOf(UiCopy.didntAnswer(contact.name)), cancellable = false, waits = true)
            contact.unanswered -> Sent(listOf(UiCopy.didntAnswer(contact.name)), cancellable = false, waits = false)
            else -> Sent(listOf(name), cancellable = false, waits = false)
        }
    }
}
