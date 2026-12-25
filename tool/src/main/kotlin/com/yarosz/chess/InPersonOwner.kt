package com.yarosz.chess

import android.util.Log
import androidx.annotation.VisibleForTesting
import com.yarosz.chess.board.Motion
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.InPersonFlow
import com.yarosz.chess.games.InPersonState
import com.yarosz.chess.games.InPersonStore
import com.yarosz.chess.games.PgnHistory
import com.yarosz.chess.games.PgnHistoryStore
import com.yarosz.chess.games.PgnRecord
import com.yarosz.chess.rules.Move
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The one owner of In-person Games in this process (PV98): the [InPersonState] and `in-person.json`,
 * as [GameOwner] is for the computer's, with no engine, Book, Hint or clock. Every change happens on
 * the main thread and is written on [io] at once (a force-stop skips onAppPause); [pause] writes on
 * the calling thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InPersonOwner(
    filesDir: File,
    /** The main thread; a test passes an unconfined scope. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** The one thread that writes the files; a test can hold its work. */
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    private val store = InPersonStore(filesDir)

    /** `history-in-person.json` (PV97): every finished In-person Game but the newest, which a Takeback at the Result can reopen (PV100). */
    private val pgnHistory = PgnHistory(filesDir, PgnHistoryStore.IN_PERSON_FILE, PgnRecord.IN_PERSON)

    private val states = MutableStateFlow<InPersonState?>(null)

    /** Null until `in-person.json` is read. */
    val state: StateFlow<InPersonState?> = states

    private val motions = MutableStateFlow<Motion?>(null)

    /** A Move made by tap-tap, sliding in from its origin (Z1). */
    val motion: StateFlow<Motion?> = motions
    private var motionId = 0
    private var slideEnd: Job? = null

    private val histories = MutableStateFlow<List<PgnRecord>>(emptyList())

    /** The finished In-person Games that read, newest first, as History lists them, unread (PV97). */
    val history: StateFlow<List<PgnRecord>> = histories

    private val awakeFlow = MutableStateFlow(false)

    /** Keep the screen on while the Game goes on and the last touch or wheel event was under 5 minutes ago (contradiction 4). */
    val awake: StateFlow<Boolean> = awakeFlow
    private var recentInput = true
    private var idle: Job? = null
    private var paused = true

    init {
        scope.launch {
            states.value = withContext(Dispatchers.Default) {
                pgnHistory.load()
                InPersonFlow.open(store.load())
            }
            refreshHistory()
            // in-person.json with its finished Games: all but the newest move at the first start (PV97).
            scope.launch(io) { if (moveFinished()) states.value?.let { runCatching { store.save(it.data) } } }
            updateAwake()
        }
    }

    /** [move] for the Side to move; [slide]: made by tap-tap, so it slides in (Z1). */
    fun play(move: Move, slide: Boolean = false) {
        touched()
        val before = states.value ?: return
        val next = InPersonFlow.play(before, move)
        if (next === before) return
        // The Move first, then its slide, as in GameOwner.
        set(next)
        if (slide) slide(move) else clearSlide()
    }

    fun takeback() {
        clearSlide()
        act(InPersonFlow::takeback)
    }

    fun agreeDraw() = act(InPersonFlow::agreeDraw)

    /** Resign's first tap asks for a second; returns true when the Game is over. */
    fun resign(): Boolean {
        act(InPersonFlow::resign)
        return states.value?.over == true
    }

    fun cancelConfirm() {
        states.value?.let { set(InPersonFlow.cancelConfirm(it)) }
    }

    fun setFacing(facing: Facing) = act { InPersonFlow.setFacing(it, facing) }

    /** A new Game with [facing], one tap (LD4); false only when no state is loaded yet. */
    fun start(facing: Facing): Boolean {
        touched()
        val before = states.value ?: return false
        clearSlide()
        set(InPersonFlow.start(before, facing, LocalDate.now().format(DATE)))
        return true
    }

    /** A touch or a wheel event: restarts the five minutes (contradiction 4). */
    fun touched() {
        recentInput = true
        idle?.cancel()
        idle = scope.launch {
            delay(PuzzleOwner.AWAKE_MS)
            recentInput = false
            updateAwake()
        }
        updateAwake()
    }

    /** onAppPause, or the board leaving: the file is written now, on this thread (PLATFORM.md). */
    fun pause() {
        paused = true
        updateAwake()
        val state = states.value ?: return
        runCatching { store.save(state.data) }.onFailure { Log.w(TAG, "in-person.json save failed", it) }
    }

    fun resume() {
        paused = false
        touched()
    }

    private fun act(change: (InPersonState) -> InPersonState) {
        touched()
        val state = states.value ?: return
        set(change(state))
    }

    /** Test only: runs inside [set]'s update, between reading the state and writing it. */
    @VisibleForTesting
    internal var writing: ((InPersonState?) -> Unit)? = null

    /**
     * Writes [next], built from a state read earlier, through one atomic update that drops the Games
     * History already holds: the move runs on [io] and removes them meanwhile, and a plain write would
     * put them back (PV97).
     */
    private fun set(proposed: InPersonState) {
        var before: InPersonState? = null
        val next = states.updateAndGet { current ->
            before = current
            writing?.invoke(current)
            unmoved(proposed)
        }!!
        if (next.data != before?.data) {
            if (next.data.finished != before?.data?.finished) refreshHistory()
            scope.launch(io) {
                moveFinished()
                val latest = states.value ?: return@launch
                runCatching { store.save(latest.data) }.onFailure { Log.w(TAG, "in-person.json save failed", it) }
            }
        }
        updateAwake()
    }

    private fun slide(move: Move) {
        val motion = Motion(move, ++motionId, Motion.ENGINE_MS)
        motions.value = motion
        slideEnd?.cancel()
        slideEnd = scope.launch {
            delay(GameOwner.SLIDE_KEPT_MS)
            if (motions.value == motion) motions.value = null
        }
    }

    /** The latest History read; an older one still running would overwrite a newer one. */
    private var historyRead: Job? = null

    private fun clearSlide() {
        slideEnd?.cancel()
        motions.value = null
    }

    private fun refreshHistory() {
        val data = states.value?.data ?: return
        historyRead?.cancel()
        historyRead = scope.launch {
            histories.value = withContext(Dispatchers.Default) { pgnHistory.rows(data.finished) }
        }
    }

    private fun unmoved(state: InPersonState): InPersonState {
        val finished = pgnHistory.unmoved(state.data.finished)
        return if (finished === state.data.finished) state else state.copy(data = state.data.copy(finished = finished))
    }

    /** Moves the finished Games but the newest to `history-in-person.json` ([PgnHistory], PV97). Runs on [io]; true when something moved. */
    private fun moveFinished(): Boolean {
        val gone = try {
            pgnHistory.move(states.value?.data?.finished.orEmpty())
        } catch (e: IOException) {
            Log.w(TAG, "history-in-person.json save failed", e)
            return false
        }
        if (gone.isEmpty()) return false
        states.update { s -> s?.let(::unmoved) }
        refreshHistory()
        return true
    }

    private fun updateAwake() {
        awakeFlow.value = !paused && recentInput && states.value?.inPlay == true
    }

    companion object {
        private const val TAG = "Chess"
        private val DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd")
        private val owners = HashMap<String, InPersonOwner>()

        /** The process's owner of [filesDir], made the first time it is asked for. */
        fun of(filesDir: File): InPersonOwner = synchronized(owners) {
            owners.getOrPut(filesDir.canonicalPath) {
                WhatsNewOwner.of(filesDir) // before this store's first file: PV63
                InPersonOwner(filesDir)
            }
        }
    }
}
