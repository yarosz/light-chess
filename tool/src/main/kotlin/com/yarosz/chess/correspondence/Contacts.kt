package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.LogEntry
import com.yarosz.chess.relay.Major
import com.yarosz.chess.rules.Side
import kotlinx.serialization.Serializable

/**
 * How a chain of Games began (a Game and its rematches, protocol.md "Offering a Contact"): it
 * decides whether a Game offers a Contact, and whether it may ever be rated. A rematch keeps its old
 * Game's. A Game saved before Contacts has [UNKNOWN]: it never offers by itself, and its player may
 * offer on a tap, as after Find an opponent (no Contact Invite existed before, so it is never
 * [CONTACT]).
 */
@Serializable
enum class Origin {
    UNKNOWN,

    /** Share or enter a code: the chain's first Game offers once started; its rematches don't. */
    CODE,

    /** Find an opponent: an offer only on the player's "Play again sometime", once per chain. */
    MATCHED,

    /** A Contact Invite: no offer, the Contact is held already; never rated (protocol.md "Ratings and Contacts"). */
    CONTACT,
}

/** This Seat's `contactOffer` in one Game. */
@Serializable
enum class OwnOffer {
    NONE,

    /** The key pair is saved and the offer waits to be stored: the Pending Entry, or held behind another (C8). */
    SAVED,

    /** The Relay stored it. */
    SENT,

    /** The Relay holds an offer of this Seat's that isn't this key's (an earlier offer was lost): no Contact from this Game. */
    LOST,

    /** A Relay before 3.2 refused the key (`400`): not sent; the player may offer again. */
    NOT_SENT,
}

/** The other Seat's `contactOffer`, as this phone first read it. */
@Serializable
enum class OtherOffer {
    NONE,

    /** A key that passed the phone's check. */
    KEY,

    /** A key that failed it: no Contact, and nothing said beyond the Contact not appearing. */
    REFUSED,

    /** An offer with no key to read: forgotten before this phone read it, or an old client's half. */
    MISSED,
}

/**
 * One Game's Contact exchange (protocol.md "The contact secret (v3.2)"). [keys] is this Seat's key
 * pair from the offer until the Contact is made or the offer lapses; [otherKey] the other Seat's
 * checked key until then. Once this Seat's stored offer and the other Seat's key are held, in this
 * Game or another of its chain, [Contacts.settle] makes the Contact and, in the same save, sets
 * [contactId] and drops both.
 */
@Serializable
data class ContactExchange(
    val own: OwnOffer = OwnOffer.NONE,
    val keys: ContactKeys? = null,
    val other: OtherOffer = OtherOffer.NONE,
    val otherKey: String? = null,
    val contactId: String? = null,
    /**
     * The highest `since` of a read of this Game the Relay answered. The Relay forgets a Contact key
     * only once both Seats read with `since` at or past its offer, so the Game is read until this
     * reaches the last offer in its log (protocol.md "Forgetting a Contact key").
     */
    val heldThrough: Long = 0,
) {
    /** Still waiting on the other Seat's key, with this Seat's key pair held: the Game is read until it comes or the Game is gone. */
    val awaitingKey: Boolean get() = keys != null && own == OwnOffer.SENT && other == OtherOffer.NONE

    /** Both keys gone: what a Game deleted on the Relay, or dropped, leaves (the offer lapses). */
    fun lapsed(): ContactExchange = copy(keys = null, otherKey = null)

    override fun toString() = "ContactExchange($own, $other, keys=${keys != null}, otherKey=${otherKey != null}, contact=${contactId != null})"
}

/** What a Game's "Play again sometime" shows (the screens' state; PV70). */
enum class PlayAgain {
    /** The player may offer. */
    CAN_OFFER,

    /** This Seat offered and waits for the other Seat. */
    OFFERED,

    /** The other Seat offered; this Seat may answer with its own offer. */
    THEY_OFFERED,

    CONTACT_MADE,

    /** No offer from this Game: a Contact Invite's chain, an offer already made in the chain, a code Game's rematch, a v1 Game, or one stopped. */
    NOT_AVAILABLE,
}

/**
 * Which "Exchange fax numbers?" question a chain already put to its player by itself (PV70's screens): each
 * comes once per chain. [ON_LEAVING]: asked on leaving a finished board, or answered from the Menu.
 * [THEY_ASKED]: the other Seat's ask, shown on opening the Game. A later one implies the earlier.
 */
@Serializable
enum class ExchangeAsk { NONE, ON_LEAVING, THEY_ASKED }

/**
 * A Contact (CONTEXT.md): the secret this phone shares with one other phone, and the counter [n] of
 * the Contact Invite ids, id(n). [id] is this phone's own handle, never sent. [name] starts as the
 * Opponent Label of the Game it was made in. toString leaves the secret out.
 */
@Serializable
data class Contact(
    val id: String,
    val name: String,
    /** The contact secret, 64 lowercase hex characters. */
    val secret: String,
    val n: Long = 1,
    /** When it was made, in the Relay's time. */
    val madeAt: Long = 0,
    /** This phone's invite at id(n), saved before the open is sent (W9) until the Relay answers it. */
    val opening: ContactOpening? = null,
    /** The other phone's invite at id(n), as the last read found it open. */
    val incoming: IncomingInvite? = null,
    /** The [IncomingInvite.expiresAt] of the incoming invite the screens last showed: it is no longer Unseen News. */
    val seen: Long? = null,
    /** The [IncomingInvite.expiresAt] of the incoming invite its player said no to: it shows no more. The other phone isn't told. */
    val declined: Long? = null,
    /** Its own page has shown this Contact: until then it is Unseen News (PV62). */
    val listed: Boolean = false,
    /** This phone's last invite to it lapsed unanswered, and its page hasn't said so yet. */
    val unanswered: Boolean = false,
) {
    /** id(n): the Contact Invite id both phones read and open now. */
    val inviteId: String get() = ContactCrypto.inviteId(ContactCrypto.unhex(secret), n)

    /** An incoming invite the screens haven't shown: Unseen News (PV62). */
    val news: Boolean get() = invitesYou?.let { it.expiresAt != seen } ?: false

    /** The other phone's open invite, unless its player said no to it. */
    val invitesYou: IncomingInvite? get() = incoming?.takeIf { it.expiresAt != declined }

    override fun toString() = "Contact($id, n=$n, opening=${opening != null}, incoming=${incoming != null})"
}

/** An open of id([n]) this phone asked for: its own seat secret (W9), its side and the days per Move. */
@Serializable
data class ContactOpening(
    val n: Long,
    val secret: String,
    @Serializable(with = com.yarosz.chess.relay.WireSide::class) val side: Side,
    val daysPerMove: Int,
    /**
     * Being taken back, never sent again: it may have reached the Relay with its answer lost, so
     * [Correspondence.syncAll] cancels id(n) with its secret before it goes (PV79).
     */
    val withdrawing: Boolean = false,
) {
    override fun toString() = "ContactOpening($n, $side, $daysPerMove)"
}

/** The other phone's open invite at id([n]): this phone's [side] if it accepts, the days per Move (null: a Time Control this Chess doesn't know), and the expiry. */
@Serializable
data class IncomingInvite(
    val n: Long,
    @Serializable(with = com.yarosz.chess.relay.WireSide::class) val side: Side,
    val daysPerMove: Int?,
    val expiresAt: Long,
)

/**
 * The Contact rules over the whole file (protocol.md "v3.2", PV70): what each Game's exchange does
 * with entries it reads, whether a Game may offer, and [settle], which every save of
 * [Correspondence] runs so that the file converges whatever was interrupted.
 */
object Contacts {
    /** [game]'s chain: the id of its first Game, or its own for a Game saved before chains. */
    fun chainOf(game: CorrespondenceGame): String = game.chain ?: game.gameId

    /** Whether an offer was made in [game]'s chain, on this phone, by any Game, held or dropped. */
    fun chainOffered(data: CorrespondenceData, game: CorrespondenceGame): Boolean {
        val chain = chainOf(game)
        return chain in data.offeredChains || data.games.any { chainOf(it) == chain && it.exchange?.own.let { o -> o == OwnOffer.SAVED || o == OwnOffer.SENT || o == OwnOffer.LOST } }
    }

    /** An offer of this Seat's still waiting for the other Seat's key lapses this long after its chain's [deadline]: time to read an answer sent just before it. */
    const val EXCHANGE_GRACE_MS = 24 * 3_600_000L

    /**
     * [chain]'s exchange deadline: the rematch window of its latest finished Game (PV70, coordinator ruling
     * 2026-12-08), the same on both phones. A rematch that started before it moves it; one that started
     * after it doesn't. Null while a Game of the chain is played (or none started): no deadline yet.
     */
    fun deadline(data: CorrespondenceData, chain: String): Long? {
        var deadline: Long? = null
        for (game in data.games.filter { chainOf(it) == chain && it.startedAt != null }.sortedBy { it.startedAt }) {
            if (deadline != null && checkNotNull(game.startedAt) >= deadline) break
            deadline = if (game.stage == Stage.OVER) (game.closedAt ?: 0) + Correspondence.REMATCH_WINDOW_MS else null
        }
        return deadline
    }

    /** [game]'s exchange at [now]: from its chain's [deadline], an offer saved and not yet stored goes, key pair and all. */
    fun expired(data: CorrespondenceData, game: CorrespondenceGame, now: Long): ContactExchange? {
        val x = game.exchange ?: return null
        val deadline = deadline(data, chainOf(game)) ?: return x
        return if (x.own == OwnOffer.SAVED && now >= deadline) x.copy(own = OwnOffer.NONE, keys = null) else x
    }

    /** The end of [game]'s chain's grace ([EXCHANGE_GRACE_MS] after its [deadline]), or null with no deadline yet. */
    fun graceEnd(data: CorrespondenceData, game: CorrespondenceGame): Long? = deadline(data, chainOf(game))?.plus(EXCHANGE_GRACE_MS)

    /**
     * Whether [chain]'s offer still waiting for the other Seat's key lapses (protocol.md "Expiry (v3.2)"):
     * every Game of the chain this phone reads was read at or past the grace's end, and no key came. A
     * phone that was off through the grace reads once more, so an answer stored in time still pairs.
     */
    private fun graceOver(data: CorrespondenceData, chain: String): Boolean {
        val end = deadline(data, chain)?.plus(EXCHANGE_GRACE_MS) ?: return false
        return data.games.filter { chainOf(it) == chain && it.halt == null && it.invite?.cancelling != true }.all { it.serverTime >= end }
    }

    /**
     * Whether [game]'s player may offer at [now]: a started v2 or v3 Game, not stopped, of a chain that
     * may still offer, before its [deadline]. An answer too, so a late yes can't make a one-sided Contact.
     */
    fun mayOffer(data: CorrespondenceData, game: CorrespondenceGame, now: Long): Boolean {
        val x = game.exchange ?: ContactExchange()
        if (game.major == Major.V1 || game.startedAt == null || game.halt != null) return false
        if (deadline(data, chainOf(game)).let { it != null && now >= it }) return false
        if (game.origin == Origin.CONTACT || game.origin == Origin.CODE && game.rematchOf != null) return false
        if (x.own != OwnOffer.NONE && x.own != OwnOffer.NOT_SENT) return false
        if (x.other == OtherOffer.REFUSED || x.other == OtherOffer.MISSED) return false
        return !chainOffered(data, game)
    }

    /**
     * The other Seat's offer shows in every Game of its chain, since this Seat's answer pairs with it from
     * any of them. A first offer is open only while the other phone still reads the Game for one
     * ([readsForOffer]); an answer, holding the other Seat's key, until the chain's [deadline], while the
     * other phone reads for it. This Seat's own offer waits until the grace's end ([graceEnd]).
     */
    fun playAgain(data: CorrespondenceData, game: CorrespondenceGame, now: Long): PlayAgain {
        val x = expired(data, game, now) ?: ContactExchange()
        val waits = graceEnd(data, game).let { it == null || now < it }
        return when {
            x.contactId != null -> PlayAgain.CONTACT_MADE
            x.own == OwnOffer.SAVED || x.own == OwnOffer.SENT && x.keys != null && waits -> PlayAgain.OFFERED
            !mayOffer(data, game, now) -> PlayAgain.NOT_AVAILABLE
            data.games.any { chainOf(it) == chainOf(game) && it.exchange?.otherKey != null } -> PlayAgain.THEY_OFFERED
            readsForOffer(game, now) -> PlayAgain.CAN_OFFER
            else -> PlayAgain.NOT_AVAILABLE
        }
    }

    /**
     * Whether both phones still read [game] for a first offer: while it is played, and once over for
     * the rematch window, whatever the rematch's state ([Correspondence]'s needsRead).
     */
    fun readsForOffer(game: CorrespondenceGame, now: Long): Boolean =
        game.stage != Stage.OVER || now < (game.closedAt ?: 0) + Correspondence.REMATCH_WINDOW_MS

    /**
     * Whether [game] is read for its exchange: an offer of this Seat's in its chain waiting for the other
     * Seat's key (which may come in any Game of the chain), or an offer the Relay holds until this Seat
     * reads past it.
     */
    fun needsRead(data: CorrespondenceData, game: CorrespondenceGame): Boolean {
        val lastOffer = game.entries.lastOrNull { it.entryKind == EntryKind.CONTACT_OFFER }?.seq ?: 0
        if (game.exchange.let { it != null && it.heldThrough < lastOffer }) return true
        val chain = chainOf(game)
        return data.games.any { chainOf(it) == chain && it.exchange?.awaitingKey == true }
    }

    /**
     * [game]'s exchange after reading [read], the entries just added to its log (with what the Relay
     * may later forget still on them). This Seat's own offer, stored, is sent; an offer of this Seat's
     * that isn't this key pair's means an earlier one was lost. The other Seat's first offer is checked
     * once: a key that passes is saved (in this same save, since the Relay will forget it) while this
     * phone could still use it; one that fails, or one forgotten before this phone read it, deletes
     * this Seat's private key at once, since no other key will come.
     */
    fun afterRead(game: CorrespondenceGame, read: List<LogEntry>): CorrespondenceGame {
        var x = game.exchange ?: ContactExchange()
        var next = game
        for (entry in read.filter { it.entryKind == EntryKind.CONTACT_OFFER }) {
            if (entry.side == game.seat.side) {
                val ours = x.keys != null && (entry.contactKey == x.keys!!.contactKey || entry.contactForgotten == true && x.own == OwnOffer.SAVED)
                x = if (ours || x.own == OwnOffer.SENT) x.copy(own = OwnOffer.SENT) else x.copy(own = OwnOffer.LOST, keys = null)
                if (x.own == OwnOffer.LOST && next.pending?.entryKind == EntryKind.CONTACT_OFFER) next = next.copy(pending = null)
                continue
            }
            if (x.other != OtherOffer.NONE) continue
            val key = entry.contactKey
            x = when {
                key == null || ContactCrypto.parse(key) == null || key == x.keys?.contactKey -> {
                    if (next.pending?.entryKind == EntryKind.CONTACT_OFFER) next = next.copy(pending = null)
                    val other = if (key == null) OtherOffer.MISSED else OtherOffer.REFUSED
                    x.copy(other = other, keys = null, own = if (x.own == OwnOffer.SAVED) OwnOffer.NOT_SENT else x.own)
                }
                game.origin == Origin.CONTACT || x.own == OwnOffer.LOST || x.contactId != null -> x.copy(other = OtherOffer.KEY)
                else -> x.copy(other = OtherOffer.KEY, otherKey = key)
            }
        }
        return if (x == (game.exchange ?: ContactExchange())) next else next.copy(exchange = x)
    }

    /**
     * The file made whole, in the save that writes it: every rule below depends only on what the file
     * holds, so running it again changes nothing, and a save interrupted anywhere is finished by the
     * next one.
     *
     * - A Game the Relay deleted, or whose Seat is lost, lets its offer lapse (both keys deleted);
     *   so does an offer saved and not yet stored by its chain's exchange deadline ([expired]), and one still
     *   waiting for the other Seat's key once a read past the grace found none ([graceOver]).
     * - The first Game of a code's chain decides its automatic offer once, in the save that first
     *   finds it started: an offer (a fresh key pair from [newKeys]) when [autoOffer] is on, else none,
     *   so turning [autoOffer] on later never offers in a Game already started.
     * - An offer saved and not yet sent becomes the Game's Pending Entry once nothing else waits, while
     *   the phone [sends] for fax numbers; while it doesn't, it is no Pending Entry and stays saved (PV79).
     * - A chain holding this Seat's stored offer and the other Seat's key, in one Game or two, makes
     *   its one Contact, named by the Opponent Label of the Game that offered, and deletes both keys.
     *   The secret depends only on the two keys, so the other phone makes the same one.
     * - A chain that can make no Contact any more (one made, or no key pair of this Seat's held and no
     *   Game that may still offer, as after its deadline) drops the other Seat's key.
     * - A Contact's `n` moves past every id(n) a Game here started through; an incoming invite or an
     *   open of an older `n` goes.
     * - A chain no Game or Seat being taken here belongs to any more is forgotten.
     */
    fun settle(data: CorrespondenceData, newKeys: () -> ContactKeys, newId: () -> String, autoOffer: Boolean = false, now: Long, sends: Boolean = true): CorrespondenceData {
        var next = data
        fun put(game: CorrespondenceGame) {
            next = next.copy(games = next.games.map { if (it.gameId == game.gameId) game else it })
        }
        for (original in data.games) {
            var game = original
            val x = game.exchange
            if (x != null && (game.halt?.reason == HaltReason.GONE || game.halt?.reason == HaltReason.SEAT_LOST) && (x.keys != null || x.otherKey != null)) {
                game = game.copy(exchange = x.lapsed())
            }
            val expired = expired(data, game, now)
            if (expired != game.exchange) {
                game = game.copy(exchange = expired, pending = game.pending?.takeUnless { it.entryKind == EntryKind.CONTACT_OFFER })
            }
            if (game.origin == Origin.CODE && game.rematchOf == null && game.startedAt != null && !game.autoOfferDecided) {
                val offers = autoOffer && (game.exchange?.own ?: OwnOffer.NONE) == OwnOffer.NONE && mayOffer(next, game, now)
                game = game.copy(autoOfferDecided = true)
                if (offers) {
                    game = offered(game, newKeys())
                    next = next.copy(offeredChains = (next.offeredChains + chainOf(game)).distinct())
                }
            }
            game = if (sends) promoted(game) else held(game)
            if (game != original) put(game)
        }
        for (chain in next.games.map(::chainOf).distinct()) {
            val games = next.games.filter { chainOf(it) == chain }
            val own = games.firstOrNull { it.exchange?.let { x -> x.own == OwnOffer.SENT && x.keys != null && x.contactId == null } == true }
            val other = games.firstOrNull { it.exchange?.otherKey != null }
            if (own != null && other != null) {
                val keys = checkNotNull(own.exchange?.keys)
                val secret = ContactCrypto.contactSecret(keys, checkNotNull(other.exchange?.otherKey))
                val contact = Contact(newId(), own.label, ContactCrypto.hex(secret), madeAt = maxOf(own.serverTime, other.serverTime))
                next = next.copy(contacts = next.contacts + contact)
                for (paired in listOf(own, other).distinctBy { it.gameId }) {
                    put(paired.copy(exchange = checkNotNull(paired.exchange).copy(contactId = contact.id, keys = null, otherKey = null)))
                }
                continue
            }
            if (graceOver(next, chain)) for (game in games) game.exchange?.takeIf { it.keys != null }?.let { put(game.copy(exchange = it.lapsed())) }
            val held = next.games.filter { chainOf(it) == chain }
            if (held.any { it.exchange?.contactId != null } || held.none { it.exchange?.keys != null || mayOffer(next, it, now) }) {
                for (game in held) game.exchange?.takeIf { it.otherKey != null }?.let { put(game.copy(exchange = it.copy(otherKey = null))) }
            }
        }
        val contacts = next.contacts.map { contact ->
            var c = contact
            while (next.games.any { it.contactId == c.id && it.startedAt != null && it.contactInvite == c.inviteId }) c = c.copy(n = c.n + 1)
            if (c.incoming != null && c.incoming!!.n != c.n) c = c.copy(incoming = null)
            if (c.opening != null && c.opening!!.n != c.n) c = c.copy(opening = null)
            c
        }
        val chains = next.games.map(::chainOf).toSet() + next.seats.mapNotNull { it.chain }
        return next.copy(contacts = contacts, offeredChains = next.offeredChains.filter { it in chains }, exchangeAsked = next.exchangeAsked.filterKeys { it in chains })
    }

    /** [game] with this Seat's offer saved: a fresh key pair, written before anything is sent. */
    fun offered(game: CorrespondenceGame, keys: ContactKeys): CorrespondenceGame =
        game.copy(exchange = (game.exchange ?: ContactExchange()).copy(own = OwnOffer.SAVED, keys = keys))

    /** A saved offer that is no Pending Entry: fax numbers off sends none (PV79). */
    private fun held(game: CorrespondenceGame): CorrespondenceGame =
        if (game.pending?.entryKind == EntryKind.CONTACT_OFFER && game.exchange?.own == OwnOffer.SAVED) game.copy(pending = null) else game

    /** A saved offer as the Pending Entry, once no other entry waits (C8: one per Game). */
    private fun promoted(game: CorrespondenceGame): CorrespondenceGame {
        val x = game.exchange ?: return game
        val keys = x.keys ?: return game
        if (x.own != OwnOffer.SAVED || game.pending != null || game.halt != null) return game
        val offer = game.log?.draft(game.seat.side, EntryKind.CONTACT_OFFER, contactKey = keys.contactKey) ?: return game
        return game.copy(pending = offer)
    }
}
