package com.yarosz.chess.relay

import com.yarosz.chess.BuildConfig
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * One HTTPS request to the Relay: [path] from the root (a [Route]'s, such as `/v3/events`), the seat
 * secret as the bearer when the request acts as a Seat, and a JSON [body]. toString leaves the
 * secret out.
 */
class RelayRequest(val method: String, val path: String, val bearer: String? = null, val body: String? = null) {
    override fun toString() = "$method $path"
}

/** The Relay's answer: any status, with its body as text. [retryAfter] is the `Retry-After` header, if sent. */
data class RelayResponse(val status: Int, val body: String, val retryAfter: String? = null)

/**
 * How [RelayClient] reaches the Relay. [exchange] returns whatever response arrives, any status
 * included, and throws [IOException] when none does (offline, a timeout, a dropped connection). The
 * phone then can't know whether the Relay acted on the request, which is why every append is safe to
 * repeat (C8).
 */
fun interface RelayTransport {
    suspend fun exchange(request: RelayRequest): RelayResponse
}

/**
 * How the phone opens a Game's live socket (`GET /v3/live`, C1, G3), beside [RelayTransport]: a seam,
 * so the live session is tested on the JVM against the fake Relay. [open] takes a fresh ticket from
 * [RelayClient.liveTicket], which names the Game and the Seat, and returns at once; what happens next
 * reaches [listener], on any thread.
 */
fun interface LiveConnector {
    fun open(ticket: String, listener: LiveListener): LiveSocket
}

/** One live socket, open or opening. Both calls return at once and do nothing once it has closed. */
interface LiveSocket {
    fun send(text: String)

    fun close()
}

/** What happens to one live socket. After [onClosed] or [onFailure], nothing more is called. */
interface LiveListener {
    fun onOpen()

    fun onMessage(text: String)

    /** The Relay closed the socket with [code] (4001: another socket of this Seat replaced it; 4004: the Game was deleted). */
    fun onClosed(code: Int)

    /**
     * No socket, or it broke: [status] is the HTTP status when the Relay answered the upgrade with a
     * refusal (401 bad_live_ticket, 400 bad_request), null when no answer came.
     */
    fun onFailure(status: Int?)
}

/**
 * The real transport, over OkHttp (in the SDK's dependencies, and the library C1 names for the live
 * WebSocket). [baseUrl] is the Relay's root URL: HTTPS, or plain HTTP to a local Worker
 * ([RelayConfig.allowed]) for the opt-in end-to-end test and a debug build on the emulator. Only a
 * debug build's network security config permits that cleartext; a release permits none.
 *
 * Only [com.yarosz.chess.FriendOwner] constructs this, and only with [RelayConfig.url] set (ADR 0004).
 */
class OkHttpTransport(
    baseUrl: String,
    private val client: OkHttpClient = defaultClient(),
) : RelayTransport {
    private val root = baseUrl.trimEnd('/')

    init {
        require(RelayConfig.allowed(root)) { "the Relay is reached over HTTPS" }
    }

    override suspend fun exchange(request: RelayRequest): RelayResponse = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(root + request.path)
        request.bearer?.let { builder.header("Authorization", "Bearer $it") }
        // Bytes, not a String: OkHttp would add "; charset=utf-8", and Beta feedback's route takes exactly application/json.
        val body = request.body?.toByteArray(Charsets.UTF_8)?.toRequestBody(JSON)
        builder.method(request.method, body ?: if (request.method == "POST") ByteArray(0).toRequestBody(JSON) else null)
        client.newCall(builder.build()).execute().use { response ->
            RelayResponse(response.code, response.body.string(), response.header("Retry-After"))
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        /**
         * Short timeouts: a background sync has minutes, and a lost response is retried anyway.
         * OkHttp's retry on a connection failure stays on: a pooled connection that the Relay or the
         * network dropped while idle fails at once, and without the retry the read that a pushed
         * entry asks for fails with it. Every request is safe to repeat (C8, W9) except three: creating
         * a Game (an Invite Code, or a rematch's Game) may leave one unused, which expires; the live
         * socket's upgrade spends its one-use ticket, so a repeat gets `bad_live_ticket`, which the
         * live socket takes as a failed open; and a Beta feedback message (PV76) may arrive twice.
         *
         * Every request, the live socket's upgrade included, carries [USER_AGENT] in place of
         * OkHttp's own (PV64). With [access], every request to staging also carries its token and no
         * redirect is followed, so the token can't be carried to another host; Access answers a
         * refused token with a redirect to its login page, which the client then sees as a 302 (PV83).
         */
        fun defaultClient(access: StagingAccess? = RelayConfig.access): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build()) }
            .apply { access?.let { addInterceptor(it.interceptor).followRedirects(false) } }
            .build()

        /**
         * `Chess/<versionName>`, the version from lighttool.toml through the build. The Relay counts
         * requests per version and nothing else from it (PV64, chessfax/relay PV64).
         */
        const val USER_AGENT = "Chess/${BuildConfig.VERSION_NAME}"
    }
}

/**
 * The live socket over OkHttp's WebSocket (C1, V2): `GET /v3/live`, offering exactly the subprotocols
 * `chessfax.v3` and `ticket.<ticket>`, and no `Authorization` (protocol.md "The live socket (v3)").
 * [client] is [OkHttpTransport]'s, as it is: its connect and read timeouts bound the
 * TCP connect, the TLS handshake and the wait for the 101. Once the socket is open OkHttp clears
 * them (the socket's own timeout is set to 0 on the upgrade, and the reader lifts the read timeout
 * while it waits for a frame), so a quiet socket is the session's watchdog to judge (W7, U5). The
 * phone pings; OkHttp's own ping is off.
 *
 * Only [com.yarosz.chess.FriendOwner] constructs this, and only with [RelayConfig.url] set (ADR 0004).
 */
class OkHttpLiveConnector(baseUrl: String, private val client: OkHttpClient) : LiveConnector {
    private val root = baseUrl.trimEnd('/')

    init {
        require(RelayConfig.allowed(root)) { "the Relay is reached over HTTPS" }
    }

    override fun open(ticket: String, listener: LiveListener): LiveSocket {
        val request = Request.Builder().url(url(root)).header(SUBPROTOCOLS, subprotocols(ticket)).build()
        val opened = AtomicBoolean(false)
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.set(true)
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL, null)
                listener.onClosed(code)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                listener.onFailure(response?.code?.takeIf { it != SWITCHING })
        })
        return object : LiveSocket {
            override fun send(text: String) {
                socket.send(text)
            }

            /**
             * An open socket closes with 1000. One still opening is cancelled: close only queues the
             * frame, and would leave the call, its thread and a Dispatcher slot until the upgrade ends.
             */
            override fun close() {
                if (!opened.get() || !socket.close(NORMAL, null)) socket.cancel()
            }
        }
    }

    companion object {
        private const val NORMAL = 1000
        private const val SWITCHING = 101

        private const val SUBPROTOCOLS = "Sec-WebSocket-Protocol"

        /** The live endpoint under [root]: `https://` becomes `wss://`, a local `http://` `ws://`. */
        fun url(root: String): String {
            val scheme = if (root.startsWith("https://")) "wss://" else "ws://"
            return scheme + root.trimEnd('/').substringAfter("://") + Route.LIVE.path
        }

        /** The two values the upgrade offers: the protocol's name and the ticket, as the Relay made it. */
        fun subprotocols(ticket: String): String {
            require(Protocol.isLiveTicket(ticket)) { "a ticket is 134 base64url characters" }
            return "chessfax.v3, ticket.$ticket"
        }
    }
}
