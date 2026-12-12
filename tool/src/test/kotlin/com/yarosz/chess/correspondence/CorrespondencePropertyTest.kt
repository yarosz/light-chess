package com.yarosz.chess.correspondence

import com.yarosz.chess.FriendButton
import com.yarosz.chess.FriendRows
import com.yarosz.chess.FriendStrip
import com.yarosz.chess.UiCopy
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.LogEntry
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.LostOnTime
import com.yarosz.chess.rules.Position
import com.yarosz.chess.rules.Side
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Two phones playing one Correspondence Game through the fake Relay, in random order and bad
 * weather: requests lost either way, delivered twice, a Relay restarting, processes killed between
 * operations, the clock running past deadlines, and one phone acting in the middle of the other's
 * request. Properties:
 *
 * - every log a phone holds, and the Relay's, replays through the rules core with matching digests
 *   (no illegal event is ever accepted);
 * - a phone's log is always a prefix of the Relay's;
 * - once the weather clears and both sync, both hold the Relay's log, the same digest and the same
 *   Result, with nothing pending and nothing stopped.
 *
 * `-Dcorrespondence.seeds=<n>` runs more seeds (default [SEEDS]).
 */
class CorrespondencePropertyTest {

    private val seeds = System.getProperty("correspondence.seeds")?.toIntOrNull() ?: SEEDS

    private class Stats {
        var games = 0
        var over = 0
        var rolledBack = 0
        var conflicts = 0
        var restarts = 0
        var moved = 0
        var interleaved = 0
        val results = sortedMapOf<String, Int>()
    }

    @Test
    fun `two phones syncing in any order through bad weather end with the same Game`() {
        val stats = Stats()
        for (seed in 1..seeds) runBlocking { play(seed, stats) }
        println("correspondence property, $seeds seeds: ${stats.games} Games, ${stats.over} over, ${stats.rolledBack} roll-backs, " +
            "${stats.conflicts} seq conflicts, ${stats.restarts} restarts, ${stats.interleaved} interleaved actions, ${stats.moved} moved to History; ${stats.results}")
        // The runs must reach the cases they are for.
        assertTrue(stats.over > seeds / 4, "Games that ended: ${stats.over}")
        assertTrue(stats.rolledBack > 0, "roll-backs: ${stats.rolledBack}")
        assertTrue(stats.conflicts > 0, "seq conflicts: ${stats.conflicts}")
        assertTrue(stats.interleaved > 0 && stats.restarts > 0)
        assertTrue(stats.moved > 0, "some Games settle and move to History (PV97)")
        for (reason in listOf("RESIGNATION", "TIME", "AGREEMENT")) assertTrue((stats.results[reason] ?: 0) > 0, "no Game ended by $reason: ${stats.results}")
    }

    @Test
    fun `a phone never accepts an entry its rules core refuses, whatever the Relay sends`() {
        for (seed in 1..seeds) runBlocking { tampered(seed) }
    }

    /**
     * A finished Game's rematch through bad weather (PV96): either phone offers, the other accepts or
     * declines, both sync, restart, hide the Game and act in the middle of each other's requests. Once the weather
     * clears, the Relay's one answer is on both phones: a decline says so on the offerer's board and
     * leaves no rematch Game anywhere, an unanswered offer is one row, and every answer a user tapped
     * was stored.
     */
    @Test
    fun `a rematch offer and its answer reach both phones through bad weather, as one row`() {
        val stats = RematchStats()
        for (seed in 1..seeds * 25) runBlocking { rematch(seed, stats) }
        println("rematch property, ${seeds * 25} seeds: $stats")
        assertTrue(stats.declined > seeds && stats.accepted > seeds && stats.unanswered > seeds && stats.unoffered > 0, "$stats")
        assertTrue(stats.tapped > seeds, "$stats")
    }

    private data class RematchStats(var declined: Int = 0, var accepted: Int = 0, var unanswered: Int = 0, var unoffered: Int = 0, var tapped: Int = 0)

    private suspend fun rematch(seed: Int, stats: RematchStats) {
        val random = Random(seed + 20_000)
        val relay = FakeRelay(seed = seed)
        val phones = listOf(Phone(relay, seed * 2, "a$seed"), Phone(relay, seed * 2 + 1, "b$seed"))
        try {
            val id = start(phones, random)
            val resigning = phones[random.nextInt(2)]
            resigning.c.syncAll()
            done(resigning.c.resign(id))
            phones.forEach { it.c.syncAll() }
            val weather = Weather(offline = 0.12, lostResponse = 0.12, duplicate = 0.08, restart = 0.05)
            phones.forEach { it.weather = weather }
            var answered = false
            suspend fun act(phone: Phone) {
                when (random.nextInt(10)) {
                    0, 1 -> phone.c.offerRematch(id)
                    2 -> phone.c.declineRematch(id).also { if (it is Delivery.Done || it is Delivery.Queued) answered = true }
                    3 -> phone.c.acceptRematch(id).also { if (it is Delivery.Done || it is Delivery.Queued) answered = true }
                    4 -> phone.restart()
                    5 -> phone.c.sync(id)
                    6 -> if (random.nextInt(4) == 0) phone.c.hide(id) else phone.c.syncAll()
                    else -> phone.c.syncAll()
                }
            }
            var nested = false
            for ((i, phone) in phones.withIndex()) {
                val other = phones[1 - i]
                phone.transport.beforeDelivery = { _ ->
                    if (!nested && random.nextInt(10) == 0) {
                        nested = true
                        act(other)
                        nested = false
                    }
                }
            }
            val history = phones.associateWith { mutableSetOf<String>() }
            repeat(16) {
                act(phones[random.nextInt(2)])
                relay.now += random.nextLong(60_000)
                phones.forEach { check(it, id, relay) }
                phones.forEach { keepsFinished(it, history) }
            }
            phones.forEach { it.weather = Weather(); it.transport.beforeDelivery = null }
            repeat(3) { phones.forEach { it.c.syncAll() } }
            phones.forEach { keepsFinished(it, history) }

            val entries = relay.entries(id)
            // A phone that hid the Game reads it no more for a rematch (PV96): its log stays a prefix, as [check] holds.
            phones.filterNot { it.game(id).hidden }.forEach { assertEquals(entries.map { it.kept }, it.game(id).entries, "seed $seed ${it.name}") }
            val offer = entries.filter { it.entryKind == EntryKind.REMATCH_OFFER }
            val answer = entries.filter { it.entryKind == EntryKind.REMATCH_ACCEPT || it.entryKind == EntryKind.REMATCH_DECLINE }
            assertTrue(offer.size <= 1 && answer.size <= offer.size, "seed $seed: one offer and one answer at most")
            if (answered) stats.tapped++
            if (answered) assertEquals(1, answer.size, "seed $seed: an answer the user tapped was stored")
            phones.forEach { assertNull(it.game(id).pending, "seed $seed ${it.name}") }
            val offerer = offer.singleOrNull()?.let { o -> phones.single { it.game(id).seat.side == o.side } }
            val rematchId = offer.singleOrNull()?.rematch?.gameId
            fun waiting(phone: Phone) = phone.c.games.filter { it.rematchOf == id && it.stage == Stage.WAITING }
            when {
                offerer == null -> {
                    stats.unoffered++
                    phones.forEach { phone ->
                        assertTrue(waiting(phone).isEmpty(), "seed $seed ${phone.name}: no rematch Game without an offer")
                        assertEquals(listOf(FriendButton.REMATCH), FriendStrip.of(phone.game(id), relay.now).buttons, "seed $seed ${phone.name}")
                    }
                }
                answer.singleOrNull()?.entryKind == EntryKind.REMATCH_DECLINE -> {
                    stats.declined++
                    val board = FriendStrip.of(offerer.game(id), relay.now)
                    assertEquals(UiCopy.REMATCH_DECLINED, board.status, "seed $seed")
                    assertTrue(board.buttons.isEmpty(), "seed $seed: no second rematch")
                    phones.forEach { assertTrue(waiting(it).isEmpty(), "seed $seed ${it.name}: the declined rematch's Game is cancelled") }
                    assertFalse(relay.exists(rematchId!!), "seed $seed: and gone from the Relay")
                    val rows = FriendRows.of(offerer.c.games, offerer.c.seats, relay.now)
                    assertTrue(rows.none { it.gameId == id || it.gameId == rematchId }, "seed $seed: $rows")
                }
                answer.isNotEmpty() -> {
                    stats.accepted++
                    phones.forEach { assertEquals(Stage.ACTIVE, it.game(rematchId!!).stage, "seed $seed ${it.name}: the rematch started") }
                }
                else -> {
                    stats.unanswered++
                    assertEquals(UiCopy.REMATCH_SENT, FriendStrip.of(offerer.game(id), relay.now).status, "seed $seed")
                    val rows = FriendRows.of(offerer.c.games, offerer.c.seats, relay.now).filter { it.gameId == id || it.gameId == rematchId }
                    assertEquals(listOf(rematchId), rows.map { it.gameId }, "seed $seed: one row, the rematch's invite")
                    assertEquals(listOf(rematchId), waiting(offerer).map { it.gameId }, "seed $seed")
                }
            }
        } finally {
            phones.forEach { it.clean() }
        }
    }

    private suspend fun play(seed: Int, stats: Stats) {
        val random = Random(seed)
        val relay = FakeRelay(seed = seed)
        // Half the Games are v1 (claims, late Moves), half v2 (the Relay ends a Game on time).
        val major = if (seed % 2 == 0) Major.V1 else Major.V2
        val createsOn = major.takeIf { it == Major.V1 }
        val phones = listOf(Phone(relay, seed * 2, "a$seed", createsOn = createsOn, contactOffers = true), Phone(relay, seed * 2 + 1, "b$seed", createsOn = createsOn, contactOffers = true))
        try {
            val id = start(phones, random)
            val history = phones.associateWith { mutableSetOf<String>() }
            stats.games++
            val weather = Weather(offline = 0.12, lostResponse = 0.12, duplicate = 0.08, restart = 0.05)
            phones.forEach { it.weather = weather }
            var nested = false
            for ((i, phone) in phones.withIndex()) {
                val other = phones[1 - i]
                phone.transport.beforeDelivery = { _ ->
                    if (!nested && random.nextInt(10) == 0) {
                        nested = true
                        stats.interleaved++
                        act(other, id, random, relay, stats)
                        nested = false
                    }
                }
            }
            repeat(STEPS) {
                val phone = phones[random.nextInt(2)]
                when (random.nextInt(40)) {
                    0 -> { phone.restart(); stats.restarts++ }
                    1, 2 -> relay.now += random.nextLong(Protocol.DAY_MS * 8)
                    else -> act(phone, id, random, relay, stats)
                }
                relay.now += random.nextLong(60_000)
                phones.forEach { check(it, id, relay) }
                phones.forEach { keepsFinished(it, history) }
            }
            // The weather clears: both phones catch up.
            phones.forEach { it.weather = Weather(); it.transport.beforeDelivery = null }
            repeat(4) { phones.forEach { it.c.syncAll() } }
            val entries = relay.entries(id)
            for (phone in phones) {
                // A Game moved to History (PV97) was checked against the Relay's at that step.
                val game = phone.c.game(id) ?: continue
                assertNull(game.halt, "seed $seed ${phone.name}: ${game.halt}")
                assertNull(game.pending, "seed $seed ${phone.name}")
                assertEquals(entries.map { it.kept }, game.entries, "seed $seed ${phone.name}")
            }
            // PV70: a code's Game makes one Contact on each phone, the same secret, whatever the weather and restarts.
            val secrets = phones.map { p -> p.c.contacts.map { it.secret } }
            assertEquals(if (major == Major.V1) 0 else 1, secrets[0].size, "seed $seed: ${phones[0].c.game(id)?.exchange}")
            assertEquals(secrets[0], secrets[1], "seed $seed: both phones hold the same Contact")
            val (a, b) = phones.map { p -> kept(p, id) }
            assertEquals(a.game.position.digest, b.game.position.digest)
            assertEquals(a.game.result, b.game.result)
            val replayed = replay(entries)
            val ranOut = a.ranOut
            assertEquals(ranOut, b.ranOut)
            // v2 keeps every v1 invariant; the one difference is a Game the Relay really ended on time.
            val reports = entries.filter { it.entryKind == EntryKind.TIME_RESULT }
            if (ranOut == null) {
                assertEquals(replayed.result, a.game.result, "seed $seed")
                assertNull(relay.ranOut(id), "seed $seed: the Relay ended it on time, the phones didn't")
                assertTrue(reports.isEmpty(), "seed $seed: a timeResult only after a close by time")
            } else {
                assertEquals(Major.V2, major, "seed $seed: a v1 Game ends on time only by a Timeout Claim")
                assertEquals(ranOut, relay.ranOut(id), "seed $seed: the side that ran out is the Relay's")
                assertFalse(replayed.isOver, "seed $seed: a Game already over can't be lost on time")
                assertEquals(replayed.position.sideToMove, ranOut, "seed $seed: only the side to move runs out")
                // PV36: the rules core's Result (a win, or a draw against a lone king), reported exactly once.
                assertEquals((replayed + LostOnTime(ranOut)).result, a.game.result, "seed $seed")
                val reported = Protocol.resultText(a.game.result)
                assertEquals(listOf(reported), reports.map { it.result }, "seed $seed: one timeResult, with the phones' Result")
                assertEquals(reported, relay.timeResult(id), "seed $seed: ended.result")
            }
            if (major == Major.V2) {
                assertTrue(entries.none { it.entryKind == EntryKind.CLAIM }, "seed $seed: no claim on v2")
                for (e in entries.filter { it.end == true }) {
                    assertEquals(Protocol.resultText(checkNotNull(replay(entries.take(e.seq.toInt())).result)), e.result, "seed $seed: the final Move's result")
                }
            }
            assertTrue(relay.requests.filter { "/v1/" in it || "/v2/" in it }.all { it == "POST /v1/games" }, "seed $seed: only 0.6.x's create on an old major")
            assertTrue(relay.entries(id).all { Major.of(it.v) == major }, "seed $seed: every entry in the Game's pin")
            if (a.closed) stats.over++
            val result = a.game.result
            val name = when (result) {
                null -> "unfinished"
                is com.yarosz.chess.rules.Result.Win -> result.by.name
                is com.yarosz.chess.rules.Result.Draw -> result.by.name
            }
            stats.results.merge(name, 1, Int::plus)
            stats.rolledBack += phones.count { it.c.game(id)?.rolledBack != null }
            stats.moved += phones.count { p -> p.c.finished.any { it.id == id } }
            stats.conflicts += relay.refusals["seq_conflict"] ?: 0
        } finally {
            phones.forEach { it.clean() }
        }
    }

    /** A Game between [phones], started in clear weather: the first creates it, the second joins. */
    private suspend fun start(phones: List<Phone>, random: Random): String {
        val (a, b) = phones
        val invite = assertNotNull(done(a.createInvite(if (random.nextBoolean()) Side.WHITE else Side.BLACK, Protocol.DAYS_PER_MOVE.random(random))))
        done(b.c.redeemInvite(invite.invite!!.code!!))
        a.c.syncAll()
        return invite.gameId
    }

    /** One random thing [phone]'s user or its background job does in [id]. */
    private suspend fun act(phone: Phone, id: String, random: Random, relay: FakeRelay, stats: Stats) {
        val game = phone.c.game(id) ?: return
        val log = game.log ?: return
        val side = game.seat.side
        val position = log.game.position
        val roll = random.nextInt(100)
        when {
            roll < 30 -> phone.c.syncAll()
            game.pending != null -> phone.c.sync(id)
            log.closed -> phone.c.syncAll()
            position.sideToMove == side -> when {
                log.game.openDrawOffer == side.opponent && roll < 40 -> phone.c.acceptDraw(id)
                log.game.openDrawOffer == side.opponent && roll < 50 -> phone.c.declineDraw(id)
                roll < 51 && random.nextBoolean() -> phone.c.resign(id)
                else -> phone.c.play(id, position.legalMoves.random(random))
            }
            else -> when {
                roll < 40 && log.game.ply > 0 && log.game.openDrawOffer == null -> phone.c.offerDraw(id)
                roll < 50 -> phone.c.claimTimeout(id).also { if (it is Delivery.Refused && it.reason == Refusal.ROLLED_BACK) stats.rolledBack++ }
                roll < 51 && random.nextInt(4) == 0 -> phone.c.resign(id)
                else -> phone.c.syncAll()
            }
        }
    }

    /**
     * A finished Game, once on [phone], stays there and so in History, through any step and any restart
     * (PV96). A run holds far fewer than [CorrespondenceData.OVER_CAP], the only thing that drops one.
     */
    /** [id] on [phone], live or moved to History (PV97): its Game, and the side that ran out of time if one did. */
    private class Kept(val game: Game, val ranOut: Side?) {
        val closed: Boolean get() = game.isOver
    }

    private fun kept(phone: Phone, id: String): Kept {
        phone.c.game(id)?.let { return Kept(phone.log(id).game, it.ranOut) }
        val game = checkNotNull(phone.c.finished.firstOrNull { it.id == id }) { "${phone.name} has no Game $id" }.game()
        return Kept(game, (game.events.lastOrNull() as? LostOnTime)?.side)
    }

    /** The Relay's Game: its entries replayed, and its close by time (PV36), which is no entry. */
    private fun relayGame(relay: FakeRelay, id: String): Game =
        replay(relay.entries(id)).let { g -> relay.ranOut(id)?.takeIf { !g.isOver }?.let { g + LostOnTime(it) } ?: g }

    private fun keepsFinished(phone: Phone, history: Map<Phone, MutableSet<String>>) {
        val seen = history.getValue(phone)
        // In History: still in `correspondence.json`, or moved to `history.json` (PV97).
        val now = phone.c.games.filter { it.stage == Stage.OVER }.map { it.gameId }.toSet() + phone.c.finished.map { it.id }
        assertTrue(seen.size < CorrespondenceData.OVER_CAP, "below the cap")
        assertTrue(now.containsAll(seen), "${phone.name} dropped finished Games ${seen - now}")
        seen += now
    }

    /** The invariants that hold at every step, in any weather. */
    private fun check(phone: Phone, id: String, relay: FakeRelay) {
        // Moved to History once its chain settled (PV97): what it keeps is the Relay's Game, over.
        phone.c.finished.firstOrNull { it.id == id }?.let { moved ->
            assertNull(phone.c.game(id), "${phone.name}: in one file only")
            val relayed = relayGame(relay, id)
            assertEquals(relayed.events, moved.game().events, "${phone.name}: History keeps the Relay's Game")
            assertNotNull(relayed.result)
            return
        }
        val game = phone.game(id)
        assertNull(game.halt, "${phone.name}: ${game.halt}")
        val relayed = relay.entries(id)
        assertEquals(relayed.take(game.entries.size).map { it.kept }, game.entries, "${phone.name}'s log is a prefix of the Relay's")
        replay(game.entries)
        replay(relayed)
        assertNotNull(game.log, "${phone.name}'s saved log replays")
    }

    /**
     * [entries] replayed through the rules core alone (not [GameLog]): each Move legal, each digest
     * the Position's, each Game Event allowed where it stands. Returns the Game.
     */
    private fun replay(entries: List<LogEntry>): Game {
        var game = Game.of(Position.START)
        for (e in entries) {
            game = when (e.entryKind) {
                EntryKind.MOVE -> game + assertNotNull(game.position.moveFromUci(e.uci!!), "entry ${e.seq}")
                EntryKind.RESIGN -> game + com.yarosz.chess.rules.Resignation(e.side)
                EntryKind.DRAW_OFFER -> game + com.yarosz.chess.rules.DrawOffer(e.side)
                EntryKind.DRAW_ACCEPT -> game + com.yarosz.chess.rules.DrawAcceptance(e.side)
                EntryKind.DRAW_DECLINE -> game + com.yarosz.chess.rules.DrawRefusal(e.side)
                EntryKind.CLAIM -> game + com.yarosz.chess.rules.TimeoutClaim(e.side)
                else -> game
            }
            assertEquals(game.position.digest, e.hash, "entry ${e.seq}'s digest")
            if (e.entryKind == EntryKind.MOVE) assertEquals(game.isOver, e.end == true, "entry ${e.seq}'s end flag")
        }
        return game
    }

    /** One Game in which the Relay, at a random point, sends one corrupted entry. */
    private suspend fun tampered(seed: Int) {
        val random = Random(seed + 10_000)
        val relay = FakeRelay(seed = seed)
        val phones = listOf(Phone(relay, seed * 2, "a$seed", contactOffers = true), Phone(relay, seed * 2 + 1, "b$seed", contactOffers = true))
        try {
            val id = start(phones, random)
            repeat(random.nextInt(0, 12)) {
                for (phone in phones) {
                    phone.c.syncAll()
                    val game = phone.game(id)
                    val log = game.log ?: continue
                    if (!log.closed && log.game.position.sideToMove == game.seat.side) phone.c.play(id, log.game.position.legalMoves.random(random))
                }
            }
            phones.forEach { it.c.syncAll() }
            val log = phones[0].log(id)
            if (log.closed) return
            val honest = relay.entries(id)
            val toMove = log.game.position.sideToMove
            val legal = log.game.position.legalMoves.random(random)
            val after = log.game.position.play(legal)
            val illegal = listOf("a1a8", "e1e8", "h8a1", "d1d8").firstOrNull { log.game.position.moveFromUci(it) == null } ?: "a1a1"
            val ends = (log.game + legal).isOver
            val corruptions: List<(Long, String, Long) -> LogEntry> = listOf(
                { seq, g, now -> LogEntry("1.0", g, seq, log.game.ply + 1, toMove, "move", illegal, null, after.digest, null, now) },
                { seq, g, now -> LogEntry("1.0", g, seq, log.game.ply + 1, toMove, "move", legal.uci, null, log.game.position.digest, null, now) },
                { seq, g, now -> LogEntry("1.0", g, seq, log.game.ply + 1, toMove.opponent, "move", legal.uci, null, after.digest, null, now) },
                { seq, g, now -> LogEntry("1.0", g, seq, log.game.ply + 1, toMove, "move", legal.uci, if (ends) null else true, after.digest, null, now) },
                { seq, g, now -> LogEntry("1.0", g, seq, log.game.ply, toMove.opponent, "claim", null, null, log.game.position.digest, null, now) },
                { seq, g, now -> LogEntry("1.0", g, seq, log.game.ply, toMove, "drawAccept", null, null, log.game.position.digest, null, now) },
                { seq, g, now -> LogEntry("1.0", g, seq + 1, log.game.ply + 1, toMove, "move", legal.uci, null, after.digest, null, now) },
            )
            relay.tamper(id, entry = corruptions.random(random))
            for (phone in phones) {
                phone.c.syncAll()
                val game = phone.game(id)
                assertEquals(HaltReason.OUT_OF_SYNC, game.halt?.reason, "seed $seed ${phone.name}")
                assertEquals(honest.map { it.kept }, game.entries, "seed $seed ${phone.name}: the corrupted entry never joined the log")
                replay(game.entries)
                val refused = phone.c.play(id, legal)
                assertIs<Delivery.Refused>(refused)
            }
        } finally {
            phones.forEach { it.clean() }
        }
    }

    companion object {
        const val SEEDS = 40
        const val STEPS = 250
    }
}
