package com.yarosz.chess

import android.annotation.SuppressLint
import android.util.Log
import com.thelightphone.sdk.LightJob
import com.thelightphone.sdk.LightJobHandler
import com.thelightphone.sdk.LightJobResult
import com.thelightphone.sdk.LightNotifications
import com.thelightphone.sdk.LightWork
import com.thelightphone.sdk.SealedLightContext
import com.yarosz.chess.correspondence.Contact
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.CorrespondenceStore
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.HistoryRecord
import com.yarosz.chess.correspondence.HistoryStore
import com.yarosz.chess.correspondence.LiveOwner
import com.yarosz.chess.correspondence.OpenTicket
import com.yarosz.chess.correspondence.PendingSeat
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.correspondence.ExchangeAsk
import com.yarosz.chess.correspondence.SyncReport
import com.yarosz.chess.relay.Append
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.Feedback
import com.yarosz.chess.relay.LiveConnector
import com.yarosz.chess.relay.OkHttpLiveConnector
import com.yarosz.chess.relay.OkHttpTransport
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayConfig
import com.yarosz.chess.relay.RelayReply
import com.yarosz.chess.relay.RelayRequest
import com.yarosz.chess.relay.RelayResponse
import com.yarosz.chess.relay.RelayTransport
import java.io.IOException
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Side
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A short line the Game's strip shows for [NOTICE_MS] in place of its status (W4: "Not yet", a Refusal's copy). */
data class Notice(val text: String, val id: Long)

/**
 * What the Play a friend screens show: every Correspondence Game and Seat being taken, and what the
 * screens have in hand that isn't saved: the Move chosen but not confirmed (F11), the Games with a
 * request in flight ("Sending"), and the notices.
 */
data class FriendState(
    val games: List<CorrespondenceGame> = emptyList(),
    val seats: List<PendingSeat> = emptyList(),
    /** Chosen, not sent: the strip shows its SAN with Send and Undo (F11). Never saved: a restart forgets it. */
    val chosen: Map<String, Move> = emptyMap(),
    val sending: Set<String> = emptySet(),
    val notices: Map<String, Notice> = emptyMap(),
    /** The Game whose live socket is open (G3): its board needs no one-minute poll (Y12). */
    val linked: String? = null,
    /** The Game that is Live: its socket open, and the Relay reporting both Seats here (G3). */
    val live: String? = null,
    /** Find an opponent's Ticket (v2), or null. */
    val ticket: OpenTicket? = null,
    /** The one-time notice that online Games are public has been shown (PV1). */
    val noticeShown: Boolean = false,
    /**
     * What the last request to the Relay came to (PV41): the words for a Pending Entry ("Saved · will
     * send") and for a request that wasn't answered, and a passed Deadline shows it, never a loss.
     */
    val reach: Reach = Reach.ANSWERED,
    /**
     * This phone's Contacts (PV70): each one's name, its open outgoing invite (its waiting Game, by
     * [Contact.id], in [games]; or [Contact.opening] while the open waits to send), its incoming
     * invite ([Contact.incoming], with this phone's side, days per Move and expiry) and its Unseen
     * News ([Contact.news]).
     */
    val contacts: List<Contact> = emptyList(),
    /** Each Game's "Play again sometime" (PV70). */
    val playAgain: Map<String, PlayAgain> = emptyMap(),
    /** Each Game's chain's "Exchange fax numbers?" question already put to the player (PV70). */
    val exchangeAsked: Map<String, ExchangeAsk> = emptyMap(),
    /** Fax numbers are on (PV79, the beta switch): Play online's right corner is FAX #, and the code page is Add someone. */
    val faxNumbers: Boolean = false,
    /** The Relay serves the cancel ([Correspondence.cancelServed], PV81): Cancel game shows only then. */
    val cancelServed: Boolean = false,
    /** The finished online Games moved to History (PV97), newest first; [games] still holds the newer ones. */
    val finished: List<HistoryRecord> = emptyList(),
) {
    fun game(gameId: String): CorrespondenceGame? = games.firstOrNull { it.gameId == gameId }

    fun contact(id: String): Contact? = contacts.firstOrNull { it.id == id }

    /** [contactId]'s open outgoing invite: the waiting Game this phone opened at its id(n), or null. */
    fun invitation(contactId: String): CorrespondenceGame? =
        games.firstOrNull { it.contactId == contactId && it.contactInvite != null && it.startedAt == null }

    /** The Menu's "Your move: N" (W10): the user's Move and not Stopped. */
    val yourMove: Int get() = games.count { it.yourMove }

    /** The slots of the cap of five in use, as the cap counts them (PV77), a Contact Invite being opened included (PV79). */
    val slotsUsed: Int get() = Correspondence.slotsUsed(games, seats, ticket, contacts)

    /** The cap of five is reached (E7, F9, V13): Play online's bar empties (PV77). */
    val full: Boolean get() = slotsUsed >= Correspondence.MAX_GAMES
}

/** What the last request to the Relay came to, as far as the phone can tell (PV41). */
enum class Reach {
    /** The Relay answered in its protocol, or nothing was asked yet. */
    ANSWERED,

    /** No response, and the phone has no network. */
    NO_NETWORK,

    /**
     * The phone is online and the Relay didn't answer: a response that isn't the protocol's (a 5xx,
     * Cloudflare's own 429), or none while the phone has a network.
     */
    NOT_ANSWERING,

    /** No response, and the phone's network state couldn't be read: the cause is not named. */
    UNKNOWN,
}

/**
 * A [RelayTransport] that remembers what the last request came to ([Reach]): a response decides it
 * ([RelayClient.answered]); with none, [online] tells no network from a Relay that doesn't answer,
 * or null when the phone can't say. The network state only chooses words: it is never sent.
 */
class ReachTransport(private val inner: RelayTransport, private val online: () -> Boolean? = { null }) : RelayTransport {
    @Volatile
    var reach: Reach = Reach.ANSWERED
        private set

    override suspend fun exchange(request: RelayRequest): RelayResponse = try {
        inner.exchange(request).also { reach = if (RelayClient.answered(it)) Reach.ANSWERED else Reach.NOT_ANSWERING }
    } catch (e: IOException) {
        reach = when (online()) {
            true -> Reach.NOT_ANSWERING
            false -> Reach.NO_NETWORK
            null -> Reach.UNKNOWN
        }
        throw e
    }
}

/** The LightWork schedule of the background sync (W7), a seam so the owner is tested on the JVM. */
interface SyncJobs {
    /** Runs [FriendJobs.PERIODIC] [every] so often (the adaptive cadence, PV52), or cancels it with null. */
    fun periodic(every: Duration?)

    /** Runs [FriendJobs.SEND] once soon, with Retry backoff, to send what waits (C8). */
    fun soon()
}

/**
 * [SyncJobs] on LightWork (WorkManager): one-off and periodic jobs that run with the Tool off screen.
 * `enqueuePeriodic` keeps the job's place and changes its interval (WorkManager's UPDATE policy).
 */
class LightSyncJobs(private val context: SealedLightContext) : SyncJobs {
    override fun periodic(every: Duration?) {
        if (every != null) LightWork.enqueuePeriodic(context, FriendJobs.PERIODIC, every)
        else LightWork.cancel(context, FriendJobs.PERIODIC)
    }

    override fun soon() {
        LightWork.enqueue(context, FriendJobs.SEND)
    }
}

/**
 * The one owner of Play a friend in this process: the [Correspondence] sync engine over the Relay
 * at [RelayConfig.url] and `correspondence.json` in `no_backup`, what the screens show, and the
 * LightWork schedule. Like [GameOwner], the screens' view models and the background jobs are views
 * onto it; [Correspondence]'s lock keeps a screen and a job from interleaving.
 *
 * It never touches the engine or the Book (W10): no Game Hint, no Book Move, no eval, no Takeback.
 *
 * Nothing here sends a request unless the phone holds a Correspondence Game, an open invite or a Seat
 * being taken, or the user creates or redeems a code (ADR 0004): [sync] asks [Correspondence.hasWork]
 * first, and the periodic job runs only while some Game waits on the opponent (C2, W7).
 *
 * Every operation runs on [scope] (a background dispatcher on the phone), so leaving a screen mid-send
 * doesn't stop it (C8), and the entry is saved before anything is sent anyway. Results that a screen
 * waits for come back on [ui].
 *
 * The live socket (G3, W7) is [live]'s, through one [LiveOwner]: only for the Game whose board shows
 * ([watch], [unwatch]), never for Home, Puzzles, the list or an invite. Without [live], no socket.
 */
class FriendOwner(
    private val correspondence: Correspondence,
    private val jobs: SyncJobs,
    private val scope: CoroutineScope,
    private val ui: CoroutineContext = Dispatchers.Main,
    live: LiveConnector? = null,
    clock: () -> Long = System::currentTimeMillis,
    liveTickMs: Long? = LiveOwner.TICK_MS,
    /** What the last request to the Relay came to ([ReachTransport]). */
    private val reach: () -> Reach = { Reach.ANSWERED },
    /** The Tool's notification (PV52); null posts none, asks nothing and gives no Deadline Reminder. */
    notifier: Notifier? = null,
    notificationStore: NotificationStore? = null,
    /** Beta feedback's request (PV76), [RelayClient.feedback] on the Relay's client. */
    private val feedback: suspend (Feedback) -> RelayReply<Unit> = { RelayReply.Unreachable("unwired") },
    /** The beta switch (PV79): each change shows or hides the fax numbers at once. */
    beta: StateFlow<Boolean>? = null,
) {
    /** Each board's Ply drawn, known at once; the file catches up behind the sync's lock (PV103). */
    private val drawn = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private val states = MutableStateFlow(
        FriendState(
            correspondence.games, correspondence.seats, ticket = correspondence.ticket, noticeShown = correspondence.noticeShown,
            contacts = correspondence.contacts, playAgain = correspondence.playAgain(), exchangeAsked = correspondence.exchangeAsked(),
            faxNumbers = correspondence.faxNumbersOn, cancelServed = correspondence.cancelServed, finished = correspondence.finished,
        ),
    )

    private val liveOwner: LiveOwner? = live?.let { LiveOwner(correspondence, it, scope, clock, tickMs = liveTickMs, changed = { publish() }) }

    /** Chess's notifications (PV52), or null without a [Notifier]. */
    val notifications: NotificationCenter? = notifier?.let { NotificationCenter(notificationStore, it, correspondence.games, correspondence.ticket, correspondence.contacts) }

    val state: StateFlow<FriendState> = states

    /** Sends one Beta feedback message (PV76), once: only the player's SEND calls this. */
    suspend fun sendFeedback(message: Feedback): FeedbackResult = FeedbackResult.of(feedback(message), reach())

    /** How often the periodic job runs, as far as this process knows; null while it isn't scheduled or not yet decided. */
    private var periodicEvery: Duration? = null
    private var noticeIds = 0L

    /** The rolled-back entry each Game last showed a notice for, so a notice shows once. */
    private val shownRollbacks = HashMap<String, Append?>()

    /** The entry the Referee refused that each Game last showed a notice for. */
    private val shownRefusals = HashMap<String, Append?>()

    /** The Games whose lost cancel (PV81) has shown its notice. */
    private val shownCancelLost = HashSet<String>()
    private val recording = Any()

    init {
        for (game in correspondence.games) {
            shownRollbacks[game.gameId] = game.rolledBack
            shownRefusals[game.gameId] = game.refused
            if (game.cancelLost) shownCancelLost += game.gameId
        }
        schedule(afterUserAction = true)
        // Off the caller's thread: today's settled Games move to History's file (PV97).
        scope.launch {
            correspondence.moveSettled()
            publish()
        }
        beta?.let { flow ->
            scope.launch {
                flow.collect { on ->
                    if (on == states.value.faxNumbers) return@collect
                    if (!on) correspondence.withdrawFaxNumbers()
                    publish(afterUserAction = true)
                    sync()
                }
            }
        }
    }

    /** The phone's estimate of the Relay's clock, for Time Left (V14). */
    fun serverNow(): Long = correspondence.serverNow()

    // ---- Syncing (W7) ---------------------------------------------------------------------------

    /** syncAll in the background, when the Tool opens and when Play a friend or a Game comes on screen. */
    fun sync() {
        if (!correspondence.hasWork) return
        scope.launch { syncNow() }
    }

    /**
     * syncAll now (the LightWork jobs' body). Null when there was nothing to do: no request went out.
     * From the [periodicJob], a sync that leaves nothing waiting on the opponent cancels that job.
     * From a job ([fromJob]), what the user hasn't seen is posted as the notification (PV52): a screen's
     * sync never posts, the Tool being in front.
     */
    suspend fun syncNow(periodicJob: Boolean = false, fromJob: Boolean = false): SyncReport? {
        val report = if (correspondence.hasWork) correspondence.syncAll() else null
        publish(stopIdlePeriodic = periodicJob)
        if (fromJob) notifications?.show()
        return report
    }

    // ---- Notifications (PV52) -------------------------------------------------------------------

    /**
     * The Play online list, or with [gameId] that Game's board or Find an opponent's page
     * ([NotificationData.TICKET]), [key] (its view model), came on screen with the Tool in front, or
     * left it ([on] false): on screen, the notification goes, and a board or Find an opponent sees its
     * own Unseen News (PV62, PV61).
     */
    fun attend(key: Any, on: Boolean, gameId: String? = null) {
        notifications?.attend(key, on, gameId)
    }

    /** A switch on the Notifications page; Deadline Reminders on or off change the cadence. */
    fun setNotifications(group: NotificationGroup, on: Boolean) {
        notifications?.set(group, on)
        schedule()
    }

    /**
     * Continue on the one-time Notifications page after Play online's notice (PV52, owner 2026-12-06):
     * the switches are saved, the page isn't shown again, and POST_NOTIFICATIONS is asked for when a
     * group is on and it isn't granted.
     */
    fun finishNotificationSetup(switches: Map<NotificationGroup, Boolean>) {
        notifications?.setup(switches)
        schedule()
    }

    // ---- The live socket (G3, W7) ---------------------------------------------------------------

    /** [gameId]'s board shows: its socket opens if the Game is started and not Stopped. */
    fun watch(gameId: String) {
        liveOwner?.watch(gameId)
        publish()
    }

    /**
     * [gameId]'s board left the screen. On pause ([now]) the socket closes at once; under another
     * screen it stays [LiveOwner.GRACE_MS], so the board's own Menu doesn't drop Live (decision log U1).
     */
    fun unwatch(gameId: String, now: Boolean) {
        liveOwner?.unwatch(gameId, now)
        publish()
    }

    /**
     * onAppPause on any Play a friend screen: whatever Game is watched loses its socket now (W7, U1).
     * LightActivity pauses only the top screen, so a board under its Menu, or still in its 10 s grace
     * under the list, never hears of the pause itself.
     */
    fun pause() {
        liveOwner?.pause()
        notifications?.pause()
        publish()
    }

    /** The live socket's timers, for a test that moves time by hand (built with no tick). */
    internal fun tickLive() = liveOwner?.tick()

    // ---- The Move and its confirmation (F11) ----------------------------------------------------

    fun choose(gameId: String, move: Move) = states.update { it.copy(chosen = it.chosen + (gameId to move)) }

    fun undo(gameId: String) = states.update { it.copy(chosen = it.chosen - gameId) }

    /** Send, or "Send and offer draw" (W2): the chosen Move goes, and with [offerDraw] a draw offer is held until it is stored. */
    fun send(gameId: String, offerDraw: Boolean = false) {
        val move = states.value.chosen[gameId] ?: return
        run(gameId, clearChosen = true) { correspondence.play(gameId, move, offerDraw) }
    }

    /** Retry: sends the pending entry again, then reads what is new. */
    fun retry(gameId: String) = run(gameId) { correspondence.sync(gameId) }

    fun offerDraw(gameId: String) = run(gameId) { correspondence.offerDraw(gameId) }

    fun acceptDraw(gameId: String) = run(gameId) { correspondence.acceptDraw(gameId) }

    fun declineDraw(gameId: String) = run(gameId) { correspondence.declineDraw(gameId) }

    fun resign(gameId: String) = run(gameId) { correspondence.resign(gameId) }

    fun claim(gameId: String) = run(gameId) { correspondence.claimTimeout(gameId) }

    fun rematch(gameId: String) = run(gameId) { correspondence.offerRematch(gameId) }

    fun acceptRematch(gameId: String, done: (Delivery) -> Unit = {}) = run(gameId, done = done) { correspondence.acceptRematch(gameId) }

    fun declineRematch(gameId: String) = run(gameId) { correspondence.declineRematch(gameId) }

    fun cancelInvite(gameId: String) = run(gameId) { correspondence.cancelInvite(gameId) }

    /** Cancels the Game before White's first Move (PV81); [done] gets [Delivery.Done] once it is gone. */
    fun cancelGame(gameId: String, done: (Delivery) -> Unit = {}) = run(gameId, done = done) { correspondence.cancelGame(gameId) }

    fun hide(gameId: String, done: (Delivery) -> Unit = {}) = run(gameId, notify = false, done = done) { correspondence.hide(gameId) }

    fun remove(gameId: String, done: (Delivery) -> Unit = {}) = run(gameId, notify = false, done = done) { correspondence.remove(gameId) }

    fun rename(gameId: String, label: String) = run(gameId, notify = false) { correspondence.rename(gameId, label) }

    // ---- Contacts (PV70): "Exchange fax numbers" and the Fax numbers pages ---------------------------

    /**
     * YES to "Exchange fax numbers?" on [gameId]: offers a Contact (PV70). Not tied to the Game's own sending,
     * so it waits for an entry being sent rather than being dropped; [done] gets what came of it.
     */
    fun offerContact(gameId: String, done: (Delivery) -> Unit = {}) = run(null, done = done) { correspondence.offerContact(gameId) }

    /** [contactId]'s invite from this phone, read alone (the Sent page's poll). */
    fun readOwnInvite(contactId: String) = run(null, notify = false) { correspondence.readOwnInvite(contactId) }

    /** [gameId]'s chain put its "Exchange fax numbers?" question [ask]: no Game of it does again by itself. */
    fun exchangeAsked(gameId: String, ask: ExchangeAsk) = run(null, notify = false) { correspondence.exchangeAsked(gameId, ask) }

    /** "Name them" after YES on [gameId]. */
    fun nameExchange(gameId: String, name: String) = run(null, notify = false) { correspondence.nameExchange(gameId, name) }

    /** NO to [contactId]'s invite: it shows no more, and the other phone isn't told. */
    fun declineContactInvite(contactId: String) = run(null, notify = false) { correspondence.declineContactInvite(contactId) }

    /** [contactId]'s page showed: it is no longer new, and a lapsed invite has been said (PV62: only its own page clears its news). */
    fun contactShown(contactId: String) = run(null, notify = false) { correspondence.contactShown(contactId) }

    /** Invites [contactId] to a Game, the user on [side]; [done] gets the waiting Game or why not. */
    fun inviteContact(contactId: String, side: Side, daysPerMove: Int, done: (Delivery) -> Unit = {}) =
        run(null, done = done) { correspondence.inviteContact(contactId, side, daysPerMove) }

    fun cancelContactInvite(contactId: String, done: (Delivery) -> Unit = {}) = run(null, done = done) { correspondence.cancelContactInvite(contactId) }

    /** The player's yes to [contactId]'s invite; [done] gets the Game. */
    fun acceptContactInvite(contactId: String, done: (Delivery) -> Unit = {}) = run(null, done = done) { correspondence.acceptContactInvite(contactId) }

    fun renameContact(contactId: String, name: String) = run(null, notify = false) { correspondence.renameContact(contactId, name) }

    /** Deletes [contactId] and cancels the user's open invite to it; the other phone is never told. */
    fun deleteContact(contactId: String, done: (Delivery) -> Unit = {}) = run(null, done = done) { correspondence.deleteContact(contactId) }

    /** A screen showed [contactId]'s incoming invite: its Unseen News goes. */
    fun contactInviteShown(contactId: String) = run(null, notify = false) { correspondence.contactInviteShown(contactId) }

    // ---- Invites (C3, W6) -----------------------------------------------------------------------

    /** Creates a Game with an Invite Code; [done] gets the Game (its code shows) or the refusal. */
    fun create(side: Side, daysPerMove: Int, done: (Delivery) -> Unit) {
        run(null, done = done) { correspondence.createInvite(side, daysPerMove) }
    }

    /** Takes the other Seat with a typed code; [done] gets the Game or why not (W6's Enter code errors). */
    fun redeem(typed: String, done: (Delivery) -> Unit) {
        run(null, done = done) { correspondence.redeemInvite(typed) }
    }

    private val readingInvite = AtomicBoolean()

    /**
     * Reads [gameId]'s invite alone: the invite page does, every [TICKET_POLL_MS] while it shows (PV104).
     * Skipped while the last read still runs: on a slow network reads would queue ahead of the user's Cancel.
     */
    fun readInvite(gameId: String) {
        if (!readingInvite.compareAndSet(false, true)) return
        scope.launch {
            try {
                correspondence.sync(gameId)
                publish()
            } finally {
                readingInvite.set(false)
            }
        }
    }

    // ---- Find an opponent (v2) ------------------------------------------------------------------

    /** Opens a Ticket at [daysPerMove], or sends the open one again; [done] gets the Game once paired. */
    fun findOpponent(daysPerMove: Int, done: (Delivery) -> Unit = {}) {
        run(null, done = done) { correspondence.findOpponent(daysPerMove) }
    }

    /** Withdraws the Ticket, or drops one that expired. */
    fun cancelFind(done: (Delivery) -> Unit = {}) = run(null, done = done) { correspondence.cancelFind() }

    /** Switches the Ticket to [daysPerMove] (PV61); [done] gets the Game, or [com.yarosz.chess.correspondence.Refusal.NO_TICKET_WAITING] while the Ticket still waits. */
    fun switchTicket(daysPerMove: Int, done: (Delivery) -> Unit = {}) = run(null, done = done) { correspondence.switchTicket(daysPerMove) }

    /** Find an opponent on screen shows Ticket [secret]'s Switch to [daysPerMove] (PV61): its Unseen News goes. */
    fun offerShown(secret: String, daysPerMove: Int) = run(null, notify = false) { correspondence.offerShown(secret, daysPerMove) }

    /**
     * Reads the open Ticket now: Find an opponent on screen does, every [TICKET_POLL_MS] (PV28). It
     * never opens a Ticket, and while a cancel or a Switch waits it sends that ([Correspondence.readTicket]).
     * [done] gets what the Relay answered.
     */
    fun readTicket(done: (Delivery) -> Unit = {}) {
        if (correspondence.ticket?.open != true) return
        scope.launch {
            val delivery = correspondence.readTicket()
            publish()
            withContext(ui) { done(delivery) }
        }
    }

    /** The highest Ply [gameId]'s board has drawn at its latest Position (PV103), or null before this build drew it. */
    fun animatedPly(gameId: String): Int? = listOfNotNull(drawn[gameId], correspondence.animatedPly(gameId)).maxOrNull()

    /** [gameId]'s board drew Ply [ply] at its latest Position (PV103). */
    fun animated(gameId: String, ply: Int) {
        drawn.merge(gameId, ply, ::maxOf)
        run(null, notify = false) { correspondence.animated(gameId, ply) }
    }

    /** [gameId] has Unseen News (PV62): read before its board attends, which clears it. */
    fun unseen(gameId: String): Boolean = notifications?.data?.value?.unseenGames?.contains(gameId) == true

    /** [gameId]'s Unseen News includes the opponent's Move, not only an offer, an ask or a Reminder after it (PV103). */
    fun moveUnseen(gameId: String): Boolean = notifications?.data?.value?.moveGames?.contains(gameId) == true

    /** The one-time notice was shown (PV1). */
    fun noticeSeen() = run(null, notify = false) { correspondence.noticeSeen() }

    // ---- Inside -------------------------------------------------------------------------------

    private fun run(
        gameId: String?,
        clearChosen: Boolean = false,
        notify: Boolean = true,
        done: (Delivery) -> Unit = {},
        action: suspend () -> Delivery,
    ) {
        if (gameId != null) {
            if (gameId in states.value.sending) return
            states.update { it.copy(sending = it.sending + gameId) }
        }
        // A chosen Move stays on the board while it is sent (PV43), and goes in the same update that
        // publishes the answer: the Pending Entry or the log has it then, or the refusal took it back.
        fun finish(s: FriendState) = if (gameId == null) s else s.copy(sending = s.sending - gameId, chosen = if (clearChosen) s.chosen - gameId else s.chosen)
        scope.launch {
            val delivery = try {
                action()
            } catch (e: Throwable) {
                states.update(::finish)
                throw e
            }
            if (notify && gameId != null && delivery is Delivery.Refused) refusalNotice(gameId, delivery.reason)
            publish(afterUserAction = true, finish = ::finish)
            withContext(ui) { done(delivery) }
        }
    }

    /** A refusal the strip doesn't already show by its state gets its copy for a few seconds (W10). */
    private fun refusalNotice(gameId: String, reason: Refusal) {
        when (reason) {
            // Shown by the Game's own state: stopped, "Update Chess", or what rolled the entry back (a draw
            // offer, a Result), with its own notice for a claim or an offer.
            Refusal.HALTED, Refusal.NEEDS_UPDATE, Refusal.ROLLED_BACK -> {}
            // Also shown by publish when a sync finds it; a request shows it even for the same entry again.
            Refusal.REFEREE -> correspondence.game(gameId)?.refused?.let { notice(gameId, refusedCopy(it)) }
            Refusal.CANCEL_TOO_EARLY -> correspondence.game(gameId)?.cancelOpensAt
                ?.let { notice(gameId, UiCopy.cancelOpensIn(it - correspondence.serverNow())) }
                ?: notice(gameId, UiCopy.refusal(reason))
            else -> notice(gameId, UiCopy.refusal(reason, reach()))
        }
    }

    private fun refusedCopy(entry: Append) = if (entry.entryKind == EntryKind.MOVE) UiCopy.MOVE_REFUSED else UiCopy.refusal(Refusal.REFEREE)

    private fun notice(gameId: String, text: String) {
        val notice = Notice(text, ++noticeIds)
        states.update { it.copy(notices = it.notices + (gameId to notice)) }
        scope.launch {
            delay(NOTICE_MS)
            states.update { s -> if (s.notices[gameId] == notice) s.copy(notices = s.notices - gameId) else s }
        }
    }

    /**
     * The engine's Games into [state], a notice for each new rollback of a claim or an offer (W2, W4), and
     * the schedule. [finish] ends a user's request in the same update ([run]).
     */
    private fun publish(afterUserAction: Boolean = false, stopIdlePeriodic: Boolean = false, finish: (FriendState) -> FriendState = { it }) {
        // The Ticket before the Games: a pairing saved in between then shows as the Game with the old
        // Ticket, which is how the notifications tell Match found (PV52), never as neither. Read and
        // recorded under one lock, so the notifications hear snapshots in the order they were read: a
        // stale one after a fresh one would raise an offer already shown again (PV61).
        val games = synchronized(recording) {
            val ticket = correspondence.ticket
            correspondence.games.also { notifications?.record(it, ticket, correspondence.serverNow(), correspondence.contacts, correspondence.faxNumbersOn) }
        }
        synchronized(shownRollbacks) {
            for (game in games) {
                val rolled = game.rolledBack
                if (shownRollbacks.containsKey(game.gameId) && shownRollbacks[game.gameId] == rolled) continue
                shownRollbacks[game.gameId] = rolled
                when (rolled?.entryKind) {
                    EntryKind.CLAIM -> notice(game.gameId, UiCopy.NOT_YET)
                    EntryKind.DRAW_OFFER -> notice(game.gameId, UiCopy.OFFER_NOT_SENT)
                    else -> {}
                }
            }
            for (game in games) {
                val refused = game.refused
                if (shownRefusals.containsKey(game.gameId) && shownRefusals[game.gameId] == refused) continue
                shownRefusals[game.gameId] = refused
                if (refused != null) notice(game.gameId, refusedCopy(refused))
            }
            for (game in games) {
                if (!game.cancelLost) shownCancelLost -= game.gameId
                else if (shownCancelLost.add(game.gameId)) notice(game.gameId, UiCopy.MOVE_PLAYED)
            }
        }
        states.update { state ->
            val s = finish(state)
            s.copy(
                games = games,
                seats = correspondence.seats,
                ticket = correspondence.ticket,
                noticeShown = correspondence.noticeShown,
                reach = reach(),
                contacts = correspondence.contacts,
                playAgain = correspondence.playAgain(),
                exchangeAsked = correspondence.exchangeAsked(),
                faxNumbers = correspondence.faxNumbersOn,
                cancelServed = correspondence.cancelServed,
                finished = correspondence.finished,
                chosen = s.chosen.filterKeys { id -> games.any { it.gameId == id && it.yourMove } },
            )
        }
        liveOwner?.reconcile()
        // Read inside the update: publish runs on OkHttp's threads too, and a retried update must
        // not write a view read before another publish's.
        states.update {
            val view = liveOwner?.view
            it.copy(linked = view?.gameId?.takeIf { view.open }, live = view?.gameId?.takeIf { view.live })
        }
        schedule(afterUserAction, stopIdlePeriodic)
    }

    /**
     * W7: the periodic job only while some Game waits on the opponent, a Ticket waits, or (PV52) a
     * Deadline Reminder is still to give, at the adaptive cadence ([NotificationRules.cadence]); a
     * one-off job, after the user's own action, when something still waits to send. The jobs
     * themselves never enqueue the one-off job (LightWork replaces a running one); they return Retry
     * instead.
     */
    private fun schedule(afterUserAction: Boolean = false, stopIdlePeriodic: Boolean = false) {
        val games = correspondence.games
        val center = notifications
        val every = NotificationRules.cadence(
            games, correspondence.ticket, correspondence.serverNow(),
            reminders = center?.remindersOn == true, reminded = center?.reminded.orEmpty(),
        )
        synchronized(this) {
            if (every != null && every != periodicEvery) jobs.periodic(every)
            if (every == null && (periodicEvery != null || stopIdlePeriodic)) jobs.periodic(null)
            periodicEvery = every
        }
        if (afterUserAction && correspondence.unsent) jobs.soon()
    }

    companion object {
        /** How long a notice stays in the strip (W4: a rolled-back claim shows "Not yet" for 5 s). */
        const val NOTICE_MS = 5_000L

        /** Find an opponent on screen reads its Ticket this often (PV28), and an invite's page its invite (PV79, PV104); off screen, the periodic job does, every 15 minutes (PV52). */
        const val TICKET_POLL_MS = 15_000L

        private val owners = HashMap<String, FriendOwner>()

        /**
         * The process's owner for [filesDir], or null while the Relay URL is empty (W8): then nothing
         * of Play a friend exists, no client, no transport, no job.
         */
        fun of(
            filesDir: File,
            jobs: () -> SyncJobs,
            url: String = RelayConfig.url,
            online: () -> Boolean? = { null },
            notifier: () -> Notifier? = { null },
        ): FriendOwner? {
            if (url.isEmpty()) return null
            return synchronized(owners) {
                owners.getOrPut(filesDir.canonicalPath) {
                    WhatsNewOwner.of(filesDir) // before this store's first file: PV63
                    val dir = CorrespondenceStore.noBackupDir(filesDir)
                    val store = CorrespondenceStore(dir)
                    val http = OkHttpTransport.defaultClient()
                    val transport = ReachTransport(OkHttpTransport(url, http), online)
                    val client = RelayClient(transport)
                    val beta = BetaOwner.of(filesDir)
                    val correspondence = Correspondence(client, store, faxNumbers = { beta.isOn(BetaFeature.FAX_NUMBERS) }, history = HistoryStore(dir))
                    val live = OkHttpLiveConnector(url, http)
                    FriendOwner(
                        correspondence, jobs(), CoroutineScope(SupervisorJob() + Dispatchers.IO), live = live, reach = { transport.reach },
                        notifier = notifier(), notificationStore = NotificationStore(dir), feedback = client::feedback, beta = beta.on,
                    )
                }
            }
        }

        fun of(context: SealedLightContext): FriendOwner? =
            of(context.filesDir, { LightSyncJobs(context) }, online = { online(context) }, notifier = { LightNotifier(context.notifications) })

        /**
         * Whether the phone has a network, from light-sdk's [com.thelightphone.sdk.LightConnectivity]
         * (ACCESS_NETWORK_STATE, which Light's SDK libraries already merge into the APK; Chess declares
         * no permission for it), or null if it can't be read. It only chooses words (PV41).
         */
        private fun online(context: SealedLightContext): Boolean? = try {
            context.connectivity.currentStatus.isConnected
        } catch (e: RuntimeException) {
            null
        }
    }
}

/**
 * [Notifier] on light-sdk's `notifications` (PV52): `post` and `cancel`, the Tool's one notification,
 * never `schedule` (an alert wakes the screen). Nothing posts without POST_NOTIFICATIONS.
 */
class LightNotifier(private val notifications: LightNotifications) : Notifier {
    override fun granted(): Boolean = try {
        notifications.canPostNotifications()
    } catch (e: RuntimeException) {
        false
    }

    @SuppressLint("MissingPermission") // granted() is checked first; a SecurityException is caught all the same.
    override fun post(lines: NotificationText) {
        if (!granted()) return
        try {
            notifications.post(lines.title, lines.text)
        } catch (e: RuntimeException) {
            Log.w("Chess", "notification not posted", e)
        }
    }

    override fun cancel() {
        try {
            notifications.cancel()
        } catch (e: RuntimeException) {
            Log.w("Chess", "notification not cancelled", e)
        }
    }
}

/** The background sync's two LightWork jobs (W7) and their one body. */
object FriendJobs {
    /** At the adaptive cadence (PV52), only while some Game waits on the opponent (C2), a Ticket waits or a Deadline Reminder is to give. */
    const val PERIODIC = "friend-sync"

    /** Once, soon after the user's entry was saved and not sent, with Retry backoff (C8). */
    const val SEND = "friend-send"

    /** A finished sync: no file and no message for Light's Tool Manager (SDK 0.2.0's Success). */
    private val DONE = LightJobResult.Success(outputFilePath = null, message = null)

    /**
     * The jobs' body: the process's [FriendOwner] runs syncAll. With the Relay URL empty there is no
     * owner, and the job does nothing (and none is ever scheduled then, W8). The one-off job asks
     * LightWork to run again while something still waits to send.
     */
    suspend fun run(owner: FriendOwner?, periodic: Boolean): LightJobResult {
        if (owner == null) return DONE
        val report = try {
            owner.syncNow(periodicJob = periodic, fromJob = true)
        } catch (e: CancellationException) {
            // LightWork stopped the job: it ends as cancelled, not as a sync that failed. A
            // TimeoutCancellationException is one too, so a `withTimeout` around a request must catch
            // its own timeout as a failure (Retry, C8) before it gets here.
            throw e
        } catch (e: Exception) {
            Log.w("Chess", "background sync failed", e)
            return if (periodic) DONE else LightJobResult.Retry
        }
        return if (!periodic && report?.retry == true) LightJobResult.Retry else DONE
    }
}

@LightJob(FriendJobs.PERIODIC)
val friendSync: LightJobHandler = { context, _ -> FriendJobs.run(FriendOwner.of(context), periodic = true) }

@LightJob(FriendJobs.SEND)
val friendSend: LightJobHandler = { context, _ -> FriendJobs.run(FriendOwner.of(context), periodic = false) }
