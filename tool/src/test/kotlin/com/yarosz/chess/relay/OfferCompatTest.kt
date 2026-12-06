package com.yarosz.chess.relay

import com.yarosz.chess.rules.Side
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Protocol 2.1's Offer (PV51) is harmless to Chess 0.7.0, which speaks 2.0: a `waiting` answer with
 * `offer` reads, on a 0.7.0 phone, as the plain `waiting` answer it knows. [TicketBody070] and [json070]
 * are 0.7.0's `TicketBody` and `Protocol.json`, copied as released (commit 592061e), so this test
 * keeps holding after the phone's own classes change.
 */
class OfferCompatTest {

    /** 0.7.0's `TicketBody`, field for field. */
    @Serializable
    private data class TicketBody070(
        val status: String,
        val ticketExpiresAt: Long? = null,
        val v: String? = null,
        val gameId: String? = null,
        @Serializable(with = WireSide::class) val side: Side? = null,
        val timeControl: TimeControl? = null,
        val startedAt: Long? = null,
        val serverTime: Long? = null,
    )

    /** 0.7.0's `Protocol.json`. */
    private val json070 = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val doc = File("../docs/protocol.md").readText()

    private val waitingWithOffer =
        """{ "status": "waiting", "ticketExpiresAt": 1790604800000, "offer": { "timeControl": { "kind": "correspondence", "days": 3 } } }"""

    @Test
    fun `a 0_7_0 phone reads a waiting answer with an Offer as the waiting answer it knows`() {
        assertTrue(waitingWithOffer in doc, "the example is docs/protocol.md's")
        val old = json070.decodeFromString(TicketBody070.serializer(), waitingWithOffer)
        assertEquals(TicketBody070("waiting", ticketExpiresAt = 1_790_604_800_000), old)
        // 0.7.0's RelayClient read a waiting body by these two fields only.
        assertEquals("waiting", old.status)
        assertEquals(1_790_604_800_000, old.ticketExpiresAt)
    }

    @Test
    fun `an Offer reaches this phone through the same codec, and a kind it doesn't know is dropped`() {
        val now = Protocol.json.decodeFromString(TicketBody.serializer(), waitingWithOffer)
        assertEquals(TimeControl.Correspondence(3), now.offer?.timeControl)
        val unknown = Protocol.json.decodeFromString(
            TicketBody.serializer(),
            """{"status":"waiting","ticketExpiresAt":1,"offer":{"timeControl":{"kind":"live","base":60,"increment":0}}}""",
        )
        assertEquals(TimeControl.Unknown("live"), unknown.offer?.timeControl)
        val plain = Protocol.json.decodeFromString(TicketBody.serializer(), """{"status":"waiting","ticketExpiresAt":1}""")
        assertNull(plain.offer)
    }

    @Test
    fun `the accept body is the doc's`() {
        val body = Protocol.json.encodeToString(AcceptOffer.serializer(), AcceptOffer(Protocol.OFFER_VERSION, TimeControl.Correspondence(3)))
        assertEquals("""{"v":"2.1","timeControl":{"kind":"correspondence","days":3}}""", body)
        assertTrue("""{ "v": "2.1", "timeControl": { "kind": "correspondence", "days": 3 } }""" in doc)
        assertEquals(ErrorCode.OFFER_GONE, ErrorCode.of("offer_gone"))
        assertTrue("`offer_gone`" in doc)
    }

    @Test
    fun `this phone still opens Tickets and Games on 2_0, so a Game it starts reads the same on a 0_7_0 phone`() {
        assertEquals("2.0", Major.V2.version)
        val ticket = Protocol.json.encodeToString(NewTicket.serializer(), NewTicket(Major.V2.version, TimeControl.Correspondence(1), "A".repeat(43)))
        assertTrue(ticket.startsWith("""{"v":"2.0","""), ticket)
    }
}
