package com.yarosz.chess

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.board.menuMark
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.LogCodes
import com.yarosz.chess.correspondence.OpenTicket
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.correspondence.Stage
import com.yarosz.chess.games.SideChoice
import com.yarosz.chess.relay.InviteCodes
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.rules.Side
import kotlin.random.Random
import kotlinx.coroutines.delay

/**
 * The Play a friend pages that aren't the list or a board (W6). Each is its own [FriendScreen] on the
 * back stack, so system back pops one level (S3, N6); only New game turns into its invite in place.
 */
enum class FriendPage(val title: String) {
    FIND(UiCopy.FIND_OPPONENT),
    CODE(UiCopy.SHARE_OR_ENTER_CODE),
    NEW(UiCopy.NEW_GAME),
    INVITE(UiCopy.INVITE),
    ENTER_CODE(UiCopy.JOIN_GAME),
    MENU(UiCopy.MENU_TITLE),
    MOVES(UiCopy.MOVES),
}

/**
 * Join game (LD5). The page acts on the step from composition, never inside editText's callback: the
 * SDK's fallback editor reports its result before it closes, so an editor opened from the callback
 * would be closed with it.
 */
sealed interface JoinStep {
    data class Editing(val title: String, val text: String) : JoinStep
    data object Open : JoinStep
    data object Sending : JoinStep
    data class Done(val exit: FriendExit?) : JoinStep
}

/** A second tap a page waits for (G2, W6, B5, PV81, PV101): cancel the invite, hide or remove the Game, resign, cancel the Game. */
enum class FriendConfirm { CANCEL, HIDE, REMOVE, RESIGN, CANCEL_GAME }

class FriendViewModel(
    private val friends: FriendOwner,
    startPage: FriendPage,
    startGame: String?,
    private val clock: () -> Long = System::currentTimeMillis,
) : LightViewModel<FriendExit?>() {
    /** The page on screen: New game becomes its invite once the code is made, so back from the invite goes to the list (N6). */
    var page by mutableStateOf(startPage)
        private set
    var gameId by mutableStateOf(startGame)
        private set

    var side by mutableStateOf(SideChoice.WHITE)
    var days by mutableStateOf(Protocol.DEFAULT_DAYS_PER_MOVE)

    /** Whether this page is on screen with the Tool in front. */
    var onScreen by mutableStateOf(false)
        private set
    private var touchedAt = clock()

    /** The user touched the page or turned the wheel: the screen counts as awake for 5 minutes (contradiction 4). */
    fun touched() {
        touchedAt = clock()
    }

    /**
     * PV28: Find an opponent reads its Ticket every 15 seconds only while it is on screen, the Tool in
     * front and the screen awake (contradiction 4, as a Game's board polls); otherwise the hourly job does.
     */
    val pollsTicket: Boolean get() = watched && page == FriendPage.FIND

    /** PV104: the invite page reads its invite by the same rule, until the friend joins or a cancel waits to send. */
    private val pollsInvite: Boolean
        get() {
            val game = gameId?.let(friends.state.value::game) ?: return false
            return watched && page == FriendPage.INVITE && game.stage == Stage.WAITING && game.halt == null && game.invite?.cancelling != true
        }

    private val watched: Boolean get() = onScreen && clock() - touchedAt < PuzzleOwner.AWAKE_MS

    suspend fun poll() {
        while (true) {
            delay(FriendOwner.TICKET_POLL_MS)
            pollOnce()
        }
    }

    /** One read of the poll. A Ticket's that the Relay answered clears an error the Ticket has moved past ("ChessFax can't be reached" on a send the read repeated). */
    fun pollOnce() {
        if (pollsTicket) friends.readTicket { if (it is Delivery.Done) findError = null }
        if (pollsInvite) gameId?.let(friends::readInvite)
    }

    /**
     * The secret of the Ticket this page showed waiting, or sent and saw paired in the Relay's answer:
     * once a Game holds it as its seat secret, the page opens that Game.
     */
    private var waitingFor: String? = null

    /**
     * The Game to open because the Matchmaker paired the Ticket this page showed waiting or sent, or
     * null. A Ticket paired while the page was closed (by the hourly job) opens nothing: its Game is on
     * the list.
     */
    fun paired(state: FriendState): String? {
        state.ticket?.takeIf { it.open }?.let { waitingFor = it.secret }
        val secret = waitingFor ?: return null
        return state.games.firstOrNull { it.seat.secret == secret }?.gameId
    }

    /** The Game to open because the friend took the Seat while this page shows its invite (W6, PV104), or null. */
    fun joined(state: FriendState): String? =
        gameId?.takeIf { onScreen && page == FriendPage.INVITE && (state.game(it)?.stage ?: Stage.WAITING) != Stage.WAITING }

    /** A refused request's words, an unanswered one's by what the last request came to (PV41). */
    private fun refused(delivery: Delivery): String? =
        (delivery as? Delivery.Refused)?.let { UiCopy.refusal(it.reason, friends.state.value.reach) }

    var creating by mutableStateOf(false)
        private set

    var createError by mutableStateOf<String?>(null)
        private set

    var confirming by mutableStateOf<FriendConfirm?>(null)
        private set

    /**
     * A first tap asks for a second (true on the second, which acts). As with Resign against the
     * computer, the ask stands until the second tap or another page.
     */
    fun confirm(what: FriendConfirm): Boolean {
        if (confirming == what) {
            confirming = null
            return true
        }
        confirming = what
        return false
    }

    /** Another page opens over this one: a pending second tap is dropped. */
    fun leaving() {
        confirming = null
    }

    fun create() {
        touched()
        if (creating) return
        creating = true
        createError = null
        val side = when (side) {
            SideChoice.WHITE -> Side.WHITE
            SideChoice.BLACK -> Side.BLACK
            SideChoice.RANDOM -> if (Random.nextBoolean()) Side.WHITE else Side.BLACK
        }
        friends.create(side, days) { delivery ->
            creating = false
            val game = (delivery as? Delivery.Done)?.game
            if (game != null) {
                gameId = game.gameId
                confirming = null
                page = FriendPage.INVITE
            } else {
                createError = refused(delivery)
            }
        }
    }

    var finding by mutableStateOf(false)
        private set

    var findError by mutableStateOf<String?>(null)
        private set

    /**
     * Find an opponent: a Ticket at [days], or the open one sent again. A pairing opens the board
     * ([paired]), one in the Relay's first answer too, when the page never showed the Ticket waiting.
     */
    fun find() {
        touched()
        if (finding) return
        finding = true
        findError = null
        friends.findOpponent(days) { delivery ->
            (delivery as? Delivery.Done)?.game?.let { waitingFor = it.seat.secret }
            finding = false
            findError = refused(delivery)
        }
    }

    /** What the user did with Ticket [secret]'s offer of a Switch to [days] on this page: [open] the question, or "not now". */
    private data class Answer(val secret: String, val days: Int, val open: Boolean) {
        fun about(ticket: OpenTicket, days: Int?) = secret == ticket.secret && this.days == days
    }

    /** Page-local and never saved (owner, 2026-12-08): NO and Back both mean "not now". */
    private var answer by mutableStateOf<Answer?>(null)

    /**
     * The days Find an opponent asks about now, or null for the waiting page: the open Ticket's
     * offered Switch, while the user opened its question, or while it is unseen and they haven't
     * said "not now" to it. The one place the page decides; an answer about another Ticket or other
     * days counts for nothing.
     */
    fun question(ticket: OpenTicket?): Int? {
        val offer = ticket?.switchDays ?: return null
        val mine = answer?.takeIf { it.about(ticket, offer) }
        return offer.takeIf { mine?.open ?: (ticket.newOffer == offer) }
    }

    /** The waiting page's "Someone is waiting at [days]" row: asks its question again, while that offer stands. */
    fun ask(ticket: OpenTicket?, days: Int) {
        touched()
        if (ticket == null || ticket.switchDays != days) return
        answer = Answer(ticket.secret, days, open = true)
    }

    /**
     * NO, or the top bar's back arrow on the question: the offer stays, seen, as the waiting page's
     * row. Nothing is saved or sent. False with no question showing, where the arrow leaves the page.
     */
    fun notNow(ticket: OpenTicket?): Boolean {
        touched()
        val days = question(ticket) ?: return false
        answer = Answer(ticket!!.secret, days, open = false)
        return true
    }

    /**
     * YES: plays at [days], the days the question showed (PV61). The question stays until the Switch
     * is answered: a pairing opens the board; a refusal shows under the Ticket, which still waits.
     */
    fun switchTicket(days: Int) {
        touched()
        findError = null
        friends.switchTicket(days) { delivery ->
            findError = refused(delivery)
            if (findError != null) answer = null
        }
    }

    fun cancelFind() {
        touched()
        findError = null
        friends.cancelFind { delivery -> findError = refused(delivery)?.takeIf { (delivery as Delivery.Refused).reason != Refusal.ALREADY_MATCHED } }
    }

    var join by mutableStateOf<JoinStep>(JoinStep.Editing(UiCopy.JOIN_GAME, ""))
        private set

    fun editorOpened() {
        join = JoinStep.Open
    }

    fun answered(result: LightTextEditResult) {
        if (result !is LightTextEditResult.Submitted) {
            join = JoinStep.Done(null)
            return
        }
        val typed = result.text
        if (InviteCodes.normalize(typed) == null) {
            join = JoinStep.Editing(UiCopy.refusal(Refusal.BAD_CODE), typed)
            return
        }
        join = JoinStep.Sending
        friends.redeem(typed) { delivery ->
            val game = (delivery as? Delivery.Done)?.game
            join = if (game != null) {
                JoinStep.Done(FriendExit(game.gameId))
            } else {
                JoinStep.Editing(refused(delivery) ?: UiCopy.JOIN_GAME, typed)
            }
        }
    }


    /** W7: Play a friend on screen syncs. */
    override fun onScreenShow(screen: SimpleLightScreen<FriendExit?>) = shown()

    fun shown() {
        onScreen = true
        touched()
        if (page == FriendPage.FIND) friends.attend(this, true, NotificationData.TICKET)
        friends.sync()
    }

    override fun onScreenHide(screen: SimpleLightScreen<FriendExit?>) = hidden()

    fun hidden() {
        onScreen = false
        friends.attend(this, false)
    }

    /**
     * Find an opponent displays [ticket] on screen: an offer not yet seen is asked straight away and
     * is seen from then on (PV61), unless the user already said "not now" to it here. An open
     * question whose offer is no longer the head is forgotten, so it never comes back unasked.
     */
    fun displayed(ticket: OpenTicket) {
        if (!onScreen || page != FriendPage.FIND) return
        val offer = ticket.newOffer
        if (offer == null) {
            if (answer?.about(ticket, ticket.switchDays) == false) answer = null
            return
        }
        if (answer?.about(ticket, offer) != true) answer = Answer(ticket.secret, offer, open = true)
        friends.offerShown(ticket.secret, offer)
    }

    /** Over a Game's board (its Menu, Moves), only this page hears the pause: the socket closes now (U1). The Ticket poll stops too. */
    override fun onAppPause() {
        onScreen = false
        friends.pause()
    }
}

/** Calls [touched] for every touch inside, before the buttons get it, and takes none from them. */
private fun Modifier.onAnyTouch(touched: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial)
            touched()
        }
    }
}

/** The space between Find an opponent's question and its note, as in the owner's mock (PV61). */
internal val QUESTION_GAP: Dp = 24.dp

/**
 * [overBoard]: the page was opened from the Game's board, so its Menu ends with Pieces (N17); from the
 * invite page or the Play a friend list, which draw no board, it has none.
 */
class FriendScreen(
    sealedActivity: SealedLightActivity,
    private val startPage: FriendPage,
    private val startGame: String? = null,
    private val overBoard: Boolean = false,
) : LightScreen<FriendExit?, FriendViewModel>(sealedActivity) {

    override val viewModelClass: Class<FriendViewModel>
        get() = FriendViewModel::class.java

    private val friends: FriendOwner by lazy { checkNotNull(FriendOwner.of(lightContext)) { "Play a friend is off" } }

    /** For the Piece Set only: it is kept in `puzzles.json` and every board draws it (P2, M1, N17). */
    private val puzzles: PuzzleOwner by lazy { PuzzleOwner.of(lightContext.filesDir, lightContext::readAsset) }

    /** A finished Game's Log code (PV39), from the Tool's word list. */
    private val logCodes: LogCodes? by lazy { LogCodes.shared(lightContext::readAsset) }

    override fun createViewModel() = FriendViewModel(friends, startPage, startGame)

    /** Opens [page] for this page's Game over this one; an exit it hands back leaves this page too. */
    private fun open(page: FriendPage) {
        viewModel.leaving()
        val id = viewModel.gameId
        navigateTo({ FriendScreen(it, page, id) }) { exit -> if (exit != null) goBack(exit) }
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val state by friends.state.collectAsState()
        val vm = viewModel
        val page = vm.page
        val game = vm.gameId?.let(state::game)
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                when (page) {
                    FriendPage.INVITE -> if (game != null) Invite(game, state) else LaunchedEffect(Unit) { goBack(FriendExit()) }
                    FriendPage.ENTER_CODE -> EnterCode()
                    FriendPage.FIND -> {
                        // The arrow alone says "not now" to the question: goBack() itself must stay an
                        // exit, since the page's own goBack on a pairing goes through the same call.
                        PageTopBar(page) { if (!vm.notNow(friends.state.value.ticket)) goBack() }
                        Find(state)
                    }
                    else -> {
                        PageTopBar(page, title = if (page == FriendPage.CODE && state.faxNumbers) UiCopy.ADD_SOMEONE else page.title)
                        Scrolling {
                            when (page) {
                                FriendPage.CODE -> {
                                    val fax = state.faxNumbers
                                    MenuRow(if (fax) UiCopy.GIVE_CODE else UiCopy.CREATE_CODE) { open(FriendPage.NEW) }
                                    MenuRow(if (fax) UiCopy.ENTER_THEIR_CODE else UiCopy.JOIN_GAME) { open(FriendPage.ENTER_CODE) }
                                    if (fax) {
                                        Spacer(Modifier.padding(top = Rows.GAP))
                                        MenuLine(UiCopy.ADD_NOTE, lighten = true)
                                    }
                                }
                                FriendPage.NEW -> NewGame()
                                FriendPage.MENU -> if (game != null) GameMenu(game, state, puzzles.pieceSet.collectAsState().value.takeIf { overBoard })
                                FriendPage.MOVES -> game?.log?.let { MoveList(it.game) }
                                else -> {}
                            }
                        }
                        if (page == FriendPage.NEW) NewGameBar()
                    }
                }
            }
        }
    }

    /** A page's body under its top bar, scrolled by touch; a page that turns into another starts at its top. */
    @Composable
    private fun ColumnScope.Scrolling(content: @Composable ColumnScope.() -> Unit) {
        val scrollState = rememberScrollState()
        LaunchedEffect(viewModel.page) { scrollState.scrollTo(0) }
        LightScrollView(Modifier.weight(1f).fillMaxWidth(), scrollState = scrollState, content = content)
    }

    /** A page's LightOS top bar: the back arrow, its title, and the Menu mark where it has one ([menu], E1, LD3). */
    @Composable
    private fun PageTopBar(page: FriendPage, menu: StripButton? = null, title: String = page.title, back: () -> Unit = { goBack() }) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = back, contentDescription = UiCopy.BACK_DESCRIPTION),
            center = LightTopBarCenter.Text(title),
            rightButton = menu?.let { menuMark(it) },
        )
    }

    /**
     * Find an opponent (v2): Days per move and the note, then FIND OPPONENT in the bar; while the
     * Ticket waits, [WaitingPage]: its question, or its lines. The Ticket is read every 15 s while the
     * page shows and the screen is awake (PV28); a pairing of the Ticket this page showed waiting opens
     * the Game's board. The offered Switch shown here, with the Tool in front, is no longer Unseen News
     * (PV61); NO and the top bar's back arrow close its question and leave it as the waiting page's row.
     */
    @Composable
    private fun ColumnScope.Find(state: FriendState) {
        val vm = viewModel
        val paired = vm.paired(state)
        LaunchedEffect(paired) { if (paired != null) goBack(FriendExit(paired)) }
        LaunchedEffect(Unit) { vm.poll() }
        val now by produceState(friends.serverNow()) {
            while (true) {
                delay(30_000L)
                value = friends.serverNow()
            }
        }
        val ticket = state.ticket?.takeIf { it.open }
        if (ticket != null) LaunchedEffect(ticket.secret, ticket.newOffer, ticket.switchDays, vm.onScreen) { vm.displayed(ticket) }
        val waiting = ticket?.let { WaitingPage.of(it, now, state.reach, vm.findError, asking = vm.question(it) != null) }
        when (waiting) {
            is WaitingPage.Question -> Question(waiting)
            is WaitingPage.Waiting -> Scrolling {
                for (line in waiting.lines) when (line) {
                    is FindRow -> MenuRow(line.text, description = line.description) { vm.ask(friends.state.value.ticket, line.days) }
                    is FindLine -> MenuLine(line.text, line.lighten)
                }
            }
            null -> Scrolling {
                MenuLine(UiCopy.DAYS_PER_MOVE)
                MenuChoices(Protocol.DAYS_PER_MOVE.map { "$it" }, Protocol.DAYS_PER_MOVE.indexOf(vm.days)) {
                    vm.touched()
                    vm.days = Protocol.DAYS_PER_MOVE[it]
                }
                MenuLine(UiCopy.FIND_NOTE, lighten = true)
                val error = vm.findError ?: UiCopy.NO_OPPONENT.takeIf { state.ticket?.expired == true }
                if (error != null) MenuLine(error, lighten = true)
            }
        }
        FindBar(state, waiting)
    }

    /**
     * Find an opponent's question (owner, 2026-12-08): `Heading`, the size of Home's rows, centred,
     * with its lightened note under it, set a third of the way down the body as in the owner's mock.
     */
    @Composable
    private fun ColumnScope.Question(question: WaitingPage.Question) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp)) {
            Spacer(Modifier.weight(1f))
            LightText(text = question.text, variant = LightTextVariant.Heading, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            LightText(
                text = question.note,
                variant = LightTextVariant.Copy,
                lighten = true,
                align = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = QUESTION_GAP),
            )
            Spacer(Modifier.weight(2f))
        }
    }

    /** Find an opponent's bar (LD3): FIND OPPONENT, or once a Ticket waits its [WaitingPage]'s buttons. */
    @Composable
    private fun FindBar(state: FriendState, waiting: WaitingPage?) {
        val vm = viewModel
        val ticket = state.ticket
        val buttons = if (ticket != null && waiting != null) {
            waiting.buttons.map { button ->
                StripButton(button.label, button.description) {
                    when (button.action) {
                        FindTap.RETRY -> if (ticket.cancelling) vm.cancelFind() else vm.find()
                        FindTap.CANCEL -> vm.cancelFind()
                        FindTap.YES -> (waiting as? WaitingPage.Question)?.let { vm.switchTicket(it.days) }
                        FindTap.NO -> vm.notNow(friends.state.value.ticket)
                    }
                }
            }
        } else {
            val label = if (vm.finding) UiCopy.SENDING else UiCopy.FIND
            listOf(StripButton(label, label, enabled = !vm.finding) { vm.find() })
        }
        ActionBar(buttons)
    }

    /** New game (W6): Play as, Days per move (1 / 3 / 7, default 3, C2); Create code is in its bar (LD3). */
    @Composable
    private fun NewGame() {
        val vm = viewModel
        MenuLine(UiCopy.PLAY_AS)
        MenuChoices(listOf(UiCopy.WHITE, UiCopy.BLACK, UiCopy.RANDOM), vm.side.ordinal) { vm.side = SideChoice.entries[it] }
        MenuLine(UiCopy.DAYS_PER_MOVE)
        MenuChoices(Protocol.DAYS_PER_MOVE.map { "$it" }, Protocol.DAYS_PER_MOVE.indexOf(vm.days)) { vm.days = Protocol.DAYS_PER_MOVE[it] }
        vm.createError?.let { MenuLine(it, lighten = true) }
    }

    /** New game's bar (LD3): Create code, "Sending" and lightened while it is sent (W6). */
    @Composable
    private fun NewGameBar() {
        val vm = viewModel
        val label = if (vm.creating) UiCopy.SENDING else UiCopy.CREATE_CODE
        ActionBar(listOf(StripButton(label, label, enabled = !vm.creating) { vm.create() }))
    }

    /**
     * The invite (W6, G2): the code as ABCD-EFGH, the largest text on the page and alone on its line (in
     * LightOS Subtitle: Title is too wide for nine characters on the LP3),
     * the note below it, then the status, lightened (LD3); the Menu mark in the top bar (N4, E1) and
     * Cancel or Retry in LightOS's bottom bar (LD3). The invite is read every 15 s while the page shows, so
     * once the friend takes the Seat, the board opens (PV104).
     */
    @Composable
    private fun Invite(game: CorrespondenceGame, state: FriendState) {
        val vm = viewModel
        val now by produceState(friends.serverNow()) {
            while (true) {
                delay(30_000L)
                value = friends.serverNow()
            }
        }
        val joined = vm.joined(state)
        LaunchedEffect(joined) { if (joined != null) goBack(FriendExit(joined)) }
        LaunchedEffect(Unit) { vm.poll() }
        val code = game.invite?.code
        val strip = FriendStrip.invite(game, now, vm.confirming == FriendConfirm.CANCEL, state.notices[game.gameId]?.text, state.reach)
        Column(Modifier.fillMaxSize().onAnyTouch(vm::touched)) {
            PageTopBar(FriendPage.INVITE, StripButton(UiCopy.MENU_DESCRIPTION) { open(FriendPage.MENU) }.takeIf { strip.menu })
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp).padding(top = 24.dp)) {
                if (code != null) {
                    LightText(
                        text = InviteCodes.display(code),
                        variant = LightTextVariant.Subtitle,
                        align = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    )
                    LightText(text = UiCopy.CODE_NOTE, variant = LightTextVariant.Copy, lighten = true, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                } else {
                    LightText(text = UiCopy.friendRow(game.label, UiCopy.REMATCH_SENT), variant = LightTextVariant.Copy, modifier = Modifier.fillMaxWidth())
                }
                LightText(
                    text = strip.status,
                    variant = LightTextVariant.Copy,
                    lighten = true,
                    align = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                )
            }
            val buttons = strip.buttons.map { button ->
                StripButton(button.label, button.description) {
                    when (button) {
                        FriendButton.CANCEL -> if (vm.confirm(FriendConfirm.CANCEL)) friends.cancelInvite(game.gameId)
                        FriendButton.RETRY -> friends.cancelInvite(game.gameId)
                        else -> {}
                    }
                }
            }
            if (buttons.isNotEmpty()) ActionBar(buttons)
        }
    }

    @Composable
    private fun EnterCode() {
        val vm = viewModel
        val step = vm.join
        LaunchedEffect(step) {
            when (step) {
                is JoinStep.Editing -> {
                    vm.editorOpened()
                    editText(title = step.title, text = step.text, singleLine = true, submitLabel = ActionBarLayout.label(UiCopy.JOIN), onResult = vm::answered)
                }
                is JoinStep.Done -> goBack(step.exit)
                JoinStep.Open, JoinStep.Sending -> {}
            }
        }
        PageTopBar(FriendPage.ENTER_CODE)
        if (step == JoinStep.Sending) {
            LightText(
                text = UiCopy.SENDING,
                variant = LightTextVariant.Copy,
                lighten = true,
                align = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 24.dp),
            )
        }
    }

    private fun rename(game: CorrespondenceGame) {
        viewModel.leaving()
        editText(title = UiCopy.RENAME, text = game.label, singleLine = true, submitLabel = ActionBarLayout.label(UiCopy.SAVE)) { result ->
            if (result is LightTextEditResult.Submitted) friends.rename(game.gameId, result.text)
        }
    }

    /**
     * The Correspondence Game's Menu, or an invite's (N5, N17): this Game's actions, from [FriendMenu],
     * then Pieces over the board ([pieceSet] non-null). Moves and Rename open as their own screens (N6).
     */
    @Composable
    private fun GameMenu(game: CorrespondenceGame, state: FriendState, pieceSet: PieceSet?) {
        val vm = viewModel
        val id = game.gameId
        MenuItems(FriendMenu.of(game, state, vm.confirming, pieceSet, logCodes, now = friends.serverNow())) { entry ->
            when (entry) {
                FriendMenuEntry.EXCHANGE -> {
                    vm.leaving()
                    navigateTo({ FaxScreen(it, FaxPage.EXCHANGE, gameId = id) })
                }
                FriendMenuEntry.SEND_AND_OFFER_DRAW -> {
                    friends.send(id, offerDraw = true)
                    goBack()
                }
                FriendMenuEntry.OFFER_DRAW -> {
                    friends.offerDraw(id)
                    goBack()
                }
                // Cancelled, the Game is gone for both Seats: back to Play online, as Hide game goes (PV81).
                FriendMenuEntry.CANCEL_GAME -> if (vm.confirm(FriendConfirm.CANCEL_GAME)) {
                    friends.cancelGame(id) { if (it is Delivery.Done) goBack(FriendExit()) else goBack() }
                }
                FriendMenuEntry.RESIGN -> if (vm.confirm(FriendConfirm.RESIGN)) {
                    friends.resign(id)
                    goBack()
                }
                FriendMenuEntry.MOVES -> open(FriendPage.MOVES)
                FriendMenuEntry.RENAME -> rename(game)
                FriendMenuEntry.HIDE -> if (vm.confirm(FriendConfirm.HIDE)) friends.hide(id) { goBack(FriendExit()) }
                FriendMenuEntry.REMOVE -> if (vm.confirm(FriendConfirm.REMOVE)) friends.remove(id) { goBack(FriendExit()) }
                FriendMenuEntry.PIECES -> puzzles.nextPieceSet()
            }
        }
    }
}
