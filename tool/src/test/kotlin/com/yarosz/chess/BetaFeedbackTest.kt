package com.yarosz.chess

import com.yarosz.chess.board.PieceSet
import com.yarosz.chess.relay.Feedback
import com.yarosz.chess.relay.OkHttpTransport
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayRequest
import com.yarosz.chess.relay.RelayResponse
import java.io.IOException
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import okhttp3.ResponseBody.Companion.toResponseBody

/** Beta feedback (PV76): the review page shows the body SEND sends, nothing goes before SEND, and how the Relay's answers read. */
class BetaFeedbackTest {

    /** A Relay that answers [answer] and keeps every request. */
    private class Relay(var answer: () -> RelayResponse = { RelayResponse(204, "") }) {
        val requests = mutableListOf<RelayRequest>()
        val client = RelayClient { request -> requests += request; answer() }
    }

    private val relay = Relay()
    private var features = listOf(BetaFeature.FAX_NUMBERS)
    private fun flow() = FeedbackFlow({ features }, version = "0.7.7")

    private suspend fun FeedbackFlow.sendTo(relay: Relay, reach: Reach = Reach.ANSWERED) = send { FeedbackResult.of(relay.client.feedback(it), reach) }

    private fun review(flow: FeedbackFlow) = assertIs<FeedbackStep.Review>(flow.step.value)

    @Test
    fun `the review page shows the message, then the version and the betas on as what goes with it`() = runBlocking {
        val flow = flow()
        flow.typed("  The Menu said \"Swap\" twice.\nThen nothing.  ")
        val shown = FeedbackReview.lines(review(flow).feedback)
        flow.sendTo(relay)
        val request = relay.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/v3/feedback", request.path)
        assertNull(request.bearer, "no Seat, no key")
        val body = Protocol.json.decodeFromString(Feedback.serializer(), checkNotNull(request.body))
        assertEquals(
            listOf(
                "The Menu said \"Swap\" twice.\nThen nothing.",
                "With it, so we know what you were using:",
                "Chess 0.7.7",
                "Beta: Fax numbers",
            ),
            shown,
            "display names on screen, no identifiers",
        )
        assertEquals(Feedback("The Menu said \"Swap\" twice.\nThen nothing.", "0.7.7", listOf("fax-numbers")), body)
        assertEquals(setOf("message", "version", "features"), Protocol.json.parseToJsonElement(request.body!!).jsonObject.keys, "nothing else is sent")
    }

    @Test
    fun `with no beta on, the review page has no Beta line`() {
        features = emptyList()
        val flow = flow()
        flow.typed("Hello")
        assertEquals(listOf("Hello", "With it, so we know what you were using:", "Chess 0.7.7"), FeedbackReview.lines(review(flow).feedback))
    }

    @Test
    fun `nothing is sent before SEND, typing, the review page and back to edit send nothing`() = runBlocking {
        val flow = flow()
        flow.typed("first")
        flow.edit()
        assertEquals(FeedbackStep.Typing, flow.step.value)
        assertEquals("first", flow.draft, "back edits the same words")
        flow.typed("second")
        assertEquals(emptyList(), relay.requests)
        flow.sendTo(relay)
        assertEquals("second", Protocol.json.decodeFromString(Feedback.serializer(), relay.requests.single().body!!).message)
        assertEquals(FeedbackStep.Sent, flow.step.value)
        flow.edit()
        assertEquals(FeedbackStep.Sent, flow.step.value, "the review page closing once sent edits nothing")
    }

    @Test
    fun `an empty message opens the editor again`() {
        val flow = flow()
        flow.typed("  \n ")
        assertEquals(FeedbackStep.Typing, flow.step.value)
    }

    @Test
    fun `a message over 2000 characters shows as too long, and SEND sends nothing`() = runBlocking {
        val flow = flow()
        flow.typed("x".repeat(Feedback.MAX_CHARS))
        assertEquals(false, review(flow).tooLong)
        flow.typed("x".repeat(Feedback.MAX_CHARS + 1))
        assertTrue(review(flow).tooLong)
        flow.sendTo(relay)
        assertEquals(emptyList(), relay.requests)
        assertEquals("1 character too long. Go back to shorten it.", UiCopy.feedbackTooLong(Feedback.MAX_CHARS + 1))
        assertEquals("37 characters too long. Go back to shorten it.", UiCopy.feedbackTooLong(Feedback.MAX_CHARS + 37))
    }

    @Test
    fun `the Relay answers 204 is sent, rate_limited and bad_request are refusals, the rest is no answer`() = runBlocking {
        val feedback = Feedback("hi", "0.7.7", listOf("fax-numbers"))
        suspend fun answer(response: () -> RelayResponse, reach: Reach = Reach.ANSWERED): FeedbackResult {
            relay.answer = response
            return FeedbackResult.of(relay.client.feedback(feedback), reach)
        }
        assertEquals(FeedbackResult.Sent, answer({ RelayResponse(204, "") }))
        assertTrue(RelayClient.answered(RelayResponse(204, "")), "a 204 is the Relay answering, for Play online's words (PV41)")
        assertEquals(FeedbackResult.RateLimited, answer({ RelayResponse(429, """{"error":{"code":"rate_limited","message":"slow down"}}""", "60") }))
        assertEquals(FeedbackResult.Refused, answer({ RelayResponse(400, """{"error":{"code":"bad_request","message":"message too long"}}""") }))
        assertEquals(FeedbackResult.Refused, answer({ RelayResponse(413, """{"error":{"code":"payload_too_large"}}""") }), "413 reads as bad_request")
        assertEquals(FeedbackResult.Refused, answer({ RelayResponse(413, "<html>413 Request Entity Too Large</html>") }), "whatever its body")
        assertEquals(FeedbackResult.Refused, answer({ RelayResponse(404, """{"error":{"code":"not_found","message":"no route"}}""") }), "a Relay with no feedback route has not kept it")
        assertEquals(FeedbackResult.Unreachable(Reach.NOT_ANSWERING), answer({ RelayResponse(404, "Not Found") }, Reach.NOT_ANSWERING), "nor has a bare 404")
        assertEquals(FeedbackResult.Unreachable(Reach.NOT_ANSWERING), answer({ RelayResponse(500,"""{"error":{"code":"internal"}}""") }, Reach.NOT_ANSWERING))
        assertEquals(FeedbackResult.Unreachable(Reach.NOT_ANSWERING), answer({ RelayResponse(429, "<html>error code: 1027</html>") }, Reach.NOT_ANSWERING))
        assertEquals(FeedbackResult.Unreachable(Reach.NO_NETWORK), answer({ throw IOException("offline") }, Reach.NO_NETWORK))
        assertEquals(FeedbackResult.Unreachable(Reach.NOT_ANSWERING), answer({ RelayResponse(200, "<html>Sign in</html>") }, Reach.NOT_ANSWERING), "a login page a redirect led to is not sent")
        assertEquals(FeedbackResult.Unreachable(Reach.NOT_ANSWERING), answer({ RelayResponse(200, "{}") }, Reach.NOT_ANSWERING), "only 204 is kept")
    }

    @Test
    fun `a refused SEND stays on the review page with one grey line, and sends once per press`() = runBlocking {
        val flow = flow()
        flow.typed("hello")
        relay.answer = { throw IOException("offline") }
        flow.sendTo(relay, Reach.NO_NETWORK)
        val failed = review(flow)
        assertEquals(FeedbackResult.Unreachable(Reach.NO_NETWORK), failed.failed)
        assertEquals("No connection. Not sent.", UiCopy.feedbackFailed(failed.failed!!))
        assertEquals(1, relay.requests.size, "no retry of its own")
        assertEquals("Couldn't reach ChessFax. It may not have arrived.", UiCopy.feedbackFailed(FeedbackResult.Unreachable(Reach.UNKNOWN)))
        relay.answer = { RelayResponse(429, """{"error":{"code":"rate_limited"}}""") }
        flow.sendTo(relay)
        assertEquals("Too many messages for now. Try again later.", UiCopy.feedbackFailed(review(flow).failed!!))
        assertEquals(2, relay.requests.size)
        assertEquals("ChessFax couldn't take this message.", UiCopy.feedbackFailed(FeedbackResult.Refused))
    }
}

/** Beta feedback through the real transport (PV76): exactly `Content-Type: application/json`, which the Relay's route requires. */
class FeedbackTransportTest {
    @Test
    fun `the request carries exactly application json, the User-Agent and the body as typed`() = runBlocking {
        var seen: okhttp3.Request? = null
        var sent = ""
        val client = OkHttpTransport.defaultClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            seen = request
            sent = okio.Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(204).message("No Content")
                .body(ByteArray(0).toResponseBody(null)).build()
        }.build()
        val feedback = Feedback("Échec — twice", "0.7.7", listOf("fax-numbers"))
        assertEquals(FeedbackResult.Sent, FeedbackResult.of(RelayClient(OkHttpTransport("https://staging.chessfax.com", client)).feedback(feedback), Reach.ANSWERED))
        val request = checkNotNull(seen)
        assertEquals("https://staging.chessfax.com/v3/feedback", request.url.toString())
        assertEquals("application/json", request.body!!.contentType().toString())
        assertEquals(OkHttpTransport.USER_AGENT, request.header("User-Agent"))
        assertNull(request.header("Authorization"))
        assertEquals(feedback.body(), sent)
    }
}

/** Home's Beta feedback row (PV76): only while beta is on and Play online exists, last before Settings. */
class BetaHomeTest {
    private val filesDir: File = Files.createTempDirectory("beta-home").toFile()

    @AfterTest
    fun cleanUp() {
        BetaOwner.forget(filesDir)
        filesDir.deleteRecursively()
    }

    /** Settings' rows as the Settings page asks for them: Beta feedback while beta is on and Play online is there (a Relay URL). */
    private fun entries(online: Boolean, beta: Boolean) = SettingsMenu.of(PieceSet.DEFAULT, online, betaFeedback = beta && online).map { it.entry }

    @Test
    fun `beta on puts Beta feedback in Settings above About, and Home keeps its six rows`() {
        assertEquals(SettingsEntry.BETA_FEEDBACK, entries(online = true, beta = true).dropLast(1).last())
        assertEquals(listOf("Puzzles", "Play the computer", "Play in person", "Play online", "History", "Settings"), HomeRows.of(unseen = false).map { it.text })
    }

    @Test
    fun `beta off, or no Relay URL, shows no Beta feedback row`() {
        assertTrue(SettingsEntry.BETA_FEEDBACK !in entries(online = true, beta = false))
        assertTrue(SettingsEntry.BETA_FEEDBACK !in entries(online = false, beta = true))
    }

    @Test
    fun `a build without a beta hides the row, whatever the phone saved`() {
        BetaOwner.of(filesDir, available = true).set(true)
        BetaOwner.forget(filesDir)
        val beta = BetaOwner.of(filesDir, available = false)
        assertTrue(SettingsEntry.BETA_FEEDBACK !in entries(online = true, beta = beta.on.value))
    }
}
