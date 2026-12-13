package com.yarosz.chess.correspondence

import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.FlakyTransport
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.OlderChess
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.RelayClient
import com.yarosz.chess.relay.RelayTransport
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.assertIs

/**
 * One phone in a test: its own files, and a transport to the shared fake Relay whose weather the
 * test sets. [restart] is a process death: a new [Correspondence] over the same files. [skew] is how
 * far this phone's clock is ahead of the Relay's.
 *
 * [olderChess]: the phone is still on that Chess (1 for 0.6.x, 2 for 0.7.0) and sends every request as
 * it did ([OlderChess]), with no weather. [createsOn]: the phone made the invites of [createInvite] on
 * that older Chess, then updated, so a v1 Game can be started under the old protocol and played on
 * through `/v3/`.
 */
class Phone(
    val relay: FakeRelay,
    seed: Int,
    val name: String = "phone$seed",
    private val olderChess: Major? = null,
    private val createsOn: Major? = null,
    /** A code's Game offers a Contact by itself (PV70): on only in the tests of Contacts and the property tests. */
    private val contactOffers: Boolean = false,
    private val wrap: ((RelayTransport) -> RelayTransport)? = null,
) {
    val dir: File = Files.createTempDirectory("correspondence-$name").toFile()
    val transport = FlakyTransport(relay, Random(seed))
    var skew = 0L
    val store = CorrespondenceStore(dir)
    val history = HistoryStore(dir)

    var faxNumbers = true
    var c = open()
        private set

    private fun open(): Correspondence {
        val base = olderChess?.let { OlderChess(it, relay) } ?: transport
        return Correspondence(RelayClient(wrap?.invoke(base) ?: base), store, faxNumbers = { faxNumbers }, autoOffer = contactOffers, history = history) { relay.now + skew }
    }

    /** A new invite: through [createsOn]'s Chess, after which the phone updates ([restart]), or through this Chess. */
    suspend fun createInvite(side: Side, days: Int = Protocol.DEFAULT_DAYS_PER_MOVE): Delivery {
        val older = createsOn ?: return c.createInvite(side, days)
        val made = Correspondence(RelayClient(OlderChess(older, relay)), store, faxNumbers = { faxNumbers }, autoOffer = contactOffers, history = history) { relay.now + skew }.createInvite(side, days)
        restart()
        return made
    }

    /** A new process: the files read again, and the owner's start in the background, which moves the settled Games (PV97). */
    fun restart() {
        c = open()
        kotlinx.coroutines.runBlocking { c.moveSettled() }
    }

    var weather: Weather
        get() = transport.weather
        set(value) {
            transport.weather = value
        }

    fun game(id: String): CorrespondenceGame = checkNotNull(c.game(id)) { "$name has no Game $id" }

    fun log(id: String): GameLog = checkNotNull(game(id).log) { "$name's Game $id hasn't started" }

    /** The legal Move [uci] in this phone's current Position of [id]. */
    fun move(id: String, uci: String): Move = checkNotNull(log(id).game.position.moveFromUci(uci)) { "$uci in ${log(id).game.position.fen}" }

    fun clean() {
        dir.deleteRecursively()
    }
}

fun done(delivery: Delivery): CorrespondenceGame? {
    assertIs<Delivery.Done>(delivery, "$delivery")
    return delivery.game
}

fun refused(delivery: Delivery, reason: Refusal): CorrespondenceGame? {
    assertIs<Delivery.Refused>(delivery, "$delivery")
    kotlin.test.assertEquals(reason, delivery.reason, "$delivery")
    return delivery.game
}

fun queued(delivery: Delivery): CorrespondenceGame {
    assertIs<Delivery.Queued>(delivery, "$delivery")
    return delivery.game
}
