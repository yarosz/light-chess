package com.yarosz.chess

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextField
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.designVerticalPxToSp
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.IncomingInvite
import com.yarosz.chess.correspondence.PlayAgain
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.correspondence.ExchangeAsk
import com.yarosz.chess.games.SideChoice
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.rules.Side
import kotlin.random.Random
import kotlinx.coroutines.delay

/**
 * The fax numbers pages (PV70; owner, 2026-12-08), each its own [FaxScreen] on the back stack: a
 * Game's question and "Name them", and the Fax numbers list, one Contact, its invite, the invite sent
 * and the invite received. The question turns into "Name them" on YES, and the invite into its Sent
 * page, in place, so back from either goes where the page was opened from.
 */
enum class FaxPage { EXCHANGE, NAME, LIST, CONTACT, INVITE, SENT, INCOMING }

/** The space between a question's notes, a page line's own padding ([MenuLine]). */
internal val NOTE_GAP = 8.dp

class FaxViewModel(
    private val friends: FriendOwner,
    startPage: FaxPage,
    val gameId: String?,
    val contactId: String?,
    private val clock: () -> Long = System::currentTimeMillis,
) : LightViewModel<FriendExit?>() {
    var page by mutableStateOf(startPage)
        private set

    /** The name typed on "Name them", null until the player types one. */
    var draft by mutableStateOf<String?>(null)

    var side by mutableStateOf(SideChoice.RANDOM)
    var days by mutableStateOf(Protocol.DEFAULT_DAYS_PER_MOVE)

    var confirmingForget by mutableStateOf(false)
        private set

    var busy by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    /** Whether this page is on screen with the Tool in front. */
    var onScreen by mutableStateOf(false)
        private set
    private var touchedAt = clock()

    /**
     * The Contact page's "Anna didn't answer", as the Contact was when the page first showed: showing
     * it clears the news (PV62), and the line stays while the page does.
     */
    var unanswered by mutableStateOf(false)
        private set
    private var firstShow = true

    /** The invite received as the page last showed it, kept while YES is sent so the page doesn't empty before the board opens. */
    var shownInvite: IncomingInvite? = null

    /** The user touched the page or turned the wheel: the screen counts as awake for 5 minutes (contradiction 4). */
    fun touched() {
        touchedAt = clock()
    }

    /** A first tap on Forget asks for a second, in place; the second forgets. */
    fun forgetTapped(): Boolean {
        touched()
        if (confirmingForget) return true
        confirmingForget = true
        return false
    }

    fun leaving() {
        confirmingForget = false
    }

    private fun refused(delivery: Delivery): String? =
        (delivery as? Delivery.Refused)?.let { UiCopy.refusal(it.reason, friends.state.value.reach) }

    /**
     * YES to the question: the offer is saved and sent, and "Name them" takes the page's place once it is
     * saved; a refusal ("Offer not sent" from a Relay before 3.2, "Not allowed now") stays on the
     * question, and the Menu keeps its row.
     */
    fun yes() {
        val id = gameId ?: return
        if (busy) return
        busy = true
        error = null
        friends.offerContact(id) { delivery ->
            busy = false
            when (friends.state.value.playAgain[id]) {
                PlayAgain.OFFERED, PlayAgain.CONTACT_MADE -> page = FaxPage.NAME
                else -> error = refused(delivery) ?: UiCopy.refusal(Refusal.NOT_ALLOWED)
            }
        }
    }

    /** INVITE: the open is saved and sent; the Sent page takes the page's place once it is held. */
    fun invite() {
        val id = contactId ?: return
        if (busy) return
        busy = true
        error = null
        val side = when (side) {
            SideChoice.WHITE -> Side.WHITE
            SideChoice.BLACK -> Side.BLACK
            SideChoice.RANDOM -> if (Random.nextBoolean()) Side.WHITE else Side.BLACK
        }
        friends.inviteContact(id, side, days) { delivery ->
            busy = false
            val state = friends.state.value
            val contact = state.contact(id)
            if (contact != null && (contact.opening != null || FaxNumbers.invitation(contact, state.games) != null)) {
                touched()
                page = FaxPage.SENT
            } else {
                error = refused(delivery)
            }
        }
    }

    fun cancel(done: () -> Unit) {
        val id = contactId ?: return
        if (busy) return
        busy = true
        error = null
        friends.cancelContactInvite(id) { delivery ->
            busy = false
            error = refused(delivery)
            if (error == null) done()
        }
    }

    /** YES to the invite received: [done] gets the Game it started. The page stays busy until then. */
    fun accept(done: (String) -> Unit) {
        val id = contactId ?: return
        if (busy) return
        busy = true
        error = null
        friends.acceptContactInvite(id) { delivery ->
            val game = (delivery as? Delivery.Done)?.game
            if (game != null) done(game.gameId) else error = refused(delivery) ?: UiCopy.SAVED
            busy = false
        }
    }

    fun forget(done: () -> Unit) {
        val id = contactId ?: return
        if (busy) return
        busy = true
        friends.deleteContact(id) { delivery ->
            busy = false
            error = refused(delivery)
            if (error == null) done()
        }
    }

    /**
     * The Sent page reads its invite every 15 seconds only while it is on screen, the Tool in front, the
     * screen awake (as Find an opponent reads its Ticket, PV28) and the invite still open.
     */
    val pollsInvite: Boolean get() = onScreen && page == FaxPage.SENT && clock() - touchedAt < PuzzleOwner.AWAKE_MS && waits()

    private fun waits(): Boolean {
        val state = friends.state.value
        val contact = contactId?.let(state::contact) ?: return false
        return FaxNumbers.sent(contact, state.games, friends.serverNow(), state.reach).waits
    }

    suspend fun pollInvite() {
        while (page != FaxPage.SENT || waits()) {
            delay(FriendOwner.TICKET_POLL_MS)
            pollOnce()
        }
    }

    /** One read of the Sent page's poll: this invite alone. */
    fun pollOnce() {
        if (pollsInvite) contactId?.let(friends::readOwnInvite)
    }

    /** On screen, the notification goes (PV52), and what the page shows is no longer Unseen News. */
    override fun onScreenShow(screen: SimpleLightScreen<FriendExit?>) = shown()

    fun shown() {
        onScreen = true
        touched()
        friends.attend(this, true)
        friends.sync()
        val first = firstShow
        firstShow = false
        when (page) {
            FaxPage.CONTACT -> contactId?.let { id ->
                unanswered = unanswered || friends.state.value.contact(id)?.unanswered == true
                friends.contactShown(id)
            }
            FaxPage.INCOMING -> contactId?.let(friends::contactInviteShown)
            // The question shown, from the board or the Menu, counts as asked for leaving any Game of its chain.
            FaxPage.EXCHANGE -> if (first) gameId?.let { id ->
                val answers = friends.state.value.playAgain[id] == PlayAgain.THEY_OFFERED
                friends.exchangeAsked(id, if (answers) ExchangeAsk.THEY_ASKED else ExchangeAsk.ON_LEAVING)
            }
            else -> {}
        }
    }

    override fun onScreenHide(screen: SimpleLightScreen<FriendExit?>) = hidden()

    fun hidden() {
        onScreen = false
        friends.attend(this, false)
    }

    override fun onAppPause() {
        onScreen = false
        friends.pause()
    }
}

class FaxScreen(
    sealedActivity: SealedLightActivity,
    private val startPage: FaxPage,
    private val gameId: String? = null,
    private val contactId: String? = null,
) : LightScreen<FriendExit?, FaxViewModel>(sealedActivity) {

    override val viewModelClass: Class<FaxViewModel>
        get() = FaxViewModel::class.java

    private val friends: FriendOwner by lazy { checkNotNull(FriendOwner.of(lightContext)) { "Play online is off" } }

    override fun createViewModel() = FaxViewModel(friends, startPage, gameId, contactId)

    /** Opens [page] for [contact] over this one; a Game it hands back leaves this page too. */
    private fun open(page: FaxPage, contact: String) {
        viewModel.leaving()
        navigateTo({ FaxScreen(it, page, contactId = contact) }) { exit -> if (exit?.open != null) pop(exit) }
    }

    /**
     * Whether this page has left: a page whose data vanished leaves by itself, and so may the action
     * that made it vanish (Forget, YES to an invite); only the first leaves, with its result.
     */
    private var popped = false

    private fun pop(result: FriendExit? = null) {
        if (popped) return
        popped = true
        if (result != null) goBack(result) else goBack()
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val state by friends.state.collectAsState()
        val now by produceState(friends.serverNow()) {
            while (true) {
                delay(30_000L)
                value = friends.serverNow()
            }
        }
        val vm = viewModel
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                when (vm.page) {
                    FaxPage.EXCHANGE -> Exchange(state)
                    FaxPage.NAME -> Name(state)
                    FaxPage.LIST -> List(state, now)
                    FaxPage.CONTACT -> Contact(state, now)
                    FaxPage.INVITE -> Invite(state)
                    FaxPage.SENT -> Sent(state, now)
                    FaxPage.INCOMING -> Incoming(state, now)
                }
            }
        }
    }

    /**
     * The question and "Name them" hand back a result however they close, NO and back included: a board
     * left by its back arrow waits for it to leave too (the SDK calls back only with a result).
     */
    private fun done() = pop(FriendExit())

    @Composable
    private fun TopBar(title: String, back: () -> Unit = { pop() }) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = back, contentDescription = UiCopy.BACK_DESCRIPTION),
            center = LightTopBarCenter.Text(title),
        )
    }

    /**
     * A question page's body (as Find an opponent's, PV61): the heading centred, its notes lightened
     * under it, their lines set as the one-time pages' ([NoticeLayout]) so the longest fits above YES and NO.
     */
    @Composable
    private fun ColumnScope.Question(heading: String, notes: List<String>) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp)) {
            Spacer(Modifier.weight(1f))
            LightText(text = heading, variant = LightTextVariant.Heading, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            for ((i, note) in notes.withIndex()) {
                LightText(
                    text = note,
                    variant = LightTextVariant.Copy,
                    lighten = true,
                    lineHeight = (NoticeLayout.DESIGN_PX * NoticeLayout.LINE_HEIGHT).designVerticalPxToSp(),
                    modifier = Modifier.fillMaxWidth().padding(top = if (i == 0) QUESTION_GAP else NOTE_GAP),
                )
            }
            Spacer(Modifier.weight(2f))
        }
    }

    @Composable
    private fun YesNo(yes: () -> Unit, no: () -> Unit) {
        ActionBar(listOf(StripButton(UiCopy.YES, UiCopy.YES, onClick = yes), StripButton(UiCopy.NO, UiCopy.NO, onClick = no)))
    }

    /** "Exchange fax numbers with 6RSV?": YES offers and asks for a name; NO and back are "not now", and nothing is sent. */
    @Composable
    private fun ColumnScope.Exchange(state: FriendState) {
        val vm = viewModel
        val game = gameId?.let(state::game)
        if (game == null) {
            LaunchedEffect(Unit) { done() }
            return
        }
        val page = Exchange.page(game.label, Exchange.question(state.playAgain[game.gameId]), vm.error)
        TopBar(game.label, ::done)
        Question(page.heading, page.notes)
        val yes = if (vm.busy) UiCopy.SENDING else UiCopy.YES
        ActionBar(listOf(StripButton(yes, yes, enabled = !vm.busy, onClick = vm::yes), StripButton(UiCopy.NO, UiCopy.NO, onClick = ::done)))
    }

    /** "Name them": the name this phone keeps for the Contact; back keeps the Opponent Label. */
    @Composable
    private fun ColumnScope.Name(state: FriendState) {
        val vm = viewModel
        val game = gameId?.let(state::game)
        if (game == null) {
            LaunchedEffect(Unit) { done() }
            return
        }
        TopBar(UiCopy.NAME_THEM, ::done)
        LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
            MenuLine(UiCopy.whoIs(game.label), lighten = true)
            LightTextField(
                label = "",
                value = vm.draft ?: "",
                placeholder = game.label,
                onClick = {
                    editText(title = UiCopy.NAME_THEM, text = vm.draft ?: "", singleLine = true, submitLabel = ActionBarLayout.label(UiCopy.SAVE)) { result ->
                        if (result is LightTextEditResult.Submitted) vm.draft = result.text
                    }
                },
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
        ActionBar(
            listOf(
                StripButton(UiCopy.SAVE, UiCopy.SAVE) {
                    vm.draft?.takeIf { it.isNotBlank() }?.let { friends.nameExchange(game.gameId, it) }
                    done()
                },
            ),
        )
    }

    @Composable
    private fun ColumnScope.List(state: FriendState, now: Long) {
        TopBar(UiCopy.FAX_NUMBERS)
        LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
            MenuRow(UiCopy.ADD_SOMEONE, lighten = state.full) {
                navigateTo({ FriendScreen(it, FriendPage.CODE) }) { exit -> if (exit?.open != null) pop(exit) }
            }
            if (state.full) MenuLine(FaxNumbers.capLine(state.contacts, state.games), lighten = true)
            for (row in FaxNumbers.list(state.contacts, state.games, now, state.reach)) {
                MenuRow(row.text, description = row.description) {
                    open(if (row.tap == FaxTap.INCOMING) FaxPage.INCOMING else FaxPage.CONTACT, row.contactId)
                }
            }
            Spacer(Modifier.padding(top = Rows.GAP))
            MenuLine(if (state.contacts.isEmpty()) UiCopy.FAX_NOBODY else UiCopy.FAX_NOTE, lighten = true)
        }
    }

    /** One Contact: invite, rename, forget in place, and when they first played. */
    @Composable
    private fun ColumnScope.Contact(state: FriendState, now: Long) {
        val vm = viewModel
        val contact = contactId?.let(state::contact)
        if (contact == null) {
            LaunchedEffect(Unit) { pop() }
            return
        }
        TopBar(contact.name)
        LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
            MenuItems(FaxNumbers.contactPage(contact, state.games, now, vm.confirmingForget, state.reach, unanswered = vm.unanswered)) { entry ->
                when (entry) {
                    ContactEntry.INVITE -> open(FaxPage.INVITE, contact.id)
                    ContactEntry.SENT -> open(FaxPage.SENT, contact.id)
                    ContactEntry.INCOMING -> open(FaxPage.INCOMING, contact.id)
                    ContactEntry.RENAME -> {
                        vm.leaving()
                        editText(title = UiCopy.RENAME, text = contact.name, singleLine = true, submitLabel = ActionBarLayout.label(UiCopy.SAVE)) { result ->
                            if (result is LightTextEditResult.Submitted) friends.renameContact(contact.id, result.text)
                        }
                    }
                    ContactEntry.FORGET -> if (vm.forgetTapped()) vm.forget { pop() }
                }
            }
            vm.error?.let { MenuLine(it, lighten = true) }
        }
    }

    /** "Invite Anna": Play as and Days per move, as a code Game's, then INVITE. */
    @Composable
    private fun ColumnScope.Invite(state: FriendState) {
        val vm = viewModel
        val contact = contactId?.let(state::contact)
        if (contact == null) {
            LaunchedEffect(Unit) { pop() }
            return
        }
        TopBar(UiCopy.inviteTitle(contact.name))
        LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
            MenuLine(UiCopy.PLAY_AS)
            MenuChoices(listOf(UiCopy.WHITE, UiCopy.BLACK, UiCopy.RANDOM), vm.side.ordinal) { vm.side = SideChoice.entries[it] }
            MenuLine(UiCopy.DAYS_PER_MOVE)
            MenuChoices(Protocol.DAYS_PER_MOVE.map { "$it" }, Protocol.DAYS_PER_MOVE.indexOf(vm.days)) { vm.days = Protocol.DAYS_PER_MOVE[it] }
            val error = vm.error ?: FaxNumbers.capLine(state.contacts, state.games).takeIf { state.full }
            if (error != null) MenuLine(error, lighten = true)
        }
        val label = if (vm.busy) UiCopy.SENDING else UiCopy.INVITE
        ActionBar(listOf(StripButton(label, label, enabled = !vm.busy && !state.full) { vm.invite() }))
    }

    /** The invite sent: "Waiting for Anna", "Expires in 48h", CANCEL; "Anna didn't answer" once it lapsed. Accepted, it opens the board. */
    @Composable
    private fun ColumnScope.Sent(state: FriendState, now: Long) {
        val vm = viewModel
        val contact = contactId?.let(state::contact)
        if (contact == null) {
            LaunchedEffect(Unit) { pop() }
            return
        }
        val secret = openedSecret(state)
        val started = state.games.firstOrNull { it.seat.secret == secret && it.startedAt != null }
        LaunchedEffect(started?.gameId) { started?.let { pop(FriendExit(it.gameId)) } }
        // Read while the page waits (PV28's rule), so a yes opens the board here.
        LaunchedEffect(Unit) { vm.pollInvite() }
        val sent = FaxNumbers.sent(contact, state.games, now, state.reach)
        TopBar(contact.name)
        Column(Modifier.weight(1f).fillMaxWidth()) {
            for (line in sent.lines) MenuLine(line, lighten = line != sent.lines.first())
            vm.error?.let { MenuLine(it, lighten = true) }
        }
        if (sent.cancellable) {
            val label = if (vm.busy) UiCopy.SENDING else UiCopy.CANCEL
            ActionBar(listOf(StripButton(label, UiCopy.CANCEL_DESCRIPTION, enabled = !vm.busy) { vm.cancel { pop() } }))
        }
    }

    /** The seat secret of this phone's invite the Sent page shows, so the Game it starts is told from older ones. */
    private var sentSecret: String? = null

    private fun openedSecret(state: FriendState): String? {
        val contact = contactId?.let(state::contact) ?: return sentSecret
        val secret = contact.opening?.secret ?: FaxNumbers.invitation(contact, state.games)?.seat?.secret
        if (secret != null) sentSecret = secret
        return sentSecret
    }

    /** The invite received: "Play Mira at 3 days per move?" YES starts the Game; NO says no, and Mira isn't told. */
    @Composable
    private fun ColumnScope.Incoming(state: FriendState, now: Long) {
        val vm = viewModel
        val contact = contactId?.let(state::contact)
        // YES takes the invite away before the board opens: the page keeps it until then.
        val invite = contact?.let { FaxNumbers.incoming(it, now) }?.also { vm.shownInvite = it } ?: vm.shownInvite.takeIf { vm.busy }
        if (contact == null || invite == null) {
            LaunchedEffect(Unit) { pop() }
            return
        }
        TopBar(contact.name)
        Question(UiCopy.playAt(contact.name, invite.daysPerMove), listOfNotNull(UiCopy.youPlay(invite.side, invite.expiresAt - now), vm.error))
        YesNo(
            yes = { vm.accept { pop(FriendExit(it)) } },
            no = {
                friends.declineContactInvite(contact.id)
                pop()
            },
        )
    }
}
