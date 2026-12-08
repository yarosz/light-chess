package com.yarosz.chess

import com.yarosz.chess.correspondence.Contact
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.Origin
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.correspondence.SwapAsk
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * "Swap fax numbers?" (PV70; owner, 2026-12-08): the question on a finished Game, as pure data for
 * `FaxNumbersTest`. [ASK] on the phone that asks first, [ANSWER] on the phone the other Seat asked.
 */
enum class SwapQuestion { ASK, ANSWER }

/** The question page's heading and its lightened notes. */
data class SwapPage(val heading: String, val notes: List<String>)

object Swap {
    /**
     * Whether leaving [game]'s finished board by its back arrow asks, once ever for that Game (owner,
     * 2026-12-08): a Game Find an opponent paired, whose player may still offer. Home, or the phone's own
     * keys, leave without it; the Game's Menu row asks any time.
     */
    fun asksOnLeaving(game: CorrespondenceGame, playAgain: PlayAgain?): Boolean =
        game.origin == Origin.MATCHED && game.stage == Stage.OVER && playAgain == PlayAgain.CAN_OFFER && game.swapAsked == SwapAsk.NONE

    /** Whether opening [game]'s board answers the other Seat's ask: once, the first time it is open after they asked. */
    fun asksOnOpening(game: CorrespondenceGame, playAgain: PlayAgain?): Boolean =
        game.stage == Stage.OVER && playAgain == PlayAgain.THEY_OFFERED && game.swapAsked != SwapAsk.THEY_ASKED

    /** The question [playAgain] asks: an answer once the other Seat asked. */
    fun question(playAgain: PlayAgain?): SwapQuestion = if (playAgain == PlayAgain.THEY_OFFERED) SwapQuestion.ANSWER else SwapQuestion.ASK

    fun page(label: String, question: SwapQuestion) = SwapPage(
        UiCopy.swapQuestion(label),
        listOf(if (question == SwapQuestion.ASK) UiCopy.swapAskNote(label) else UiCopy.swapAnswerNote(label), UiCopy.SWAP_PRIVACY),
    )

    /**
     * The Game's Menu's top row once it is over: "Swap fax numbers" while the player may ask or answer,
     * "Waiting for 6RSV to say yes" (lightened) after their yes; none once the numbers are swapped or
     * when the Game can't swap (a Contact Invite's chain, a code Game's rematch, a stopped Game).
     */
    fun menuItem(game: CorrespondenceGame, playAgain: PlayAgain?): MenuItem<FriendMenuEntry>? {
        if (game.stage != Stage.OVER || game.halt != null) return null
        return when (playAgain) {
            PlayAgain.CAN_OFFER, PlayAgain.THEY_OFFERED -> MenuItem(UiCopy.SWAP_FAX_NUMBERS, FriendMenuEntry.SWAP)
            PlayAgain.OFFERED -> MenuItem(UiCopy.waitingToSayYes(game.label), lighten = true)
            else -> null
        }
    }
}

/** What a Fax numbers row opens: a Contact's page, or its invite to this phone. */
enum class FaxTap { CONTACT, INCOMING }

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

    /** [contact]'s invite to this phone while it can still be answered. */
    fun incoming(contact: Contact, now: Long) = contact.invitesYou?.takeIf { it.expiresAt > now }

    /** Play online's "Fax numbers" row, once there is a Contact: an asterisk while one is new or its invite lapsed unanswered. */
    fun listRow(contacts: List<Contact>): FaxRow? {
        if (contacts.isEmpty()) return null
        val unseen = contacts.any { !it.listed || it.unanswered }
        return FaxRow(UiCopy.faxNumbersRow(unseen), "", FaxTap.CONTACT, unseen, UiCopy.faxNumbersDescription(unseen))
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
        listRow(contacts)?.unseen == true || incomingRows(contacts, now).any { it.unseen }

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
            else -> FaxRow(c.name + if (unseen) "*" else "", c.id, FaxTap.CONTACT, unseen)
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
     * One Contact's page: a lightened "Anna didn't answer" after a lapsed invite, then Invite to a game
     * (or the invite that waits, either way), Rename, Forget Anna (a second tap, in place, with its note),
     * and "First played 2026.12.08".
     */
    fun contactPage(
        contact: Contact,
        games: List<CorrespondenceGame>,
        now: Long,
        confirmingForget: Boolean,
        reach: Reach = Reach.ANSWERED,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<MenuItem<ContactEntry>> = buildList {
        if (contact.unanswered) add(MenuItem(UiCopy.didntAnswer(contact.name), lighten = true))
        val sent = sentState(contact, games, now, reach)
        val invite = incoming(contact, now)
        add(
            when {
                sent != null -> MenuItem(UiCopy.friendRow(UiCopy.INVITE_SENT, sent), ContactEntry.SENT)
                invite != null -> MenuItem(UiCopy.invitesYou(invite.expiresAt - now), ContactEntry.INCOMING)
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
     * didn't answer" once it lapsed. [cancellable]: CANCEL shows.
     */
    data class Sent(val lines: List<String>, val cancellable: Boolean)

    fun sent(contact: Contact, games: List<CorrespondenceGame>, now: Long, reach: Reach = Reach.ANSWERED): Sent {
        val waiting = invitation(contact, games)
        val expiresAt = waiting?.invite?.expiresAt
        return when {
            contact.opening != null -> Sent(listOf(UiCopy.waitingFor(contact.name), UiCopy.saved(reach)), cancellable = true)
            expiresAt != null && expiresAt > now && waiting.invite?.cancelling != true ->
                Sent(listOf(UiCopy.waitingFor(contact.name), UiCopy.expiresIn(expiresAt - now)), cancellable = true)
            waiting?.invite?.cancelling == true -> Sent(listOf(UiCopy.waitingFor(contact.name), UiCopy.saved(reach)), cancellable = false)
            else -> Sent(listOf(UiCopy.didntAnswer(contact.name)), cancellable = false)
        }
    }
}
