package com.yarosz.chess

import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.correspondence.Delivery
import com.yarosz.chess.correspondence.Halt
import com.yarosz.chess.correspondence.HaltReason
import com.yarosz.chess.correspondence.Phone
import com.yarosz.chess.relay.FakeRelay
import com.yarosz.chess.relay.Major
import com.yarosz.chess.relay.Protocol
import com.yarosz.chess.relay.Weather
import com.yarosz.chess.rules.Side
import kotlinx.coroutines.runBlocking

/**
 * Correspondence Games in every state the Play a friend screens show (W4), played for real by two
 * phones against the fake Relay (a fresh pair per scene, so no scene meets the cap of five): for
 * StripFitTest and FriendScreensTest. [a] created each Game as White; [b] took Black.
 */
class FriendScenes {
    val relay = FakeRelay()
    private val phones = mutableListOf<Phone>()
    private var seed = 100

    fun clean() = phones.forEach(Phone::clean)

    /** The Relay's time, as both phones estimate it (no skew). */
    val now: Long get() = relay.now

    inner class Pair(val a: Phone, val b: Phone, val id: String)

    private fun phone(createsOn: Major? = null) = Phone(relay, ++seed, "scene$seed", createsOn = createsOn).also(phones::add)

    /** A started Game of [daysPerMove]: [Pair.a] White, created it (on [createsOn]'s Chess, then updated); [Pair.b] redeemed it. */
    fun started(daysPerMove: Int = 3, createsOn: Major? = null): Pair = runBlocking {
        val a = phone(createsOn)
        val b = phone()
        val invite = checkNotNull((a.createInvite(Side.WHITE, daysPerMove) as Delivery.Done).game)
        b.c.redeemInvite(checkNotNull(invite.invite?.code))
        a.c.syncAll()
        Pair(a, b, invite.gameId)
    }

    fun waiting(): CorrespondenceGame = runBlocking { checkNotNull((phone().c.createInvite(Side.BLACK, 7) as Delivery.Done).game) }

    /** White's view at the start: its Move. */
    fun yourMove(): CorrespondenceGame = started().let { it.a.game(it.id) }

    /** White's view after its first Move: their move. */
    fun theirMove(): CorrespondenceGame = runBlocking {
        val p = started()
        p.a.c.play(p.id, p.a.move(p.id, "e2e4"))
        p.a.game(p.id)
    }

    /** Black's view after White moved with a draw offer (W2). */
    fun drawOffered(): CorrespondenceGame = runBlocking {
        val p = started()
        p.a.c.play(p.id, p.a.move(p.id, "e2e4"), offerDraw = true)
        p.b.c.syncAll()
        p.b.game(p.id)
    }

    /** White's view of a v1 Game once Black let its time run out: the claim (v2 has none). */
    fun timeUp(): CorrespondenceGame = runBlocking {
        val p = started(createsOn = Major.V1)
        p.a.c.play(p.id, p.a.move(p.id, "e2e4"))
        relay.now += 3 * Protocol.DAY_MS + 1
        p.a.c.syncAll()
        p.a.game(p.id)
    }

    /** White's Move saved, not sent (offline). */
    fun notSent(): CorrespondenceGame = runBlocking {
        val p = started()
        p.a.weather = Weather(offline = 1.0)
        p.a.c.play(p.id, p.a.move(p.id, "e2e4"))
        p.a.weather = Weather()
        p.a.game(p.id)
    }

    /** The user's Move, stopped for [reason] [ago] ms before [now]; "Update Chess" records no time (PV101). */
    fun stopped(reason: HaltReason, ago: Long = 0): CorrespondenceGame =
        yourMove().copy(halt = Halt(reason, stoppedAt = (now - ago).takeIf { reason != HaltReason.NEEDS_UPDATE }))

    /** White resigned: the Result, before any rematch. */
    fun over(): CorrespondenceGame = runBlocking {
        val p = started()
        p.a.c.resign(p.id)
        p.a.game(p.id)
    }

    /** White played e4, then resigned: a finished Game with a Move, in the Public Log on v2 (PV6), with a Log code (PV39). */
    fun finished(createsOn: Major? = null): CorrespondenceGame = runBlocking {
        val p = started(createsOn = createsOn)
        p.a.c.play(p.id, p.a.move(p.id, "e2e4"))
        p.a.c.resign(p.id)
        p.a.game(p.id)
    }

    /** White offered a rematch ("Rematch sent"), and Black's view of it ("Rematch?"). */
    fun rematch(): kotlin.Pair<CorrespondenceGame, CorrespondenceGame> = runBlocking {
        val p = started()
        p.a.c.resign(p.id)
        p.b.c.syncAll()
        p.a.c.offerRematch(p.id)
        p.b.c.syncAll()
        p.a.game(p.id) to p.b.game(p.id)
    }

    /** White's rematch offer, declined by Black and read by White: White's view, and Black's. */
    fun declined(): kotlin.Pair<CorrespondenceGame, CorrespondenceGame> = runBlocking {
        val p = started()
        p.a.c.resign(p.id)
        p.b.c.syncAll()
        p.a.c.offerRematch(p.id)
        p.b.c.syncAll()
        p.b.c.declineRematch(p.id)
        p.a.c.syncAll()
        p.a.game(p.id) to p.b.game(p.id)
    }
}
