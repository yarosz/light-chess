package com.yarosz.chess

import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.correspondence.Correspondence
import com.yarosz.chess.correspondence.Refusal
import com.yarosz.chess.puzzles.AttemptState
import com.yarosz.chess.puzzles.PuzzleDifficulty
import com.yarosz.chess.relay.Feedback
import com.yarosz.chess.rules.CapturedPieces
import com.yarosz.chess.rules.DrawReason
import com.yarosz.chess.rules.PieceType
import com.yarosz.chess.games.Facing
import com.yarosz.chess.rules.Result
import com.yarosz.chess.rules.Side
import com.yarosz.chess.rules.Square
import com.yarosz.chess.rules.WinReason

/** Every piece of UI copy, in one place (F11: English only). DESIGN.md quotes each string. */
object UiCopy {
    const val BOARD_DESCRIPTION = "Chess board"
    const val WHITE_TO_MOVE = "White to move"
    const val BLACK_TO_MOVE = "Black to move"
    const val LATEST = "Latest"
    const val LATEST_DESCRIPTION = "Back to the latest position"

    // The puzzle strip (A3, A5, A6, D1, F6).
    const val FIRST_PUZZLE = "Tap a piece, then a square"
    const val TRY_AGAIN = "Try again"
    const val CORRECT = "Correct"
    const val SOLUTION_PLAYING = "Solution"
    const val HINT = "Hint"
    const val HINT_DESCRIPTION = "Puzzle Hint: mark the piece to move"
    const val SOLUTION = "Solution"
    const val SOLUTION_DESCRIPTION = "Play the Solution"
    const val NEXT = "Next"
    const val NEXT_DESCRIPTION = "Next Puzzle"

    /** The Menu mark's label (N4): three squares, no text. */
    const val MENU_DESCRIPTION = "Open the Menu"
    const val UNRATED_SOLVED = "Solved, unrated"
    const val UNRATED_HINTED = "Hinted, unrated"
    const val UNRATED_FAILED = "Failed, unrated"
    const val PACK_FINISHED = "Every Puzzle is finished"

    // The seed screen (D4, F6): four rows and Skip.
    const val SEED_QUESTION = "How well do you play chess?"
    val SEED_ROWS = listOf(
        "I'm new to chess" to 800.0,
        "I play now and then" to 1200.0,
        "I play often and study the game" to 1600.0,
        "I play in a club or in tournaments" to 2000.0,
    )
    const val SEED_SKIP = "Skip"
    const val SEED_SKIP_RATING = 1500.0

    // Home (N1) and the pages it opens (A10, F4, F5, F11).
    const val HOME_TITLE = "Chess"
    const val MENU_TITLE = "Menu"
    const val MISSED = "Missed"

    /** Home's row and its page (PV72, PV75): Pieces, Notifications, What's new and About. The phone's word, not "Preferences". */
    const val SETTINGS = "Settings"
    const val ABOUT = "About"
    const val WHATS_NEW_TITLE = "What's new"

    // The beta switch and Beta feedback (PV76).

    /** Seven taps on About's version line, with beta off. The owner's words (spec section 2). */
    const val BETA_ON_QUESTION = "Turn on beta features? They may change or break, and you can send feedback from Home."

    /** Seven taps with beta on, in the same voice. */
    const val BETA_OFF_QUESTION = "Turn off beta features?"

    fun betaQuestion(offer: BetaOffer) = if (offer == BetaOffer.TURN_ON) BETA_ON_QUESTION else BETA_OFF_QUESTION

    /**
     * Under "Turn off beta features?" while this phone's invites to Contacts wait, since turning beta
     * off cancels them (PV79; coordinator 2026-12-09): "Your invite to ABCD will be cancelled.", "Your
     * invites to ABCD and EFGH will be cancelled.", "Your 3 invites will be cancelled."; null with none.
     */
    fun betaOffCancels(names: List<String>): String? = when (names.size) {
        0 -> null
        1 -> "Your invite to ${names[0]} will be cancelled."
        2 -> "Your invites to ${names[0]} and ${names[1]} will be cancelled."
        else -> "Your ${names.size} invites will be cancelled."
    }

    /** Home's row while beta is on, the page's title and the editor's. */
    const val BETA_FEEDBACK = "Beta feedback"

    // How to play (PV82). The hints are italic on screen; the title and the caption are not.
    const val HOW_TO_PLAY = "How to play"
    const val CHECKMATE = "Checkmate"
    const val ONBOARDING_CAPTION = "Paul Morphy, Paris, 1858"
    const val ONBOARDING_TAP_KING = "Tap your king"
    const val ONBOARDING_TAP_ROOK = "Tap your rook"
    const val ONBOARDING_TAP_OTHER_ROOK = "Tap your other rook"
    const val ONBOARDING_TAP_BISHOP = "Tap your bishop"
    const val ONBOARDING_TAP_QUEEN = "Tap your queen"

    fun onboardingMoveTo(square: Square) = "Move it to ${square.name}"

    fun onboardingTake(kind: PieceType, square: Square) = "Take the ${kind.name.lowercase()} on ${square.name}"

    fun onboardingMate(square: Square) = "Move it to ${square.name} for checkmate"
    const val ONBOARDING_BACK = "Turn the wheel back to see the game"
    const val ONBOARDING_FORWARD = "Now turn it forward"
    const val ONBOARDING_BACK_AGAIN = "Turn the wheel back"
    const val ONBOARDING_CLICK = "Click the wheel for the latest move"
    const val ONBOARDING_ARROW = "Tap the back arrow to finish"

    const val FEEDBACK_REVIEW = "Chess will send this"
    const val FEEDBACK_SENT = "Sent. Thank you."

    fun feedbackVersion(version: String) = "Chess $version"

    /** Above the version on the review page: what goes with the message, and why. */
    const val FEEDBACK_CONTEXT = "With it, so we know what you were using:"

    /** The betas on, by display name, as context; null when none is on. */
    fun feedbackBetas(features: List<BetaFeature>): String? =
        features.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "Beta: ") { it.display }

    fun feedbackTooLong(length: Int): String {
        val over = length - Feedback.MAX_CHARS
        return (if (over == 1) "1 character" else "$over characters") + " too long. Go back to shorten it."
    }

    /** Why SEND didn't send, grey, with no retry of its own: SEND again is the player's choice. */
    fun feedbackFailed(result: FeedbackResult): String = when (result) {
        FeedbackResult.Sent -> FEEDBACK_SENT
        FeedbackResult.RateLimited -> "Too many messages for now. Try again later."
        FeedbackResult.Refused -> "ChessFax couldn't take this message."
        is FeedbackResult.Unreachable ->
            if (result.reach == Reach.NO_NETWORK) "${unreachable(result.reach)}. Not sent." else "${unreachable(result.reach)}. It may not have arrived."
    }

    /** Home's Settings row, with LightOS's asterisk while What's new has a release not yet opened (PV62, PV75). */
    fun settings(unseen: Boolean) = "$SETTINGS${asterisk(unseen)}"

    /** [settings]' spoken label: the asterisk read as "new". */
    fun settingsDescription(unseen: Boolean) = "$SETTINGS${spokenNew(unseen)}"

    /** Settings' What's new row (PV63, PV75), its asterisk as Home's Settings row's. */
    fun whatsNew(unseen: Boolean) = "$WHATS_NEW_TITLE${asterisk(unseen)}"

    /** Above each release's lines on the What's new page (PV69): "Chess 0.7.7 · New" on its first view after the update (PV75). */
    fun whatsNewRelease(version: String, new: Boolean = false) = if (new) "Chess $version · New" else "Chess $version"

    /**
     * Every release's What's new lines since 0.7.3, the first with the page, newest first (PV63, PV69).
     * `WhatsNewTest` holds each to `docs/release-notes/<version>.md`. A release that never ships
     * leaves the table, and the next release's lines carry its changes: 0.7.6's carry 0.7.5's.
     */
    val WHATS_NEW = listOf(
        ReleaseNotes(
            "0.8.0",
            listOf(
                "\"Play in person\" lets two people play on one phone. Pass the phone each turn, or slide it across and the screen rotates.",
                "History keeps every finished game.",
                "Chess tells you when a rematch is declined. A stopped online game shows when it will be removed.",
            ),
        ),
        ReleaseNotes(
            "0.7.8",
            listOf(
                "Settings now has How to play: finish Morphy's Opera Game, one guided move at a time.",
                "It shows the wheel too: turn it to step through the moves, click it for the latest.",
                "New players start with it.",
            ),
        ),
        ReleaseNotes(
            "0.7.7",
            listOf(
                "Home's new Settings page has Pieces, Notifications, What's new and About.",
                "The wheel still steps through the Moves on a board, and now sets the brightness everywhere else.",
                "Games is now History. Play online counts your games out of five.",
            ),
        ),
        ReleaseNotes(
            "0.7.6",
            listOf(
                "Fixed a bug where Find opponent needed a second tap to open your game.",
                "Fixed a bug where your opponent's move could take a while to show.",
                "Online games no longer send game codes in web addresses.",
            ),
        ),
        ReleaseNotes(
            "0.7.4",
            listOf("While you wait for an opponent, Chess can offer you someone already waiting at a different number of days per move."),
        ),
        ReleaseNotes(
            "0.7.3",
            listOf(
                "An asterisk marks an online game with an update: a new move, an offer, a result or a reminder.",
                "After each update, What's new shows what changed.",
            ),
        ),
    )

    const val PIECES = "Pieces"
    const val DIFFICULTY = "Difficulty"
    const val PLAYER_RATING = "Player Rating"
    const val RESET_RATING = "Reset rating"
    const val RESET_CONFIRM = "Tap again to reset"
    const val NO_HISTORY = "No rated Puzzles yet"
    const val NO_MISSED = "Nothing missed yet"

    // The Puzzles page (N12-N15).
    const val PAST_PUZZLES = "Past Puzzles"
    const val CONTINUE_PUZZLE = "Continue Puzzle"
    const val NEXT_PUZZLE = "Next Puzzle"
    const val BACK_TO_RATED = "Back to the rated Puzzle"

    /**
     * The Player Rating page's line while the rating is provisional, shown in parentheses (N15, Q1).
     * Static on purpose: Glicko's deviation can rise between Puzzles, so a countdown would lie; about
     * 48 is measured (DESIGN.md).
     */
    const val PROVISIONAL_NOTE = "The parentheses go after about 50 rated Puzzles."
    const val BACK_DESCRIPTION = "Back"

    // The game screen's strip (contradictions 2 and 3, B5, G1).
    const val YOUR_MOVE = "Your move"
    const val THINKING = "Thinking"
    const val FINDING_HINT = "Finding a Game Hint"
    const val TAKEBACK = "Takeback"
    const val TAKEBACK_DESCRIPTION = "Take back your last Move"

    /** In an In-person Game two people share the phone, so Takeback's spoken description names no "you" (PV100). */
    const val IN_PERSON_TAKEBACK_DESCRIPTION = "Take back the last Move"
    const val GAME_HINT_DESCRIPTION = "Game Hint: show the computer's best Move"
    const val MOVE_NOW = "Move now"
    const val MOVE_NOW_DESCRIPTION = "Move now: the computer plays at once"
    const val NEW_GAME_DESCRIPTION = "Start a new game"
    const val DRAW_AGREED = "Draw agreed"
    const val DRAW_DECLINED = "Draw declined"
    const val UNFINISHED = "Unfinished"

    // Home's rows and the computer's Menu (D6, B5, F11, N1, N5).
    const val PLAY_COMPUTER = "Play the computer"
    const val PUZZLES = "Puzzles"
    const val NEW_GAME = "New game"
    const val OFFER_DRAW = "Offer draw"
    const val OFFER_DRAW_ON_YOUR_MOVE = "Offer draw on your move"
    const val RESIGN = "Resign"
    const val RESIGN_CONFIRM = "Tap again to resign"
    const val FLIP_BOARD = "Flip board"
    const val MOVES = "Moves"
    const val NO_MOVES = "No Moves yet"
    /** Home's row and its page of finished Games (PV73): the word, not the page's contents, is "History". */
    const val HISTORY = "History"
    const val NO_GAMES = "No finished Games yet"
    const val THINK_TIME = "Think Time"
    const val LEVEL = "Level"
    const val PLAY_AS = "Play as"
    const val WHITE = "White"
    const val BLACK = "Black"
    const val RANDOM = "Random"
    const val START = "Start"

    /** New game's bar button (LD2). */
    const val START_GAME = "Start game"
    const val REPLACE_NOTE = "Your current Game will be saved to History as unfinished."

    /** The Tool's version; `ToolMetadataTest` holds it equal to `versionName` in `tool/lighttool.toml`. */
    const val VERSION = "0.8.0"
    const val SOURCE = "github.com/yarosz/light-chess"

    /**
     * The one-line privacy statement (D9) while the Relay URL is empty (W8): no Correspondence Game can
     * start, so nothing leaves the phone. Not "no network permission": Light's SDK libraries merge
     * INTERNET into every Tool's manifest, and Chess declares it too for the Relay (ADR 0004).
     */
    const val PRIVACY = "Chess never uses the network. Nothing leaves this phone."

    const val ABOUT_COPYRIGHT = "Copyright 2026 Nicolas Yarosz."
    const val ABOUT_LICENCE = "Free software under the GNU General Public License, version 3 or later, with no warranty."

    /** The engine's credit (D7, R1.3). */
    const val ABOUT_ENGINE = "Engine: Pirarucu by Raoni Campos (ratosh), GPL-3.0."

    /** The opening Book's credit (book ruling 1, docs/book.md). */
    const val ABOUT_BOOK = "Opening book: the Lichess games database (lichess.org), CC0, January 2018."

    /** The legal notices About shows after its own copy: verbatim licence text, kept out of code. */
    const val NOTICES_ASSET = "about/notices.txt"

    /**
     * The About page (D7), one plain-text paragraph per entry. [packDate] is the Lichess dump the Pack
     * was built from (`source.date` in the Pack manifest); [notices] is [NOTICES_ASSET]'s text, whose
     * paragraphs (split at blank lines) follow: the pieces' CC0 credit and the release APK's libraries.
     * [friends] is whether Play a friend is on (the Relay URL is set, W1/W8), which changes the privacy line.
     * The Puzzle's id is no longer here: it is in the Puzzle board's Menu (N18).
     */
    fun about(packDate: String?, notices: String, friends: Boolean = false): List<String> = listOf(
        "Chess $VERSION",
        ABOUT_COPYRIGHT,
        ABOUT_LICENCE,
        "Source: $SOURCE",
        if (friends) PRIVACY_FRIENDS else PRIVACY,
        if (packDate == null) "Puzzles: the Lichess puzzle database (lichess.org), CC0."
        else "Puzzles: the Lichess puzzle database (lichess.org), CC0, from the dump of $packDate.",
        ABOUT_ENGINE,
        ABOUT_BOOK,
    ) + notices.split(Regex("\\n\\s*\\n")).map { it.trim().replace(Regex("\\s*\\n\\s*"), " ") }.filter { it.isNotEmpty() }

    // Playing a friend (v3 PR 2: W1, W2, W4, W6, W10). Shown only once the Relay URL is set (W8).

    /** The privacy line once the Relay URL is set (W1, ADR 0004; replaced 2026-12-04 by the public-Games stance, docs/privacy.md; ChessFax named by PV49; 0.7.1 says who receives the IP address, owner 2026-12-07). */
    const val PRIVACY_FRIENDS = "Online games go through a server run by Chess's developer, on Cloudflare. " +
        "Like any server, it receives your IP address. Cloudflare keeps a record of addresses for at least a month. " +
        "Chess uses your address only in scrambled form to limit abuse, and can't recover it after a day. " +
        "Finished games are published at chessfax.com without names, with the privacy statement."
    /** Home's row and the page it opens (owner, 2026-12-04: one Play online path, LEDGER "Who sees a Game"). */
    const val PLAY_ONLINE = "Play online"

    /** Play online's title (PV77): "Play online · 3 of 5" counts the slots in use, and none shows at 0. */
    fun playOnlineTitle(slotsUsed: Int) = if (slotsUsed == 0) PLAY_ONLINE else "$PLAY_ONLINE · $slotsUsed of ${Correspondence.MAX_GAMES}"

    /** Play online with nothing on it (PV77): this line, then one per bar corner. */
    const val NO_ONLINE_GAMES = "No games yet."

    /** Play online's left corner (PV77) and the page it opens: the Matchmaker pairs this phone with the next one asking for the same Time Control. */
    const val FIND_GAME = "Find game"
    const val FIND_GAME_HELP = "FIND GAME plays whoever else is looking, at the days per move you choose."
    const val FIND_OPPONENT = "Find an opponent"

    /** Play online's right corner (PV77) and the page it opens: an Invite Code made here for a friend, or a friend's typed here. */
    const val CODE = "Code"
    const val CODE_HELP = "CODE plays someone you know: give them a code, or enter theirs."
    const val SHARE_OR_ENTER_CODE = "Share or enter a code"

    /** This phone's invite to a Contact, as Play online's row names it (PV79): "Invite to Ben · Expires in 47h". */
    fun inviteTo(name: String) = "Invite to $name"

    /**
     * Play online's right corner with fax numbers on (PV79; owner, 2026-12-08): it opens Fax numbers.
     * Spoken as [FAX_NUMBERS], so TalkBack never says "number sign".
     */
    const val FAX_CORNER = "Fax #"
    const val FAX_CORNER_HELP = "FAX # plays someone you know: add them once, then invite them anytime."

    /** A bar corner's or a Contact's label, with an asterisk while it has Unseen News (PV62), spoken as ", new". */
    fun corner(label: String, unseen: Boolean) = label + asterisk(unseen)

    fun cornerDescription(description: String, unseen: Boolean) = description + spokenNew(unseen)

    /** What the cap's refusal says, on a page or in a board's top bar (PV77): [AT_FIVE]'s first sentence, which fits both. */
    const val FIVE_AT_ONCE = "Five is the most at once"

    /** Play online at the cap of five, in place of FIND GAME and CODE (PV77) or of FIND GAME beside FAX # (PV79). */
    const val AT_FIVE = "$FIVE_AT_ONCE. Finish a game or cancel a code to start another."

    /** Find an opponent's bar button (LD3). */
    const val FIND = "Find opponent"
    const val FIND_NOTE = "You play whoever else asks for the same days per move."
    const val WAITING_FOR_OPPONENT = "Waiting for an opponent"
    const val NO_OPPONENT = "No opponent found"

    /** Find an opponent's row on Play online while its Ticket waits: "Find an opponent · Waiting". */
    const val WAITING = "Waiting"

    /** The one-time notice's button, when Play online first opens (PV1). */
    const val OK = "OK"

    /** "Days per move · 3", under Find an opponent's waiting line. */
    fun daysRow(days: Int) = "$DAYS_PER_MOVE · $days"

    /** The waiting page's row for the offered Switch, after NO or Back (owner, 2026-12-08): it asks the question again. */
    fun someoneWaiting(days: Int) = "Someone is waiting at ${dayCount(days)} ›"

    fun someoneWaitingDescription(days: Int) = "Someone is waiting at ${dayCount(days)} per move, open"

    /** Find an opponent's question while a Switch to [other] is offered (PV61; owner, 2026-12-08). */
    fun playSomeoneWaiting(other: Int) = "Play someone waiting at ${dayCount(other)} per move?"

    /** The lightened note under the question: the Ticket's own days. */
    fun youAreWaiting(own: Int) = "You are waiting at ${dayCount(own)}."

    const val YES = "Yes"
    const val NO = "No"

    /** The question's YES and NO, spoken: "Yes, play at 1 day per move", "No, keep waiting at 3 days per move". */
    fun yesPlayAt(days: Int) = "Yes, play at ${dayCount(days)} per move"

    fun noKeepWaitingAt(days: Int) = "No, keep waiting at ${dayCount(days)} per move"

    /** In place of the Ticket's days while a Switch to [days] waits to send: "Switching to 1 day per move". */
    fun switchingTo(days: Int) = "Switching to ${dayCount(days)} per move"

    /** A Switch that came too late (`no_ticket_waiting`): the Ticket still waits at its own days. */
    const val NO_ONE_WAITING_THERE = "No one is waiting there now"

    /** "1 day", "3 days". */
    private fun dayCount(days: Int) = if (days == 1) "1 day" else "$days days"

    /** Share or enter a code's row that opens Join game, where a friend's code is typed (LD2). */
    const val JOIN_GAME = "Join game"
    const val DAYS_PER_MOVE = "Days per move"
    const val CREATE_CODE = "Create code"
    const val CODE_NOTE = "Tell your friend this code. It works once, for 48 hours."
    const val JOIN = "Join"
    const val SEND = "Send"
    const val SEND_DESCRIPTION = "Send this Move"
    const val UNDO = "Undo"
    const val UNDO_DESCRIPTION = "Take this Move back before it is sent"
    const val SENDING = "Sending"

    /**
     * A Pending Entry's status (PV41): a Move, a draw offer, a resignation, a rematch answer, an invite
     * cancel, a Ticket or a Seat saved on the phone and waiting for the Relay. Sending is automatic
     * whatever the reason, and Retry stays beside it. [reach] names the reason where the phone knows it.
     */
    fun saved(reach: Reach): String = when (reach) {
        Reach.NO_NETWORK -> SAVED_OFFLINE
        Reach.NOT_ANSWERING -> "Saved · sends when ChessFax answers"
        Reach.ANSWERED, Reach.UNKNOWN -> SAVED
    }

    /** [saved] in a board's one title line, where ChessFax's form doesn't fit: the neutral form for it (StripFitTest). */
    fun savedOnBoard(reach: Reach): String = if (reach == Reach.NOT_ANSWERING) SAVED else saved(reach)

    const val SAVED = "Saved · will send"
    const val SAVED_OFFLINE = "Saved · sends when online"

    /**
     * A request that needed the Relay's answer now (Find an opponent, Create code, Join game, an action
     * on a Game) and got none (PV41): "No connection" only when the phone has no network; a Relay that
     * doesn't answer is named; and when the phone can't tell, the words name no cause.
     */
    fun unreachable(reach: Reach): String = when (reach) {
        Reach.NO_NETWORK -> "No connection"
        Reach.NOT_ANSWERING -> "ChessFax can't be reached"
        Reach.ANSWERED, Reach.UNKNOWN -> "Couldn't reach ChessFax"
    }

    const val RETRY = "Retry"
    const val RETRY_DESCRIPTION = "Send it again"
    /** A draw offer on the Play a friend list's row (W6). */
    const val DRAW_OFFERED = "Draw offered"

    /** A draw offer in the board's strip, beside Accept, Decline and the Menu mark (N9). */
    const val DRAW_QUESTION = "Draw?"
    const val ACCEPT = "Accept"
    const val DECLINE = "Decline"
    const val TIME_IS_UP = "Time is up"
    const val CLAIM_WIN = "Claim win"
    const val CLAIM_WIN_DESCRIPTION = "Claim win on time"
    const val OUT_OF_SYNC = "Out of sync"
    const val OUT_OF_SYNC_ROW = "This game stopped: the two phones disagree."
    const val UPDATE_CHESS = "Update Chess"
    const val UPDATE_CHESS_ROW = "Update Chess to continue this game"
    const val GAME_DELETED = "Game deleted"
    /** PV101: ChessFax stopped keeping the Game (C6). Never "deleted": the Public Log keeps every finished Game. */
    const val GAME_DELETED_ROW = "ChessFax stopped keeping this game: it went 30 days without a move."
    const val SEAT_LOST = "Seat lost"
    const val SEAT_LOST_ROW = "This phone lost its seat in this game. It can't be played here again."

    /** PV81: a Game cancelled before White's first Move. Never "deleted": it has no Result and is not in History. */
    const val GAME_CANCELLED = "Game cancelled"
    const val GAME_CANCELLED_ROW = "Your opponent cancelled this game before the first move. No one won or lost."
    const val GAME_CANCELLED_MOVE_DROPPED_ROW = "Your opponent cancelled this game before your move arrived. No one won or lost."
    const val CANCEL_GAME = "Cancel game"
    const val CANCEL_GAME_CONFIRM = "Tap again to cancel"
    /** A cancel that lost the race with White's first Move: a strip notice, on one line, and the Game goes on. */
    const val MOVE_PLAYED = "Your opponent moved first"
    const val CANCEL_UNAVAILABLE = "ChessFax can't cancel yet"

    /** A rated Game's cancel for Black before it opens (PV81), in Time Left's one unit: "You can cancel in 9h". */
    fun cancelOpensIn(ms: Long) = "You can cancel in ${timeLeft(ms)}"
    const val CANCEL = "Cancel"
    const val CANCEL_DESCRIPTION = "Cancel this invite"
    const val CANCEL_CONFIRM = "Tap again to cancel"
    const val REMATCH = "Rematch"
    const val REMATCH_DESCRIPTION = "Offer a rematch, Sides swapped"
    const val REMATCH_SENT = "Rematch sent"
    const val REMATCH_OFFERED = "Rematch?"

    /** The board of a finished Game whose rematch offer the other Seat declined (PV96). */
    const val REMATCH_DECLINED = "Rematch declined"
    const val NOT_YET = "Not yet"
    const val OFFER_NOT_SENT = "Offer not sent"

    /** A Move the Referee refused (protocol 3.1): the board is back to the Relay's Position, the user's to move again. */
    const val MOVE_REFUSED = "ChessFax refused that move"
    const val SEND_AND_OFFER_DRAW = "Send and offer draw"
    const val OFFER_DRAW_AFTER_MOVE = "Offer draw after your move"
    const val RENAME = "Rename"
    const val HIDE_GAME = "Hide game"
    const val HIDE_CONFIRM = "Tap again to hide"

    /** Below "Tap again to hide" (PV96): only a finished Game is hidden, and History keeps it. */
    const val HIDE_GAME_NOTE = "Takes it off Play online. History keeps it."

    /** PV101 (owner's copy): a Game stopped before its end, under its reason line, in Time Left's units. */
    fun removedIn(ms: Long) = "Removed in ${timeLeft(ms)}."
    const val REMOVE_GAME = "Remove game"
    const val REMOVE_CONFIRM = "Tap again to remove"
    const val REMOVE_GAME_NOTE = "Removes it from Chess now."
    const val INVITE = "Invite"
    const val SAVE = "Save"

    // ---- Fax numbers (PV70; owner, 2026-12-08): players "exchange fax numbers", a Contact on screen ----

    /** The Game's Menu row that asks, any time after a finished Game. */
    const val EXCHANGE_FAX_NUMBERS = "Exchange fax numbers"

    /** The question's heading, on both phones: "Exchange fax numbers with 6RSV?". */
    fun exchangeQuestion(label: String) = "Exchange fax numbers with $label?"

    /** Under the question, on the phone that asks first. */
    fun exchangeAskNote(label: String) = "If $label says yes too, you can invite each other to a game later."

    /** Under the question, on the phone the other Seat asked. NO is never sent. */
    fun exchangeAnswerNote(label: String) = "$label asked. Say yes, and you can invite each other to a game later. If you say no, $label isn't told."

    /** Under the question, on both phones (protocol.md "What the Relay can and cannot learn (v3.2)"). */
    const val EXCHANGE_PRIVACY = "Your phones keep the numbers. ChessFax never sees them."

    /** The Menu's lightened line after YES, until the other Seat says yes too. */
    fun waitingToSayYes(label: String) = "Waiting for $label to say yes"

    const val NAME_THEM = "Name them"

    fun whoIs(label: String) = "Who is $label? Only this phone keeps the name."

    /** Fax numbers' title, and FAX #'s spoken label (PV79). */
    const val FAX_NUMBERS = "Fax numbers"



    const val FAX_NOTE = "These names stay on this phone. ChessFax never sees your fax numbers."

    const val FAX_NOBODY = "Nobody yet. Add someone you know, or exchange with an opponent after a game."

    const val ADD_SOMEONE = "Add someone"
    const val GIVE_CODE = "Give them a code"
    const val ENTER_THEIR_CODE = "Enter their code"
    const val ADD_NOTE = "A code works once, for 48 hours. When they join, you exchange fax numbers and play your first game."

    const val INVITE_TO_GAME = "Invite to a game"

    /** A Contact's row while this phone's invite waits: "Ben · Expires in 47h" (as the Games list says it). */
    const val INVITE_SENT = "Invite sent"

    /** The row of a Contact's invite to this phone: "Mira* · Invites you · 47h", in hours as an invite's expiry. */
    fun invitesYou(left: Long) = "Invites you · " + oneUnit(left, days = false)

    fun forgetContact(name: String) = "Forget $name"

    const val FORGET_CONFIRM = "Tap again to forget"

    fun forgetNote(name: String) = "$name isn't told. Their invites stop reaching you. Games you are playing go on."

    /** "First played 2026.12.08", in the Games list's date style. */
    fun firstPlayed(date: String) = "First played $date"

    fun inviteTitle(name: String) = "Invite $name"

    fun waitingFor(name: String) = "Waiting for $name"

    fun didntAnswer(name: String) = "$name didn't answer"

    /** A Contact's page after a no to their invite: none can go to them until it ends. "Mira's invite ends in 47h". */
    fun inviteEnds(name: String, left: Long) = "$name's invite ends in " + oneUnit(left, days = false)

    /** The invited phone's question: "Play Mira at 3 days per move?"; "Play Mira?" at a Time Control this Chess doesn't know. */
    fun playAt(name: String, days: Int?) = if (days == null) "Play $name?" else "Play $name at ${dayCount(days)} per move?"

    fun youPlay(side: Side, left: Long) = "You play ${sideName(side)}. ${expiresIn(left)}."

    /** Notifications (PV52) for fax numbers: "6RSV asked", "6RSV said yes", "Mira invites you to a game". */
    fun exchangeAskedNews(label: String) = "$label asked"

    fun saidYes(label: String) = "$label said yes"

    const val INVITED_TITLE = "Invited to play"

    fun invitesYouNews(name: String) = "$name invites you to a game"

    /** W4: a Result's copy in a Correspondence Game. Next to Rematch and Menu, "Draw: insufficient material" needs three lines. */
    fun friendResult(result: Result?, userSide: Side): String =
        if (result is Result.Draw && result.by == DrawReason.INSUFFICIENT_MATERIAL) "Draw: dead position" else gameResult(result, userSide)

    /**
     * Time Left in one unit (W4, W12): hours to the nearest while under 48 are left ("47h", "5h"), days
     * to the nearest above ("2d" from 47h 30m, "3d"), and the last hour in minutes rounded up ("40m"),
     * so "0m" shows only once the Deadline has passed, as "Time is up" does. A Deadline falls a whole
     * number of days after a Move, so a fresh Move's Time Left sits in the middle of its rounding, and
     * both phones read the same through minutes of clock skew.
     */
    fun timeLeft(ms: Long): String = oneUnit(ms, days = true)

    fun yourMoveLeft(ms: Long) = "$YOUR_MOVE · ${timeLeft(ms)}"

    fun theirMoveLeft(ms: Long) = "$THEIR_MOVE · ${timeLeft(ms)}"

    const val THEIR_MOVE = "Their move"

    /** W4, U2: in place of "Your move · 2d" and "Their move · 2d" while the Game is Live (G3). */
    const val LIVE_YOUR_MOVE = "Live · Your move"
    const val LIVE_THEIR_MOVE = "Live · Their move"

    /** The invite's strip (W4, W12): "Expires in 48h", in hours (an invite lasts 48) to the nearest, then minutes rounded up. */
    fun expiresIn(ms: Long) = "Expires in " + oneUnit(ms, days = false)

    /** Find an opponent's waiting Ticket (it lasts 7 days, PV13): "Expires in 7d", in days from 48 hours, as Time Left. */
    fun ticketExpiresIn(ms: Long) = "Expires in " + oneUnit(ms, days = true)

    /**
     * W12's rounding: under an hour, minutes rounded up; then hours to the nearest, half up, while
     * under 48 would show; above that, with [days], days to the nearest, half up. Clamped to a year
     * first, so a nonsense Deadline can't overflow the sums.
     */
    private fun oneUnit(ms: Long, days: Boolean): String {
        if (ms <= 0) return "0m"
        val left = ms.coerceAtMost(365 * DAY_MS)
        val minutes = (left + MINUTE_MS - 1) / MINUTE_MS
        if (minutes < 60) return "${minutes}m"
        val hours = (left + HOUR_MS / 2) / HOUR_MS
        if (!days || hours < 48) return "${hours}h"
        val wholeDays = (left + DAY_MS / 2) / DAY_MS
        return "${wholeDays}d"
    }

    /**
     * Home's entry (W6, LD1, PV62): "Play online", with LightOS's asterisk, "Play online*", while some
     * row of Play online has Unseen News.
     */
    fun playOnline(unseen: Boolean) = if (unseen) "$PLAY_ONLINE*" else PLAY_ONLINE

    /** [playOnline]'s spoken label: the asterisk read as "new". */
    fun playOnlineDescription(unseen: Boolean) = if (unseen) "$PLAY_ONLINE$SPOKEN_NEW" else PLAY_ONLINE

    /** A Play online row (W6), with LightOS's asterisk after the code while its Game has Unseen News (PV62): "ABCD* · Your move · 2d". */
    fun friendRow(label: String, state: String, unseen: Boolean = false) = "$label${asterisk(unseen)} · $state"

    /**
     * [friendRow]'s spoken label (PV62): the asterisk read as "new", and Time Left in words, "ABCD, new ·
     * Your move · 2 days".
     */
    fun friendRowDescription(label: String, state: String, unseen: Boolean = false) =
        "$label${spokenNew(unseen)} · ${spokenTimes(state)}"

    private const val SPOKEN_NEW = ", new"

    private val SHORT_TIME = Regex("""\b(\d+)([dhm])\b""")

    private fun asterisk(unseen: Boolean) = if (unseen) "*" else ""

    private fun spokenNew(unseen: Boolean) = if (unseen) SPOKEN_NEW else ""

    /** "2d", "5h" and "40m" in [text] as words: "2 days", "5 hours", "40 minutes" ("1 day" for one). */
    private fun spokenTimes(text: String) = SHORT_TIME.replace(text) { match ->
        val (count, unit) = match.destructured
        val word = when (unit) {
            "d" -> "day"
            "h" -> "hour"
            else -> "minute"
        }
        count + " " + word + if (count == "1") "" else "s"
    }

    // ---- Notifications (PV52): LightOS shows a title and a line, one notification for Chess ----

    /**
     * Several Games with news: "Your move" over "2 games" (owner, 2026-12-03); with the Ticket's offer
     * among them, "1 game · Someone is waiting" (PV61).
     */
    fun games(count: Int, offer: Boolean = false): String {
        val games = if (count == 1) "1 game" else "$count games"
        return if (offer) "$games · $SOMEONE_WAITING" else games
    }

    /** The opponent's Move: "Your move" over "ABCD played Nf3" (owner, 2026-12-03). */
    fun played(label: String, san: String) = "$label played $san"

    fun offeredDraw(label: String) = "$label offered a draw"

    const val REMATCH_OFFERED_TITLE = "Rematch offered"

    fun offeredRematch(label: String) = "$label offered a rematch"

    /** Find an opponent's Ticket has an offer its page hasn't shown (PV61): "Someone is waiting" over "at 1 day per move". */
    const val SOMEONE_WAITING = "Someone is waiting"

    fun offerWaiting(days: Int) = "at ${dayCount(days)} per move"

    /** A code joined: "Your move" (or "Game started" when the opponent moves first) over "ABCD joined". */
    const val GAME_STARTED = "Game started"

    fun joined(label: String) = "$label joined"

    /** Find an opponent paired a Ticket while its page was closed: "Match found" over "ABCD · You play Black". */
    const val MATCH_FOUND = "Match found"

    fun matchFound(label: String, side: Side) = friendRow(label, "You play ${sideName(side)}")

    /** A Game the user didn't end: "Game over" over "ABCD · You won by resignation" (the strip's Result, W4). */
    const val GAME_OVER = "Game over"

    fun gameOver(label: String, result: Result?, userSide: Side) = friendRow(label, friendResult(result, userSide))

    /** A Deadline Reminder: "Your move" over "ABCD · 4h left". */
    fun reminder(label: String, left: Long) = friendRow(label, "${timeLeft(left)} left")

    /** The Notifications page (PV52), from Settings (PV72): one switch per group. */
    const val NOTIFICATIONS = "Notifications"
    const val ON = "On"
    const val OFF = "Off"

    fun groupName(group: NotificationGroup) = when (group) {
        NotificationGroup.MOVES -> "Moves"
        NotificationGroup.OFFERS -> "Offers"
        NotificationGroup.ENDINGS -> GAME_OVER
        NotificationGroup.REMINDERS -> "Reminders"
    }

    /** A switch's row: "Moves · On". */
    fun switchRow(group: NotificationGroup, on: Boolean) = friendRow(groupName(group), if (on) ON else OFF)

    /** What each group covers, under its row. */
    fun groupNote(group: NotificationGroup) = when (group) {
        NotificationGroup.MOVES -> "Your opponent moved, joined your code, or Find an opponent paired you."
        NotificationGroup.OFFERS -> "A draw, a rematch, fax numbers or a game is offered, or someone waits at other days."
        NotificationGroup.ENDINGS -> "A game ended by your opponent, or on time."
        NotificationGroup.REMINDERS -> "Your move, a quarter of its time left and 4 hours before it runs out."
    }

    /** With POST_NOTIFICATIONS not granted: a row that asks LightOS again. */
    const val ALLOW_NOTIFICATIONS = "Allow notifications"

    /**
     * The one-time Notifications page after Play online's notice (PV52, owner 2026-12-06): what Chess
     * will notify about, over the four switches, three lines on the LP3 (`OnlinePagesFitTest`).
     */
    const val NOTIFICATIONS_SETUP = "Chess can tell you when it's your move or you get an offer, and before your time runs out."

    /** The one-time Notifications page's button: saves the switches, and asks LightOS if one is on. */
    const val CONTINUE = "Continue"

    /** A Games row for a Correspondence Game (W5): "2026.09.28 · ABCD · Won". */
    fun friendGamesRow(date: String, label: String, result: Result?, userSide: Side): String =
        listOf(date, label, resultWord(result, userSide)).joinToString(" · ")

    /** The same row for a finished Game in History (PV97), from its winner (null: a draw), with no replay. */
    fun friendGamesRow(date: String, label: String, winner: Side?, userSide: Side): String =
        listOf(date, label, outcomeWord(winner, userSide)).joinToString(" · ")

    /**
     * What each [com.yarosz.chess.correspondence.Refusal] says (W10), in the strip for 5 s or on the page
     * that asked. Enter code's errors are W6's. [Refusal.OFFLINE] reads by [reach] ([unreachable]).
     */
    fun refusal(reason: Refusal, reach: Reach = Reach.UNKNOWN): String = when (reason) {
        Refusal.NOT_ALLOWED -> "Not allowed now"
        Refusal.CAP_REACHED -> FIVE_AT_ONCE
        Refusal.NO_SUCH_GAME -> GAME_DELETED
        Refusal.HALTED -> "This game stopped"
        Refusal.BAD_CODE -> "Not a code"
        Refusal.INVITE_NOT_FOUND -> "No such code"
        Refusal.INVITE_USED -> "Code already used"
        Refusal.ALREADY_REDEEMED -> "Your friend joined"
        Refusal.RATE_LIMITED -> "Try again in a minute"
        Refusal.NEEDS_UPDATE -> UPDATE_CHESS
        Refusal.OFFLINE -> unreachable(reach)
        Refusal.ROLLED_BACK -> "The game moved on"
        Refusal.REFEREE -> "ChessFax refused it"
        Refusal.TOO_EARLY -> NOT_YET
        Refusal.NOT_SAVED -> "Couldn't save"
        Refusal.TIME_UP -> TIME_IS_UP
        Refusal.TICKET_EXPIRED -> NO_OPPONENT
        Refusal.ALREADY_MATCHED -> "Opponent found"
        Refusal.MATCHMAKER_FULL -> "Try again in a minute"
        Refusal.NO_TICKET_WAITING -> NO_ONE_WAITING_THERE
        Refusal.OFFER_NOT_SENT -> OFFER_NOT_SENT
        Refusal.MOVE_PLAYED -> MOVE_PLAYED
        Refusal.CANCEL_TOO_EARLY -> NOT_YET
        Refusal.CANCEL_UNAVAILABLE -> CANCEL_UNAVAILABLE
    }

    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L

    fun toMove(side: Side) = if (side == Side.WHITE) WHITE_TO_MOVE else BLACK_TO_MOVE

    /** The strip's status in Review: the Ply shown and the latest one. */
    fun review(ply: Int, latest: Int) = "Review · $ply of $latest"

    /** A signed rating change: "+12", "−9" (a real minus sign), "+0". */
    fun delta(delta: Int) = if (delta < 0) "−${-delta}" else "+$delta"

    /** The result strip (D1): "Solved +12", "Failed −9", "Solved, unrated". */
    fun result(state: AttemptState, rated: Boolean, delta: Int?, solutionShown: Boolean): String = when {
        state == AttemptState.HINTED -> if (solutionShown) UNRATED_HINTED else UNRATED_SOLVED
        !rated -> if (state == AttemptState.SOLVED) UNRATED_SOLVED else UNRATED_FAILED
        state == AttemptState.SOLVED -> "Solved ${delta(delta ?: 0)}"
        else -> "Failed ${delta(delta ?: 0)}"
    }

    /** A Past Puzzles row (N14): the Puzzle Rating, the result and the change. */
    fun historyRow(puzzleRating: Int, state: AttemptState, delta: Int, solutionShown: Boolean) =
        "$puzzleRating · " + result(state, rated = true, delta = delta, solutionShown = solutionShown)

    /** A Missed row: the Puzzle Rating and how it was missed. */
    fun missedRow(puzzleRating: Int, state: AttemptState) =
        "$puzzleRating · " + if (state == AttemptState.HINTED) "Hinted" else "Failed"

    /** The strip's Result in a Game against the computer, from the user's view (F8: the computer never resigns). */
    fun gameResult(result: Result?, userSide: Side): String = when (result) {
        null -> UNFINISHED
        is Result.Win -> when {
            result.by == WinReason.RESIGNATION -> if (result.winner == userSide) "You won by resignation" else "You resigned"
            // A Game against the computer has no clock; a Correspondence Game's timeout has its copy below (v3 PR 2).
            result.by == WinReason.TIME -> if (result.winner == userSide) "You won on time" else "You lost on time"
            result.winner == userSide -> "You won by checkmate"
            else -> "You lost by checkmate"
        }
        is Result.Draw -> when (result.by) {
            DrawReason.AGREEMENT -> DRAW_AGREED
            DrawReason.STALEMATE -> "Draw by stalemate"
            DrawReason.REPETITION -> "Draw by repetition"
            DrawReason.FIFTY_MOVE_RULE -> "Draw by the 50-move rule"
            DrawReason.INSUFFICIENT_MATERIAL -> "Draw: insufficient material"
        }
    }

    /** A Games row (F11): "2026.09.28 · Level 3 · Won". */
    fun gamesRow(date: String, level: Int?, result: Result?, userSide: Side): String =
        listOfNotNull(date, level?.let { "$LEVEL $it" }, resultWord(result, userSide)).joinToString(" · ")

    /** An In-person Game's History row (PV100): "In person" where the Level goes, the Result by colour. */
    fun inPersonGamesRow(date: String, result: Result?): String = inPersonGamesRow(date, (result as? Result.Win)?.winner, result == null)

    /** The same row from History's stored fields (PV97), with no PGN read. */
    fun inPersonGamesRow(date: String, winner: Side?, unfinished: Boolean): String =
        listOf(date, IN_PERSON, if (unfinished) UNFINISHED else inPersonOutcome(winner)).joinToString(" · ")

    /** White won, Black won, Draw or Unfinished: an In-person Game has no "you". */
    fun inPersonResultWord(result: Result?): String = if (result == null) UNFINISHED else inPersonOutcome((result as? Result.Win)?.winner)

    private fun inPersonOutcome(winner: Side?): String = when (winner) {
        null -> "Draw"
        Side.WHITE -> "White won"
        Side.BLACK -> "Black won"
    }

    const val IN_PERSON = "In person"
    const val PLAY_IN_PERSON = "Play in person"
    const val AGREE_DRAW = "Agree to a draw"

    /** The In-person board's Result (PV100): it names the Side, as "White won by checkmate"; the draws read as against the computer. */
    fun inPersonResult(result: Result?): String = when (result) {
        is Result.Win -> if (result.by == WinReason.RESIGNATION) "${sideName(result.winner.opponent)} resigned" else "${sideName(result.winner)} won by checkmate"
        else -> gameResult(result, Side.WHITE)
    }

    /** The In-person Menu's Facing row, which opens the Facing page (PV99): "Phone · Slide it across". */
    fun facingRow(facing: Facing) = "$FACING · ${facingName(facing)}"

    fun facingName(facing: Facing) = when (facing) {
        Facing.PASS -> "Hand it over"
        Facing.ACROSS -> "Slide it across"
    }

    /** The line under each Facing's name, on the new-game page and the Facing page (PV99). */
    fun facingNote(facing: Facing) = when (facing) {
        Facing.PASS -> "Your pieces are at the bottom."
        Facing.ACROSS -> "The screen rotates to face the player to move."
    }

    const val FACING = "Phone"

    /** The same row from History's stored fields (PV97), with no PGN read. */
    fun gamesRow(date: String, level: Int?, winner: Side?, unfinished: Boolean, userSide: Side): String =
        listOfNotNull(date, level?.let { "$LEVEL $it" }, if (unfinished) UNFINISHED else outcomeWord(winner, userSide)).joinToString(" · ")

    /** Won, Lost, Draw or Unfinished, from the user's view. */
    fun resultWord(result: Result?, userSide: Side): String = when (result) {
        null -> UNFINISHED
        is Result.Draw -> outcomeWord(null, userSide)
        is Result.Win -> outcomeWord(result.winner, userSide)
    }

    /** Won, Lost, or Draw when [winner] is null, from the user's view. */
    private fun outcomeWord(winner: Side?, userSide: Side): String = when (winner) {
        null -> "Draw"
        userSide -> "Won"
        else -> "Lost"
    }

    /** Level 8's Think Time: "3 s". */
    fun seconds(seconds: Int) = "$seconds s"

    fun thinkTimeRow(seconds: Int) = "$THINK_TIME · ${seconds(seconds)}"

    /** After an offer, the Move from which the next may come (G1). */
    fun offerDrawFrom(move: Int) = "Offer draw again at move $move"

    /** A Moves row's number: "12.". */
    fun moveNumber(number: Int) = "$number."

    /** The Puzzles page's last row (N12): "Player Rating · (1176)", the one place outside its own page it shows (Q1). */
    fun ratingRow(text: String) = "$PLAYER_RATING · $text"

    /** The Puzzles page's first row (N12): what a tap will do, never a Puzzle's id. */
    fun puzzlesStart(start: PuzzlesStart) = when (start) {
        PuzzlesStart.CONTINUE -> CONTINUE_PUZZLE
        PuzzlesStart.NEXT -> NEXT_PUZZLE
        PuzzlesStart.BACK_TO_RATED -> BACK_TO_RATED
        PuzzlesStart.START -> START
        PuzzlesStart.FINISHED -> PACK_FINISHED
    }

    fun missedCount(count: Int) = "$MISSED · $count"

    /** The Piece Set's name in the Menu (P2). */
    fun pieceSetName(set: PieceSet) = when (set) {
        PieceSet.GEOMETRIC -> "Geometric"
        PieceSet.ROUNDED -> "Rounded"
    }

    /** Puzzle Difficulty's name in the Menu (PD2), Lichess's words. */
    fun difficultyName(difficulty: PuzzleDifficulty) = when (difficulty) {
        PuzzleDifficulty.EASIEST -> "Easiest"
        PuzzleDifficulty.EASIER -> "Easier"
        PuzzleDifficulty.NORMAL -> "Normal"
        PuzzleDifficulty.HARDER -> "Harder"
        PuzzleDifficulty.HARDEST -> "Hardest"
    }

    /** The Puzzle Menu's Difficulty row (PD2): "Difficulty · Easier"; a tap moves to the next one. */
    fun difficultyRow(difficulty: PuzzleDifficulty) = "$DIFFICULTY · ${difficultyName(difficulty)}"

    /** A board Menu's Pieces row (P2, N17): the Piece Set in use; a tap moves to the next one. */
    fun piecesRow(set: PieceSet) = "$PIECES · ${pieceSetName(set)}"

    /**
     * The Puzzle board's Menu's last lines (A9 with D7, S1, N18): the Puzzle on screen by its Lichess id,
     * then its page on lichess.org on a line of its own, since Android would otherwise break the address
     * at a slash. Text, not a link: the phone has no browser and Chess never uses the network (D5).
     */
    fun puzzleLines(id: String) = listOf("Puzzle $id", "lichess.org/training/$id")

    /**
     * A finished online Game's Menu line (PV39), "Log code: ebay paper spout": a label that finds the
     * Game in the Public Log, never a key or password. The code's spaces don't break, so in the rare
     * code too wide for one Menu line the three words go to the second line together.
     */
    fun logCode(code: String) = "Log code: " + code.replace(' ', '\u00A0')

    /**
     * The captured-pieces row's accessibility label (P3), the Side at the [bottom] first (J1: the
     * row's right end, the user's captures as a rule): "Captured by White: two pawns, a queen.
     * Captured by Black: a knight. White is ahead by 7." A Side that has taken nothing is left out;
     * "Material is even." when neither leads.
     */
    fun capturedPieces(captured: CapturedPieces, bottom: Side): String {
        val sentences = mutableListOf<String>()
        for (side in listOf(bottom, bottom.opponent)) {
            val taken = captured.by(side)
            if (taken.isEmpty()) continue
            val kinds = CapturedPieces.ORDER.mapNotNull { kind -> taken.count { it == kind }.takeIf { it > 0 }?.let { pieceCount(it, kind) } }
            sentences += "Captured by ${sideName(side)}: ${kinds.joinToString(", ")}."
        }
        val leader = captured.leader
        sentences += if (leader == null) MATERIAL_EVEN else "${sideName(leader)} is ahead by ${kotlin.math.abs(captured.lead)}."
        return sentences.joinToString(" ")
    }

    const val MATERIAL_EVEN = "Material is even."

    fun sideName(side: Side) = if (side == Side.WHITE) WHITE else BLACK

    /** "a pawn", "two pawns", up to fifteen in words (a Side can take at most fifteen pieces). */
    private fun pieceCount(n: Int, kind: PieceType): String {
        val name = kind.name.lowercase()
        return if (n == 1) "a $name" else "${COUNT_WORDS.getOrElse(n - 1) { n.toString() }} ${name}s"
    }

    private val COUNT_WORDS = listOf(
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
        "twelve", "thirteen", "fourteen", "fifteen",
    )
}
