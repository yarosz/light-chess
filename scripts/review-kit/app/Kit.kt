package com.yarosz.chess.review

import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.yarosz.chess.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One thing the owner did, [atMs] on the uptime clock. */
@Serializable
data class TrailEvent(val atMs: Long, val kind: String, val detail: String)

/** One item the Mac asks the owner to review (`review.json`, pushed by `review-kit.py push`). */
@Serializable
data class ReviewItem(val id: String, val title: String, val ask: String, val screen: String = "", val where: String = "")

@Serializable
data class ReviewList(val items: List<ReviewItem> = emptyList())

/** Where the finger was when the hold began, in pixels of the screen's content and as a fraction of it. */
@Serializable
data class Spot(val x: Float, val y: Float, val fx: Float, val fy: Float, val width: Int, val height: Int)

/** `item.json`: everything about one memo but its media. */
@Serializable
data class MemoInfo(
    val id: String,
    val time: String,
    val screen: String,
    val spot: Spot,
    val durationMs: Long,
    val review: ReviewItem?,
    val build: String,
    val frames: Int,
)

/**
 * The review kit's state for the whole process: the trail of the last [TRAIL_MS], about one frame a second, the
 * memo being recorded, and the review list. Everything lives under the app's own files, `files/review`: the Mac
 * pulls `inbox/<id>/` once its `ready` file exists, and pushes `review.json`.
 */
object Kit {
    const val TRAIL_MS = 15_000L
    const val LISTENING = "Listening"
    private const val FRAMES = 15
    private const val RATE = 16_000
    private const val MAX_MEMO_MS = 120_000L
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    val dir: File = listOf("/data/user/0", "/data/data").map { File("$it/${BuildConfig.APPLICATION_ID}/files") }
        .firstOrNull { it.isDirectory }.let { File(it ?: File("/data/user/0/${BuildConfig.APPLICATION_ID}/files"), "review") }
    private val inbox = File(dir, "inbox")
    private val doneFile = File(dir, "done.txt")
    private val listFile = File(dir, "review.json")

    /** One worker, so a stop always lands after its start and files are written in order. */
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Starts and stops memos: it outlives any one screen. */
    val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val trail = ArrayDeque<TrailEvent>()
    private val frames = ArrayDeque<Pair<Long, Bitmap>>()

    /** What the marker says: null when nothing shows. */
    val notice = MutableStateFlow<String?>(null)

    private val _list = MutableStateFlow(ReviewList())
    val list: StateFlow<ReviewList> = _list
    private val _done = MutableStateFlow<Set<String>>(emptySet())
    val done: StateFlow<Set<String>> = _done

    /** The item the owner last chose on the For review page: their memos belong to it until they choose another. */
    var chosen: ReviewItem? = null

    fun now(): Long = android.os.SystemClock.uptimeMillis()

    @Synchronized
    fun log(kind: String, detail: String) {
        val at = now()
        trail.addLast(TrailEvent(at, kind, detail))
        while (trail.isNotEmpty() && at - trail.first().atMs > TRAIL_MS) trail.removeFirst()
    }

    @Synchronized
    private fun trailSince(at: Long): List<TrailEvent> = trail.filter { it.atMs <= at && at - it.atMs <= TRAIL_MS }

    @Synchronized
    private fun duringHold(at: Long): List<TrailEvent> = trail.filter { it.atMs > at }

    @Synchronized
    fun frame(bitmap: Bitmap) {
        val at = now()
        frames.addLast(at to bitmap)
        while (frames.size > FRAMES) frames.removeFirst().second.recycle()
    }

    @Synchronized
    private fun framesSince(at: Long): List<Bitmap> = frames.filter { at - it.first <= TRAIL_MS }.map { it.second }

    /** Reads `review.json` and `done.txt` again: the Mac may have pushed a new list. */
    fun reload() = io.launch {
        _list.value = runCatching { json.decodeFromString<ReviewList>(listFile.readText()) }.getOrDefault(ReviewList())
        _done.value = runCatching { doneFile.readLines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet())
    }

    /** The item a memo made on [screen] belongs to: the chosen one, else the first not done whose screen is [screen]. */
    fun itemFor(screen: String): ReviewItem? =
        chosen ?: _list.value.items.firstOrNull { it.screen == screen && it.id !in _done.value }

    @Volatile private var memo: Memo? = null

    /** [before] and [frames] are taken as the hold starts: a long memo would otherwise push them out of the trail. */
    private class Memo(
        val id: String,
        val at: Long,
        val screen: String,
        val spot: Spot,
        val shot: Bitmap?,
        val audio: AudioRecord,
        val before: List<TrailEvent>,
        val frames: List<Bitmap>,
    ) {
        val pcm = ByteArrayOutputStream()
        @Volatile var running = true
        val reader = Thread {
            val buffer = ByteArray(4096)
            while (running) {
                val n = audio.read(buffer, 0, buffer.size)
                if (n < 0) running = false
                if (n > 0) pcm.write(buffer, 0, n)
                if (pcm.size() > RATE * 2 * MAX_MEMO_MS / 1000) {
                    running = false
                    runCatching { audio.stop() }
                    notice.value = "Let go to save"
                }
            }
        }
    }

    /**
     * Starts a memo: the microphone, with [shot] taken before the marker drew. False when the microphone won't open,
     * which is when RECORD_AUDIO isn't granted: the caller asks LightOS for it.
     */
    fun start(screen: String, spot: Spot, shot: Bitmap?): Boolean {
        stop()
        val at = now()
        log("hold", "%.0f,%.0f".format(spot.x, spot.y))
        val audio = try {
            val size = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(8192)
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 2)
        } catch (e: Exception) {
            null
        }
        if (audio == null || audio.state != AudioRecord.STATE_INITIALIZED) {
            audio?.release()
            return false
        }
        try {
            audio.startRecording()
        } catch (e: Exception) {
            audio.release()
            return false
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val frames = framesSince(at).mapNotNull { it.copy(Bitmap.Config.ARGB_8888, false) }
        memo = Memo(stamp, at, screen, spot, shot, audio, trailSince(at), frames).also { it.reader.start() }
        notice.value = LISTENING
        return true
    }

    /** Ends the memo and writes its bundle; the `ready` file goes last, so the Mac never pulls half a bundle. */
    fun stop() {
        val m = memo ?: return
        memo = null
        m.running = false
        val durationMs = now() - m.at
        val trailNow = m.before + duringHold(m.at)
        val framesNow = m.frames
        val item = itemFor(m.screen)
        notice.value = "Saving"
        io.launch {
            try {
                save(m, durationMs, trailNow, framesNow, item)
            } catch (e: Exception) {
                File(inbox, m.id).deleteRecursively()
                say("Memo not saved")
            } finally {
                m.shot?.recycle()
                framesNow.forEach { it.recycle() }
            }
        }
    }

    private suspend fun save(m: Memo, durationMs: Long, trailNow: List<TrailEvent>, framesNow: List<Bitmap>, item: ReviewItem?) {
        m.reader.join()
        runCatching { m.audio.stop() }
        m.audio.release()
        val out = File(inbox, m.id)
        out.mkdirs()
        File(out, "memo.wav").writeBytes(wav(m.pcm.toByteArray()))
        m.shot?.let { png(it, File(out, "shot.png")) }
        val frameDir = File(out, "frames").apply { mkdirs() }
        framesNow.forEachIndexed { i, b -> png(b, File(frameDir, "%02d.png".format(i))) }
        val events = trailNow.map { it.copy(atMs = it.atMs - m.at) }
        File(out, "trail.json").writeText(json.encodeToString(events))
        val time = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply { timeZone = TimeZone.getDefault() }.format(Date())
        val info = MemoInfo(m.id, time, m.screen, m.spot, durationMs, item, "${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME}", framesNow.size)
        File(out, "item.json").writeText(json.encodeToString(info))
        File(out, "ready").writeText("")
        if (item != null && item.id !in _done.value) {
            doneFile.appendText(item.id + "\n")
            _done.value = _done.value + item.id
        }
        if (memo == null) {
            notice.value = "Memo saved"
            kotlinx.coroutines.delay(1500)
            if (notice.value == "Memo saved") notice.value = null
        }
    }

    fun recording(): Boolean = memo != null

    fun say(text: String, ms: Long = 3000) {
        notice.value = text
        io.launch {
            kotlinx.coroutines.delay(ms)
            if (notice.value == text) notice.value = null
        }
    }

    private fun png(bitmap: Bitmap, file: File) {
        val soft = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        file.outputStream().use { soft.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (soft !== bitmap) soft.recycle()
    }

    private fun wav(pcm: ByteArray): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(RATE); putInt(RATE * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(pcm.size)
        }
        return header.array() + pcm
    }
}
