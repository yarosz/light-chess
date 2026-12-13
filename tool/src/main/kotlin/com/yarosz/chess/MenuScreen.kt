package com.yarosz.chess

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightGrid
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightLazyScrollView
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.correspondence.LogCodes
import com.yarosz.chess.engine.ThinkTime
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.GameChoices
import com.yarosz.chess.games.InPersonState
import com.yarosz.chess.games.GameState
import com.yarosz.chess.games.PgnRecord
import com.yarosz.chess.games.Phase
import com.yarosz.chess.games.SideChoice

/**
 * The pages opened from Home (N1, N11), from the Puzzles page (N12) and from a board's Menu mark (N5,
 * N17). Each page is its own [MenuScreen] on the SDK's back stack: system Back never reaches a screen
 * (LightActivity pops the stack itself), so a sub-page that were only state inside one screen would
 * skip a level (S3, N6). Whether a page sits over the computer's board depends on who opened it, not
 * on the page: New game opens from Home and from the board (see [MenuScreen]'s overGame). No page
 * takes the wheel, a board's Menu included: the board isn't in view, so LightOS keeps it (PV80).
 */
enum class MenuPage(val title: String) {
    /** The computer's Menu: this board's actions, then Pieces (N5, N17). */
    MENU(UiCopy.MENU_TITLE),

    /** The Puzzle board's Menu: Difficulty, Pieces and the Puzzle's id (PD2, N17, N18). */
    PUZZLE_MENU(UiCopy.MENU_TITLE),

    /** Games Review's Menu: Pieces (N17). */
    GAME_REVIEW_MENU(UiCopy.MENU_TITLE),

    /** The Puzzles page (N12): a place under Home. */
    PUZZLES(UiCopy.PUZZLES),
    PLAYER_RATING(UiCopy.PLAYER_RATING),
    MISSED(UiCopy.MISSED),
    PAST_PUZZLES(UiCopy.PAST_PUZZLES),

    /** Settings (PV72): a place under Home, with Pieces, Notifications and About. */
    SETTINGS(UiCopy.SETTINGS),

    /** About, a page under Settings (PV72). */
    ABOUT(UiCopy.ABOUT),

    /** The whole changelog, newest first (PV69, PV75): a page under Settings that passes one screen. */
    WHATS_NEW(UiCopy.WHATS_NEW_TITLE),
    NEW_GAME(UiCopy.NEW_GAME),
    GAMES(UiCopy.HISTORY),
    MOVES(UiCopy.MOVES),

    /** The In-person board's Menu, its new-game page (the Facing, no colour or Level) and its Moves (PV98, PV99). */
    IN_PERSON_MENU(UiCopy.MENU_TITLE),
    IN_PERSON_NEW_GAME(UiCopy.NEW_GAME),
    IN_PERSON_MOVES(UiCopy.MOVES),
}

/**
 * The second taps and the new-game page's choices on one page.
 * [overGame]: the page sits over the computer's board, which keeps thinking behind it (contradiction
 * 3); a page opened from Home sits over none, so it never starts a search (N2).
 */
class MenuViewModel(
    private val owner: PuzzleOwner,
    private val game: GameOwner,
    private val modes: ModeOwner,
    private val page: MenuPage,
    private val overGame: Boolean,
    private val beta: BetaOwner,
    private val inPerson: InPersonOwner,
) : LightViewModel<Unit>() {
    /** "Reset rating" was tapped once; the next tap resets (F5). */
    var confirmingReset by mutableStateOf(false)
        private set

    /** The new-game page's choices, from the last Game's (remembered in `games.json`). */
    var choices by mutableStateOf(game.state.value?.data?.choices ?: GameChoices())
        private set

    private val versionTaps = VersionTaps(beta)

    /** About asks to turn beta on, or off, after seven taps on its version line (PV76); null while it doesn't. */
    var betaOffer by mutableStateOf<BetaOffer?>(null)
        private set

    fun tapVersion() {
        versionTaps.tap()?.let { betaOffer = it }
    }

    /** YES turns beta on, or off; NO leaves it. Either way About's text comes back. */
    fun answerBeta(yes: Boolean) {
        val offer = betaOffer ?: return
        if (yes) beta.set(offer == BetaOffer.TURN_ON)
        betaOffer = null
    }

    /** The back arrow over About's question is NO. */
    override fun onBackPressed(): Boolean {
        if (betaOffer == null) return false
        betaOffer = null
        return true
    }

    init {
        // The Missed Puzzles are read ahead, so a tap on a row reads no file on the main thread, and the
        // ones the Pack lost are found: the Puzzles page's count and Missed's rows leave them out (N13).
        if (page == MenuPage.MISSED || page == MenuPage.PUZZLES) owner.prefetchMissed()
    }

    /** Before another page opens over this one: a pending second tap is dropped. */
    fun leaving() {
        owner.touched()
        game.touched()
        game.cancelConfirm()
        inPerson.cancelConfirm()
        confirmingReset = false
    }

    fun tapReset(): Boolean {
        owner.touched()
        if (!confirmingReset) {
            confirmingReset = true
            return false
        }
        confirmingReset = false
        owner.resetRating()
        modes.set(Mode.PUZZLES)
        return true
    }

    /**
     * A Missed replay: true when it started, and the Puzzle board opens on it (N2); false for a Puzzle
     * the Pack lost (N13), and for one the Missed check hasn't read yet: that tap replays when the
     * check lands, unless the page was left first, and [replayed] turns true for the page to go (N23).
     */
    fun replay(id: String): Boolean {
        owner.touched()
        if (!owner.replayMissed(id, landed)) return false
        modes.set(Mode.PUZZLES)
        return true
    }

    /** A tap kept while the Missed check ran has replayed: the page goes to the board. */
    var replayed by mutableStateOf(false)
        private set

    private val landed: () -> Unit = {
        modes.set(Mode.PUZZLES)
        replayed = true
    }

    /** The page is left (hidden or gone): a tap kept for it replays nothing. */
    fun hidden() = owner.dropPendingReplay(landed)

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) = hidden()

    override fun onCleared() = hidden()

    /** A Pieces row (N17): the next Piece Set, and the Menu stays. */
    fun nextPieceSet() {
        owner.touched()
        game.touched()
        owner.nextPieceSet()
    }

    fun nextDifficulty() = owner.nextDifficulty()

    fun choose(next: GameChoices) {
        game.touched()
        game.cancelConfirm()
        choices = next
    }

    private var started = false

    /** Start game: one tap, a Game in progress saved as unfinished (LD4); true when the Game started. */
    fun start(): Boolean {
        // A second tap before the page leaves would file the Game just started as unfinished.
        if (started) return false
        started = game.start(choices)
        if (started) modes.set(Mode.GAME)
        return started
    }

    /** The In-person new-game page's Facing; null until a tap, showing the one remembered (PV99). */
    var facing by mutableStateOf<Facing?>(null)
        private set

    fun nextFacing(shown: Facing) {
        inPerson.touched()
        facing = InPersonMenu.next(shown)
    }

    /** Start game on the In-person new-game page: one tap, as [start]. */
    fun startInPerson(shown: Facing): Boolean {
        if (started) return false
        started = inPerson.start(shown)
        if (started) modes.set(Mode.IN_PERSON)
        return started
    }

    /** Level 8's Think Time row cycles 3, 10, 30 s. */
    fun nextThinkTime(current: Int) {
        val all = ThinkTime.entries.map { (it.ms / 1000).toInt() }
        game.setThinkTime(all[(all.indexOf(current) + 1).mod(all.size)])
    }


    /** The computer keeps thinking while a page over its board shows (contradiction 3: the Game goes on). */
    override fun onScreenShow(screen: SimpleLightScreen<Unit>) = shown()

    /** The page shows: over the board, the computer's search runs on (a Home page leaves it paused). */
    fun shown() {
        if (overGame) game.resume()
    }

    override fun onAppPause() {
        owner.flush()
        game.pause()
        inPerson.pause()
    }
}

/**
 * One page. Back, the arrow or the system's, goes one level up: a sub-page to the Menu, the Menu to
 * the board, a page opened from Home to Home. A page that has done its job (a reset, a Missed replay,
 * a Start) goes back with a result: the Menu, handed it, goes back to the board too, and Home opens
 * the Puzzle board or the computer's in the page's place (N2). System Back never carries one.
 *
 * [overGame]: opened from the computer's board, or from a page over it, so the computer keeps
 * thinking behind it (contradiction 3). Home's pages pass false, New game included (N2).
 */
class MenuScreen(
    sealedActivity: SealedLightActivity,
    private val page: MenuPage,
    private val overGame: Boolean,
    /** Games Review's Menu: the reviewed Game's Log code, for a finished v2 online Game (PV39). */
    private val logCode: String? = null,
    /** What's new: the versions new on this view, white with "· New"; the rest are grey (PV75). */
    private val fresh: Set<String> = emptySet(),
) : LightScreen<Unit, MenuViewModel>(sealedActivity) {

    override val viewModelClass: Class<MenuViewModel>
        get() = MenuViewModel::class.java

    private val owner: PuzzleOwner by lazy { PuzzleOwner.of(lightContext.filesDir, lightContext::readAsset) }
    private val game: GameOwner by lazy { GameOwner.of(lightContext.filesDir, lightContext::readAsset) }
    private val modes: ModeOwner by lazy { ModeOwner.of(lightContext.filesDir) }
    private val whatsNew: WhatsNewOwner by lazy { WhatsNewOwner.of(lightContext.filesDir) }
    private val friends: FriendOwner? get() = FriendOwner.of(lightContext)

    /** The Log codes of finished online Games (PV39), from the Tool's word list. */
    private val logCodes: LogCodes? by lazy { LogCodes.shared(lightContext::readAsset) }

    private val beta: BetaOwner by lazy { BetaOwner.of(lightContext.filesDir) }
    private val inPerson: InPersonOwner by lazy { InPersonOwner.of(lightContext.filesDir) }

    override fun createViewModel() = MenuViewModel(owner, game, modes, page, overGame, beta, inPerson)

    /** The Puzzles page's places and pages (N16): over it, never over a board. */
    private val navigator by lazy { HomeNavigator(modes::set, this::pushPlace) }

    /** A page over this one: over the board when this one is. */
    private fun open(next: MenuPage, fresh: Set<String> = emptySet()) {
        viewModel.leaving()
        navigateTo({ MenuScreen(it, next, overGame, fresh = fresh) }) { goBack() }
    }

    /** Done: back past this page, with a result (see the class). */
    private fun done() = goBack(Unit)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val session by owner.session.collectAsState()
        val gameState by game.state.collectAsState()
        val history by game.history.collectAsState()
        val inPersonState by inPerson.state.collectAsState()
        val inPersonHistory by inPerson.history.collectAsState()
        val gameAwake by game.awake.collectAsState()
        val pieceSet by owner.pieceSet.collectAsState()
        val gone by owner.missedGone.collectAsState()
        val whatsNewShows by whatsNew.shows.collectAsState()
        // Play a friend exists only once the Relay URL is set (W8).
        val friendState = friends?.state?.collectAsState()?.value
        val betaOn by beta.on.collectAsState()
        val vm = viewModel
        val data = session?.data
        LightTheme(colors = themeColors) {
            Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                // The computer may be thinking behind a page over its board: keep the screen on for it too (contradiction 4).
                AndroidView(factory = { View(it) }, modifier = Modifier.size(0.dp), update = { it.keepScreenOn = overGame && gameAwake })
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack() }, contentDescription = UiCopy.BACK_DESCRIPTION),
                    center = LightTopBarCenter.Text(page.title),
                )
                if (page == MenuPage.GAMES) GamesPage(history, inPersonHistory, friendState)
                else LightScrollView(Modifier.weight(1f).fillMaxWidth(), scrollState = rememberScrollState()) {
                    when (page) {
                        MenuPage.MENU -> gameState?.takeIf { it.record != null }?.let { GameMenuRows(it, pieceSet) }
                        // The Puzzle on screen, a Missed replay's own (N18).
                        MenuPage.PUZZLE_MENU -> MenuItems(PuzzleMenu.of(session?.attempt, pieceSet, data?.difficulty)) { entry ->
                            when (entry) {
                                PuzzleMenuEntry.DIFFICULTY -> vm.nextDifficulty()
                                PuzzleMenuEntry.PIECES -> vm.nextPieceSet()
                            }
                        }
                        MenuPage.GAME_REVIEW_MENU -> MenuItems(GameReviewMenu.of(pieceSet, logCode)) { vm.nextPieceSet() }
                        MenuPage.PUZZLES -> for (row in PuzzlesRows.of(session, gone)) {
                            if (row.tappable) MenuRow(row.text) { tapPuzzles(row.entry) } else MenuLine(row.text, lighten = true)
                        }
                        MenuPage.PLAYER_RATING -> if (data != null) {
                            MenuItems(PuzzlesPages.playerRating(data.player, vm.confirmingReset)) { if (vm.tapReset()) done() }
                        }
                        // A row the Pack lost is a lightened line; a tap that finds it lost stays here (N13).
                        MenuPage.MISSED -> if (data != null) {
                            // A tap the Missed check hadn't reached replays when it lands (N23).
                            LaunchedEffect(vm.replayed) { if (vm.replayed) done() }
                            MenuItems(PuzzlesPages.missed(data.missed, gone)) { id -> if (vm.replay(id)) done() }
                        }
                        MenuPage.PAST_PUZZLES -> if (data != null) MenuItems(PuzzlesPages.past(data.history)) {}
                        MenuPage.SETTINGS -> MenuItems(SettingsMenu.of(pieceSet, friends?.notifications != null, whatsNewShows, betaFeedback = betaOn && friendState != null)) { entry ->
                            when (entry) {
                                SettingsEntry.PIECES -> vm.nextPieceSet()
                                SettingsEntry.NOTIFICATIONS -> {
                                    vm.leaving()
                                    navigateTo({ NotificationsScreen(it) })
                                }
                                SettingsEntry.WHATS_NEW -> open(MenuPage.WHATS_NEW, whatsNew.open())
                                // Done or skipped, How to play goes Home: Settings goes back with it.
                                SettingsEntry.HOW_TO_PLAY -> {
                                    vm.leaving()
                                    navigateTo({ OnboardingScreen(it) }) { goBack() }
                                }
                                SettingsEntry.BETA_FEEDBACK -> {
                                    vm.leaving()
                                    navigateTo({ BetaFeedbackScreen(it) })
                                }
                                SettingsEntry.ABOUT -> open(MenuPage.ABOUT)
                            }
                        }
                        MenuPage.ABOUT -> when (val offer = vm.betaOffer) {
                            null -> {
                                val about = UiCopy.about(owner.packDate, owner.notices, friends = friendState != null)
                                for ((i, paragraph) in about.withIndex()) MenuLine(paragraph, lighten = i > 0, onClick = if (i == 0) vm::tapVersion else null)
                            }
                            else -> {
                                MenuLine(UiCopy.betaQuestion(offer))
                                val cancels = friendState?.takeIf { offer == BetaOffer.TURN_OFF }?.let { FaxNumbers.withdrawnBy(it.contacts, it.games) }.orEmpty()
                                UiCopy.betaOffCancels(cancels)?.let { MenuLine(it, lighten = true) }
                            }
                        }
                        MenuPage.WHATS_NEW -> for (release in whatsNew.releases) {
                            val new = release.version in fresh
                            MenuLine(UiCopy.whatsNewRelease(release.version, new), lighten = !new)
                            for (line in release.lines) NoticeLine(line, lighten = !new)
                        }
                        MenuPage.NEW_GAME -> NewGame(gameState)
                        MenuPage.GAMES -> Unit // GamesPage, above
                        MenuPage.MOVES -> gameState?.record?.let { MoveList(it.game) }
                        MenuPage.IN_PERSON_MENU -> inPersonState?.let { InPersonMenuRows(it, pieceSet) }
                        MenuPage.IN_PERSON_NEW_GAME -> {
                            MenuItems(listOf(MenuItem(UiCopy.facingRow(newFacing(inPersonState)), Unit))) { vm.nextFacing(newFacing(inPersonState)) }
                            if (inPersonState?.inPlay == true) MenuLine(UiCopy.REPLACE_NOTE, lighten = true)
                        }
                        MenuPage.IN_PERSON_MOVES -> inPersonState?.game?.let { MoveList(it.game) }
                    }
                }
                if (page == MenuPage.NEW_GAME) NewGameBar()
                if (page == MenuPage.IN_PERSON_NEW_GAME) {
                    ActionBar(listOf(StripButton(UiCopy.START_GAME) { if (vm.startInPerson(newFacing(inPersonState))) done() }))
                }
                if (page == MenuPage.ABOUT && vm.betaOffer != null) {
                    ActionBar(listOf(StripButton(UiCopy.YES) { vm.answerBeta(true) }, StripButton(UiCopy.NO) { vm.answerBeta(false) }))
                }
            }
        }
    }

    /**
     * W5's Games page: Games against the computer and finished Correspondence Games, newest first, every
     * one of them (PV97). A lazy list composes only the rows on screen, and the merge runs again only
     * when one of its inputs changes, not at each of Play online's publishes. A row whose Game no
     * longer reads opens nothing.
     */
    @Composable
    private fun ColumnScope.GamesPage(history: List<PgnRecord>, inPerson: List<PgnRecord>, friendState: FriendState?) {
        val opened = remember { System.nanoTime() }
        val games = friendState?.games.orEmpty()
        val moved = friendState?.finished.orEmpty()
        val codes = logCodes
        val rows = remember(history, inPerson, games, moved, codes) { FinishedGames.merge(history, games, codes = codes, inPerson = inPerson, moved = moved) }
        val merged = remember { System.nanoTime() }
        // The SDK's lazy list sizes its scroll bar from one row height, in grid units: a Menu row's.
        val rowUnits = Rows.HEIGHT.value * LightGrid.WIDTH / LocalConfiguration.current.screenWidthDp
        val timing = ScreenTiming.report?.let { report ->
            val drawn = remember { booleanArrayOf(false) }
            Modifier.drawWithContent {
                drawContent()
                if (!drawn[0]) {
                    drawn[0] = true
                    report(ScreenTiming.gamesPage(rows.size, opened, merged, System.nanoTime()))
                }
            }
        } ?: Modifier
        LightLazyScrollView(Modifier.weight(1f).fillMaxWidth().then(timing), uniformItemHeightGridUnits = rowUnits) {
            if (rows.isEmpty()) item { MenuLine(UiCopy.NO_GAMES, lighten = true) }
            items(rows) { row ->
                MenuRow(row.text) {
                    game.touched()
                    val record = row.record ?: return@MenuRow
                    navigateTo({ GameReviewScreen(it, record, row.logCode, row.inPerson) })
                }
            }
        }
    }

    /**
     * The Puzzles page's rows (N12, N16): the first readies the rated Puzzle and opens its board over
     * this page; the others open their pages, Missed and Player Rating to be replaced by the board.
     */
    private fun tapPuzzles(entry: PuzzlesEntry) {
        owner.touched()
        if (entry == PuzzlesEntry.START) owner.toRated()
        navigator.open(PuzzlesRows.open(entry))
    }

    /** The computer's Menu (N5, N17): this board's actions, then Pieces, from [GameMenu]. */
    @Composable
    private fun GameMenuRows(state: GameState, pieceSet: PieceSet?) {
        val vm = viewModel
        MenuItems(GameMenu.of(state, pieceSet)) { entry ->
            when (entry) {
                GameMenuEntry.OFFER_DRAW -> {
                    game.offerDraw()
                    if (game.state.value?.phase == Phase.OVER) goBack()
                }
                GameMenuEntry.RESIGN -> if (game.resign()) goBack()
                GameMenuEntry.TAKEBACK -> {
                    game.takeback()
                    goBack()
                }
                GameMenuEntry.FLIP -> {
                    game.flip()
                    goBack()
                }
                GameMenuEntry.MOVES -> open(MenuPage.MOVES)
                GameMenuEntry.THINK_TIME -> vm.nextThinkTime(GameMenu.thinkTimeSeconds(state))
                GameMenuEntry.NEW_GAME -> open(MenuPage.NEW_GAME)
                GameMenuEntry.PIECES -> vm.nextPieceSet()
            }
        }
    }

    /** The In-person new-game page's Facing: the one tapped to, else the one remembered (PV99). */
    private fun newFacing(state: InPersonState?): Facing = viewModel.facing ?: state?.data?.facing ?: Facing.PASS

    /** The In-person board's Menu (PV99, PV100), from [InPersonMenu]. */
    @Composable
    private fun InPersonMenuRows(state: InPersonState, pieceSet: PieceSet?) {
        val vm = viewModel
        MenuItems(InPersonMenu.of(state, pieceSet)) { entry ->
            when (entry) {
                InPersonMenuEntry.AGREE_DRAW -> {
                    inPerson.agreeDraw()
                    goBack()
                }
                InPersonMenuEntry.RESIGN -> if (inPerson.resign()) goBack()
                InPersonMenuEntry.TAKEBACK -> {
                    inPerson.takeback()
                    goBack()
                }
                InPersonMenuEntry.FLIP -> {
                    inPerson.flip()
                    goBack()
                }
                InPersonMenuEntry.FACING -> inPerson.setFacing(InPersonMenu.next(state.data.facing))
                InPersonMenuEntry.MOVES -> open(MenuPage.IN_PERSON_MOVES)
                InPersonMenuEntry.NEW_GAME -> open(MenuPage.IN_PERSON_NEW_GAME)
                InPersonMenuEntry.PIECES -> vm.nextPieceSet()
            }
        }
    }

    /** The new-game page: Level 1-8, the Side to play, Think Time at Level 8 (F7, F11); Start game is in its bar (LD2). */
    @Composable
    private fun NewGame(state: GameState?) {
        val vm = viewModel
        val choices = vm.choices
        MenuLine(UiCopy.LEVEL)
        MenuChoices((1..8).map { "$it" }, choices.level - 1) { vm.choose(choices.copy(level = it + 1)) }
        MenuLine(UiCopy.PLAY_AS)
        MenuChoices(listOf(UiCopy.WHITE, UiCopy.BLACK, UiCopy.RANDOM), choices.side.ordinal) {
            vm.choose(choices.copy(side = SideChoice.entries[it]))
        }
        if (choices.level == 8) {
            val all = ThinkTime.entries.map { (it.ms / 1000).toInt() }
            MenuLine(UiCopy.THINK_TIME)
            MenuChoices(all.map(UiCopy::seconds), all.indexOf(choices.thinkTimeSeconds)) {
                vm.choose(choices.copy(thinkTimeSeconds = all[it]))
            }
        }
        if (state?.inProgress == true) MenuLine(UiCopy.REPLACE_NOTE, lighten = true)
    }

    /** New game's bar (LD2): Start game, one tap even over a Game in progress (LD4). */
    @Composable
    private fun NewGameBar() {
        ActionBar(listOf(StripButton(UiCopy.START_GAME) { if (viewModel.start()) done() }))
    }
}
