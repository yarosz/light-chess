package com.yarosz.chess

import com.yarosz.chess.correspondence.Contact
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.OpenTicket
import com.yarosz.chess.correspondence.OwnOffer
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.WinReason
import com.yarosz.chess.rules.san
import java.io.File
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The groups of what Chess notifies, one switch each on the Notifications page (PV52): LightOS has no
 * per-Tool settings. [on] is the default. Game over starts off: it asks nothing of the user, and
 * attention is a precious commodity (owner to confirm).
 */
enum class NotificationGroup(val on: Boolean) {
    /** The opponent's Move, a code joined, Match found. */
    MOVES(true),

    /**
     * A draw offer, a rematch offer, someone waiting at other days for Find an opponent's Ticket, an
     * ask to exchange fax numbers and its yes, an invite from a Contact.
     */
    OFFERS(true),

    /** A Game the user didn't end: the opponent resigned or mated, or time ran out. */
    ENDINGS(false),

    /** Deadline Reminders (CONTEXT.md). */
    REMINDERS(true),
}

/** What one Game's notification is about (PV52), or the Ticket's (PV61), each in a [group]. */
enum class NotificationKind(val group: NotificationGroup) {
    MOVE(NotificationGroup.MOVES),
    JOINED(NotificationGroup.MOVES),
    MATCH_FOUND(NotificationGroup.MOVES),
    DRAW_OFFER(NotificationGroup.OFFERS),
    REMATCH_OFFER(NotificationGroup.OFFERS),
    OFFER_WAITING(NotificationGroup.OFFERS),
    EXCHANGE_ASKED(NotificationGroup.OFFERS),
    EXCHANGE_MADE(NotificationGroup.OFFERS),
    CONTACT_INVITE(NotificationGroup.OFFERS),
    GAME_OVER(NotificationGroup.ENDINGS),
    REMINDER(NotificationGroup.REMINDERS),
}

/** One Game's news that the user hasn't seen: its kind and the notification's two lines when it is the only one. */
@Serializable
data class Unseen(val kind: NotificationKind, val title: String, val text: String)

/** The Deadline Reminder last given for a Game: at [ply], the [step]th of [NotificationRules.reminderTimes]. */
@Serializable
data class Reminded(val ply: Int, val step: Int)

/** The notification's two lines, as `notifications.post` takes them. */
data class NotificationText(val title: String, val text: String)

/**
 * What the notifications remember between runs (PV52), in `notifications.json` beside the Games in
 * `no_backup` (a restored backup must not replay old news). No secret and nothing sent anywhere.
 */
@Serializable
data class NotificationData(
    /**
     * Per Game, the newest news since the notification was last seen, in the groups switched on: what
     * the notification says. The Play online list or any board on screen clears it.
     */
    val unseen: Map<String, Unseen> = emptyMap(),
    /**
     * The Games with Unseen News (CONTEXT.md, PV62): an asterisk after each one's row, and on Home's Play
     * online. Only that Game's board on screen clears it; every group counts, switched on or not.
     * Missing from a 0.7.2 file: the Games its notification tells of, so the rows agree with LightOS's
     * asterisk after the upgrade. [TICKET], here and in [unseen], is Find an opponent's Ticket, with an
     * offer its page hasn't shown (PV61).
     */
    val unseenGames: Set<String> = unseen.keys,
    /** The Games in [unseenGames] only for a fax-number ask: beta off takes their asterisk (PV79), and no other. */
    val faxOnlyGames: Set<String> = emptySet(),
    /**
     * The Games in [unseenGames] whose news includes an opponent's Move: one that arrived after the
     * board last showed, so the board plays it (PV103). Missing from a file from before: the Games
     * whose notification tells of a Move.
     */
    val moveGames: Set<String> = unseen.filterValues { it.kind == NotificationKind.MOVE }.keys,
    val reminded: Map<String, Reminded> = emptyMap(),
    /** The switches the user changed from their [NotificationGroup.on]. */
    val switches: Map<NotificationGroup, Boolean> = emptyMap(),
    /**
     * The one-time Notifications page after Play online's notice was shown and Continue pressed (PV52,
     * owner 2026-12-06): it isn't shown again. Missing from an older file (0.7.0 had none), so an
     * upgrader who accepted the notice sees the page once.
     */
    val setupShown: Boolean = false,
    /** The lines posted now, so the same news is never posted twice; null with none posted. */
    val posted: String? = null,
) {
    fun isOn(group: NotificationGroup): Boolean = switches[group] ?: group.on

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        /** The Ticket's key among the Games': a Relay Game id is hex, so none is this. */
        const val TICKET = "ticket"

        /** A Contact's incoming invite, among the notification's news only: its own row keeps its asterisk ([Contact.news]). */
        fun contactKey(contactId: String) = "contact:$contactId"

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }

        fun decode(text: String): NotificationData? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}

/** [NotificationData] in [SaveFile] in [dir] (`no_backup` on the phone, [CorrespondenceStore.noBackupDir]). */
class NotificationStore(dir: File) {
    private val file = SaveFile(dir.also { it.mkdirs() }, FILE, NotificationData::encode, NotificationData::decode)

    fun load(): NotificationData? = file.load()

    fun save(data: NotificationData) = file.save(data)

    companion object {
        const val FILE = "notifications.json"
    }
}

/**
 * The rules of Chess's notifications (PV52), pure: what news a sync brought, when a Deadline Reminder
 * is due, the copy for one Game or several, and how often the background sync runs.
 */
object NotificationRules {
    private const val HOUR_MS = 3_600_000L

    /** The last Deadline Reminder: this long before the Deadline (decided by the coordinator, owner to confirm). */
    const val LAST_REMINDER_MS = 4 * HOUR_MS

    /**
     * What changed between [before] (with its Ticket [beforeTicket]) and [after] (with [afterTicket]) that
     * the user would want to hear of, per Game: the newest thing only. A change the user made (their own
     * Move, resignation or code typed) is no news, nor is any Stopped Game. The Ticket's, under
     * [NotificationData.TICKET], is the Switch its page would offer now, not yet shown there, when the
     * last read had another or none (PV61). A Contact's invite, under [NotificationData.contactKey], is
     * news when its open invite is one the last read didn't have and its player hasn't seen.
     */
    fun news(
        before: List<CorrespondenceGame>,
        beforeTicket: OpenTicket?,
        after: List<CorrespondenceGame>,
        afterTicket: OpenTicket? = null,
        beforeContacts: List<Contact> = emptyList(),
        afterContacts: List<Contact> = emptyList(),
    ): Map<String, Unseen> {
        val out = LinkedHashMap<String, Unseen>()
        for (game in after) {
            if (game.halt != null) continue
            val old = before.firstOrNull { it.gameId == game.gameId }
            val news = if (old == null) matched(game, beforeTicket) else changed(old, game)
            if (news != null) out[game.gameId] = news
        }
        offered(beforeTicket, afterTicket)?.let { out[NotificationData.TICKET] = it }
        for (contact in afterContacts) {
            val invite = contact.invitesYou?.takeIf { contact.news } ?: continue
            if (beforeContacts.firstOrNull { it.id == contact.id }?.invitesYou == invite) continue
            out[NotificationData.contactKey(contact.id)] = Unseen(NotificationKind.CONTACT_INVITE, UiCopy.INVITED_TITLE, UiCopy.invitesYouNews(contact.name))
        }
        return out
    }

    /** An opponent's Move arrived in [game] since [before] (null: a Game that wasn't there). */
    fun moved(before: CorrespondenceGame?, game: CorrespondenceGame): Boolean =
        game.entries.drop(before?.entries?.size ?: 0).any { it.side == game.seat.side.opponent && it.entryKind == EntryKind.MOVE }

    /**
     * The Games whose ask to exchange fax numbers lapsed unanswered between [before] and [after]: the other
     * Seat's key gone with no Contact, as at the chain's deadline (PV70). The ask shows no more, and
     * neither does its asterisk.
     */
    fun lapsedAsks(before: List<CorrespondenceGame>, after: List<CorrespondenceGame>): Set<String> =
        after.filter { game ->
            game.exchange?.let { it.otherKey == null && it.contactId == null } == true &&
                before.any { it.gameId == game.gameId && it.exchange?.otherKey != null }
        }.map { it.gameId }.toSet()

    private fun offered(before: OpenTicket?, after: OpenTicket?): Unseen? {
        val days = after?.newOffer ?: return null
        if (before?.secret == after.secret && before.newOffer == days) return null
        return Unseen(NotificationKind.OFFER_WAITING, UiCopy.SOMEONE_WAITING, UiCopy.offerWaiting(days))
    }

    /** A Game that wasn't there: the Matchmaker paired the Ticket the phone held. A code the user typed made the others. */
    private fun matched(game: CorrespondenceGame, ticket: OpenTicket?): Unseen? {
        if (ticket?.open != true || ticket.secret != game.seat.secret) return null
        return Unseen(NotificationKind.MATCH_FOUND, UiCopy.MATCH_FOUND, UiCopy.matchFound(game.label, game.seat.side))
    }

    private fun changed(old: CorrespondenceGame, game: CorrespondenceGame): Unseen? {
        val log = game.log ?: return null
        val opponent = game.seat.side.opponent
        val arrived = game.entries.drop(old.entries.size).filter { it.side == opponent }
        if (game.stage == Stage.OVER && old.stage != Stage.OVER) {
            val result = log.game.result
            val onTime = result is Result.Win && result.by == WinReason.TIME
            val closer = game.entries.lastOrNull { it.entryKind != EntryKind.TIME_RESULT }
            // The user's own claim (v1) or entry ended it; time running out ends it by itself (v2).
            if (closer?.side == game.seat.side && closer.entryKind == EntryKind.CLAIM) return null
            if (!onTime && arrived.none { it.entryKind != EntryKind.TIME_RESULT }) return null
            return Unseen(NotificationKind.GAME_OVER, UiCopy.GAME_OVER, UiCopy.gameOver(game.label, result, game.seat.side))
        }
        val rematch = log.rematch
        if (arrived.any { it.entryKind == EntryKind.REMATCH_OFFER } && rematch?.offeredBy == opponent && rematch.accepted == null) {
            return Unseen(NotificationKind.REMATCH_OFFER, UiCopy.REMATCH_OFFERED_TITLE, UiCopy.offeredRematch(game.label))
        }
        if (log.game.openDrawOffer == opponent && old.log?.game?.openDrawOffer != opponent) {
            return Unseen(NotificationKind.DRAW_OFFER, UiCopy.DRAW_OFFERED, UiCopy.offeredDraw(game.label))
        }
        if (game.yourMove && arrived.any { it.entryKind == EntryKind.MOVE }) {
            val played = log.game.positions.dropLast(1).lastOrNull()?.let { before -> log.game.moves.lastOrNull()?.let(before::san) }
            return Unseen(NotificationKind.MOVE, UiCopy.YOUR_MOVE, played?.let { UiCopy.played(game.label, it) } ?: UiCopy.joined(game.label))
        }
        // The code was joined, and the opponent hasn't moved yet (that would be their Move, above).
        if (old.stage == Stage.WAITING && game.stage != Stage.WAITING) {
            return Unseen(NotificationKind.JOINED, if (game.yourMove) UiCopy.YOUR_MOVE else UiCopy.GAME_STARTED, UiCopy.joined(game.label))
        }
        // Fax numbers (PV70): the other Seat's key after this Seat's yes (saved or sent) is their yes, whether
        // it made the Contact at once or the Contact waits for this Seat's offer to send; before any yes
        // here, it is their ask. The player's own yes to a key already held is no news.
        val x = game.exchange
        val was = old.exchange
        val saidYes = listOf(was?.own, x?.own).any { it == OwnOffer.SAVED || it == OwnOffer.SENT }
        val theirKey = x?.otherKey != null && was?.otherKey == null && x.contactId == null
        if (saidYes && was?.otherKey == null && (theirKey || x?.contactId != null && was?.contactId == null)) {
            return Unseen(NotificationKind.EXCHANGE_MADE, UiCopy.FAX_NUMBERS, UiCopy.saidYes(game.label))
        }
        if (theirKey && (x?.own == OwnOffer.NONE || x?.own == OwnOffer.NOT_SENT)) {
            return Unseen(NotificationKind.EXCHANGE_ASKED, UiCopy.exchangeQuestion(game.label), UiCopy.exchangeAskedNews(game.label))
        }
        return null
    }

    /**
     * The Time Left at which a Game of [daysPerMove] reminds the user to move, latest last: when a quarter
     * of the time is left, and [LAST_REMINDER_MS] before the Deadline. The quarter is left out when it
     * would come within as long again of the last (1 day per Move: 6 hours and 4). Decided by the
     * coordinator, owner to confirm.
     */
    fun reminderTimes(daysPerMove: Int): List<Long> {
        val quarter = daysPerMove * Protocol.DAY_MS / 4
        return if (quarter >= 2 * LAST_REMINDER_MS) listOf(quarter, LAST_REMINDER_MS) else listOf(LAST_REMINDER_MS)
    }

    /**
     * The Deadline Reminder due for [game] at [now] (the Relay's time), given the one last given, or
     * null: only on the user's Move, before the Deadline, once per step and Move. A step passed while
     * none ran (the phone off) gives only the latest one.
     */
    fun reminderDue(game: CorrespondenceGame, now: Long, last: Reminded?): Reminded? {
        if (!game.yourMove) return null
        val deadline = game.deadline ?: return null
        val left = deadline - now
        if (left <= 0) return null
        val ply = game.log?.game?.ply ?: return null
        val times = reminderTimes(game.daysPerMove)
        val step = times.indices.lastOrNull { left <= times[it] } ?: return null
        val given = last?.takeIf { it.ply == ply }?.step ?: -1
        return if (step > given) Reminded(ply, step) else null
    }

    /** When [game]'s next Deadline Reminder falls (the Relay's time), or null when none is left to give. */
    fun nextReminderAt(game: CorrespondenceGame, last: Reminded?): Long? {
        if (!game.yourMove) return null
        val deadline = game.deadline ?: return null
        val ply = game.log?.game?.ply ?: return null
        val given = last?.takeIf { it.ply == ply }?.step ?: -1
        return reminderTimes(game.daysPerMove).withIndex().firstOrNull { it.index > given }?.let { deadline - it.value }
    }

    /**
     * The notification for [unseen]: one Game's own lines, or "Your move" and "N games" for several
     * (owner, 2026-12-03), "1 game · Someone is waiting" when one is the Ticket's offer. Null with
     * nothing unseen: the notification is cancelled.
     */
    fun lines(unseen: Map<String, Unseen>): NotificationText? = when (unseen.size) {
        0 -> null
        1 -> unseen.values.single().let { NotificationText(it.title, it.text) }
        else -> {
            val offer = NotificationData.TICKET in unseen
            NotificationText(UiCopy.YOUR_MOVE, UiCopy.games(unseen.size - if (offer) 1 else 0, offer))
        }
    }

    /**
     * How often the background sync runs (adaptive cadence, owner 2026-12-03), or null for not at all: the
     * fastest any Game asks for. A Game waiting on the opponent asks by how long ago the opponent last
     * did something ([interval]); a waiting Ticket asks for the fastest, 15 minutes; with [reminders]
     * on, a Game on the user's Move asks by how soon its next Deadline Reminder falls, so it is given
     * at most one interval late.
     */
    fun cadence(games: List<CorrespondenceGame>, ticket: OpenTicket?, now: Long, reminders: Boolean, reminded: Map<String, Reminded> = emptyMap()): Duration? {
        val asks = mutableListOf<Duration>()
        if (ticket?.open == true) asks += FASTEST
        for (game in games) {
            if (game.waitingOnOpponent) asks += interval(now - lastHeard(game))
            if (reminders) nextReminderAt(game, reminded[game.gameId])?.let { asks += interval(it - now) }
        }
        return asks.minOrNull()
    }

    /** 15 minutes, 30, 1 hour or 3 by [ms] (since the opponent's last Move, or until a reminder). */
    fun interval(ms: Long): Duration = when {
        ms < HOUR_MS -> FASTEST
        ms < 6 * HOUR_MS -> 30.minutes
        ms < 24 * HOUR_MS -> 1.hours
        else -> 3.hours
    }

    /** How long an Invite Code lasts (48 hours, C3): an open invite was made this long before it expires. */
    private const val INVITE_MS = 48 * HOUR_MS

    /** LightWork's minimum, and a waiting Ticket's. */
    val FASTEST: Duration = 15.minutes

    /** When the other Seat last added to [game]'s log, else when the Game started or its invite was made. */
    private fun lastHeard(game: CorrespondenceGame): Long {
        val opponent = game.seat.side.opponent
        game.entries.lastOrNull { it.side == opponent }?.let { return it.serverTime }
        game.startedAt?.let { return it }
        return game.invite?.let { it.expiresAt - INVITE_MS } ?: game.serverTime
    }

    /**
     * Whether Continue on the one-time Notifications page asks for POST_NOTIFICATIONS: not granted, and
     * some group is on in [switches] (PV52, owner 2026-12-06). With every group off, never.
     */
    fun shouldAsk(switches: Map<NotificationGroup, Boolean>, granted: Boolean): Boolean =
        !granted && switches.values.any { it }
}

/** The Tool's one notification (light-sdk `notifications.post` and `cancel`), a seam so the rules run on the JVM. */
interface Notifier {
    /** POST_NOTIFICATIONS is granted (light-sdk `canPostNotifications`). */
    fun granted(): Boolean

    fun post(lines: NotificationText)

    fun cancel()
}

private val FAX_KINDS = setOf(NotificationKind.EXCHANGE_ASKED, NotificationKind.EXCHANGE_MADE, NotificationKind.CONTACT_INVITE)

/**
 * Chess's notifications in this process (PV52), one per [FriendOwner]: it hears every change to the
 * Games ([record]), keeps what the user hasn't seen, and posts it only from the background sync
 * ([show]); a Play online list, board or Find an opponent on screen ([attend]) clears the
 * notification, and a Game's board or Find an opponent its own Unseen News (PV62, PV61).
 * Thread-safe: the screens, the jobs and OkHttp's threads all reach it. [games] and [ticket] are the Games as loaded, before any sync.
 */
class NotificationCenter(
    private val store: NotificationStore?,
    private val notifier: Notifier,
    games: List<CorrespondenceGame>,
    ticket: OpenTicket?,
    contacts: List<Contact> = emptyList(),
) {
    private val datas = MutableStateFlow(store?.load() ?: NotificationData())

    /** The switches and the rest, for the Notifications page. */
    val data: StateFlow<NotificationData> = datas

    private val asks = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Emits when a screen should ask LightOS for POST_NOTIFICATIONS ([setup], [askAgain]). */
    val asking: SharedFlow<Unit> = asks

    private var previous = games
    private var previousTicket = ticket
    private var previousContacts = contacts
    /** The list or boards on screen, each with the Game its board shows (null: the list). */
    private val attending = HashMap<Any, String?>()

    val remindersOn: Boolean get() = datas.value.isOn(NotificationGroup.REMINDERS)

    val reminded: Map<String, Reminded> get() = datas.value.reminded

    /**
     * The Games as they are now, at [now] (the Relay's time): news since the last call and any Deadline
     * Reminder due join what is unseen: the notification's in the groups switched on, the rows' in
     * every group (PV62). With a list or board on screen, the notification's is seen there instead;
     * a Game's own board on screen sees its news, so its row gets no asterisk, as Find an opponent on
     * screen sees its Ticket's. The Ticket's offer stays unseen only while it is the one its page would
     * show, not yet shown there (PV61).
     */
    @Synchronized
    fun record(games: List<CorrespondenceGame>, ticket: OpenTicket?, now: Long, contacts: List<Contact> = emptyList(), faxNumbers: Boolean = false) {
        val data = datas.value
        val allNews = NotificationRules.news(previous, previousTicket, games, ticket, previousContacts, contacts)
            .filterValues { faxNumbers || it.kind !in FAX_KINDS }
        val news = allNews.filterValues { data.isOn(it.kind.group) }
        val lapsedAsks = NotificationRules.lapsedAsks(previous, games)
        val moved = games.filter { game -> NotificationRules.moved(previous.firstOrNull { it.gameId == game.gameId }, game) }.map { it.gameId }
        previous = games
        previousTicket = ticket
        previousContacts = contacts
        val unseen = LinkedHashMap(data.unseen)
        // A fax-number ask never takes the place of a Game's other news: beta off clears it alone (PV79).
        for ((key, value) in news) if (value.kind !in FAX_KINDS || unseen[key]?.kind.let { it == null || it in FAX_KINDS }) unseen[key] = value
        val unseenGames = LinkedHashSet(data.unseenGames)
        val faxOnly = LinkedHashSet(data.faxOnlyGames)
        for ((key, value) in allNews) {
            if (value.kind == NotificationKind.CONTACT_INVITE) continue
            if (value.kind !in FAX_KINDS) faxOnly -= key else if (key !in unseenGames) faxOnly += key
            unseenGames += key
        }
        val reminded = data.reminded.filterKeys { id -> games.any { it.gameId == id } }.toMutableMap()
        for (game in games) {
            val due = NotificationRules.reminderDue(game, now, reminded[game.gameId]) ?: continue
            reminded[game.gameId] = due
            val deadline = game.deadline ?: continue
            unseenGames += game.gameId
            faxOnly -= game.gameId
            if (data.isOn(NotificationGroup.REMINDERS)) {
                unseen[game.gameId] = Unseen(NotificationKind.REMINDER, UiCopy.YOUR_MOVE, UiCopy.reminder(game.label, deadline - now))
            }
        }
        val live = games.filter { it.halt == null }.map { it.gameId }.toSet() +
            listOfNotNull(NotificationData.TICKET.takeIf { ticket?.newOffer != null }) +
            contacts.filter { it.news }.map { NotificationData.contactKey(it.id) }
        unseen.keys.retainAll(live)
        val faxNews = unseen.filterValues { it.kind in FAX_KINDS }.keys.toSet()
        unseen.keys.removeAll { it in lapsedAsks && unseen[it]?.kind == NotificationKind.EXCHANGE_ASKED }
        if (!faxNumbers) {
            unseen.keys.removeAll(faxNews)
            unseenGames.removeAll(faxOnly)
        }
        unseenGames.retainAll(live)
        unseenGames.removeAll(lapsedAsks)
        unseenGames.removeAll(attending.values.filterNotNull().toSet())
        if (attending.isNotEmpty()) unseen.clear()
        faxOnly.retainAll(unseenGames)
        save(data.copy(unseen = unseen, unseenGames = unseenGames, faxOnlyGames = faxOnly, moveGames = (data.moveGames + moved).intersect(unseenGames), reminded = reminded))
    }

    /**
     * Posts what is unseen, or cancels the notification when nothing is, unless that is what shows
     * already or a list or board is on screen. The background sync calls it; a screen never does.
     */
    @Synchronized
    fun show() {
        if (attending.isNotEmpty()) return
        val data = datas.value
        val lines = NotificationRules.lines(data.unseen)
        val shown = lines?.let { "${it.title}\n${it.text}" }
        if (shown == data.posted) return
        if (lines == null) {
            notifier.cancel()
        } else {
            if (!notifier.granted()) return
            notifier.post(lines)
        }
        save(data.copy(posted = shown))
    }

    /**
     * The Play online list, or with [gameId] that Game's board (or [NotificationData.TICKET], Find an
     * opponent's page), [key], is on screen with the Tool in front ([on]), or left it. On screen, the
     * notification is seen: it is cancelled and its news cleared, as LightOS's asterisks go with it. A
     * board also sees its own Game's Unseen News (PV62), and Find an opponent its Ticket's (PV61); the
     * list leaves every row's asterisk, which only that row's page clears.
     */
    @Synchronized
    fun attend(key: Any, on: Boolean, gameId: String? = null) {
        if (!on) {
            attending.remove(key)
            return
        }
        attending[key] = gameId
        val data = datas.value
        if (data.posted != null) notifier.cancel()
        save(data.copy(unseen = emptyMap(), unseenGames = if (gameId == null) data.unseenGames else data.unseenGames - gameId, moveGames = data.moveGames - setOfNotNull(gameId), posted = null))
    }

    /** The Tool left the screen: nothing of Play online shows any more. */
    @Synchronized
    fun pause() = attending.clear()

    /**
     * Continue on the one-time Notifications page (PV52, owner 2026-12-06): saves [switches], marks the
     * page shown, and asks for POST_NOTIFICATIONS if some group is on and it isn't granted.
     */
    @Synchronized
    fun setup(switches: Map<NotificationGroup, Boolean>) {
        val data = datas.value
        val on = NotificationGroup.entries.associateWith { switches[it] ?: data.isOn(it) }
        save(data.copy(switches = on, setupShown = true, unseen = data.unseen.filterValues { on.getValue(it.kind.group) }))
        if (NotificationRules.shouldAsk(on, notifier.granted())) asks.tryEmit(Unit)
    }

    /** "Allow notifications" on the Notifications page: the user asks, so it asks again. */
    fun askAgain() {
        asks.tryEmit(Unit)
    }

    fun granted(): Boolean = notifier.granted()

    /** A switch on the Notifications page. A group turned off drops its news now. */
    @Synchronized
    fun set(group: NotificationGroup, on: Boolean) {
        val data = datas.value
        save(data.copy(switches = data.switches + (group to on), unseen = if (on) data.unseen else data.unseen.filterValues { it.kind.group != group }))
    }

    private fun save(next: NotificationData) {
        if (next == datas.value) return
        datas.value = next
        try {
            store?.save(next)
        } catch (e: IOException) {
            // Kept in memory: at worst, after a kill, news is posted twice or a reminder given again.
        }
    }
}
