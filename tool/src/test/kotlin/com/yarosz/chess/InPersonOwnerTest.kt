package com.yarosz.chess

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterNotNull
import com.yarosz.chess.GameOwnerTest.Companion.waitFor
import com.yarosz.chess.games.Facing
import com.yarosz.chess.games.InPersonData
import com.yarosz.chess.games.InPersonStore
import com.yarosz.chess.rules.Side
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** The In-person owner on the JVM: `in-person.json` after every change, History, and the screen kept on. */
class InPersonOwnerTest {
    private val dir: File = Files.createTempDirectory("in-person-owner").toFile()
    private val scopes = mutableListOf<CoroutineScope>()

    @AfterTest
    fun cleanUp() {
        for (scope in scopes) scope.cancel()
        dir.deleteRecursively()
    }

    private fun owner(): InPersonOwner {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { scopes += it }
        return InPersonOwner(dir, scope).also { owner -> waitFor("in-person.json read") { owner.state.value != null } }
    }

    private fun InPersonOwner.play(vararg ucis: String) {
        for (uci in ucis) play(checkNotNull(state.value!!.game!!.game.position.moveFromUci(uci)) { uci })
    }

    private fun saved(): InPersonData? = InPersonStore(dir).load()

    @Test
    fun `every Move is on disk without a pause, and a new owner resumes the Game with its Facing`() {
        val owner = owner()
        assertTrue(owner.start(Facing.PASS))
        owner.play("e2e4", "e7e5")
        waitFor("both Moves saved") { saved()?.resume()?.game?.ply == 2 }
        owner.setFacing(Facing.ACROSS)
        owner.pause()
        val again = owner().state.value!!
        assertEquals(2, again.game!!.game.ply)
        assertEquals(Facing.ACROSS, again.data.facing)
    }

    @Test
    fun `a Game resigned goes to History, and a Takeback at a checkmate takes it off again (PV100)`() {
        val owner = owner()
        owner.start(Facing.PASS)
        owner.play("f2f3", "e7e5", "g2g4", "d8h4")
        waitFor("History has the mate") { owner.history.value.size == 1 }
        owner.takeback()
        waitFor("History lost it") { owner.history.value.isEmpty() }
        assertEquals(3, owner.state.value!!.game!!.game.ply)
        assertTrue(owner.resign().not(), "the first tap only asks")
        assertTrue(owner.resign())
        waitFor("History has the resignation") { owner.history.value.size == 1 }
        waitFor("the resignation on disk") { saved()?.finished?.size == 1 }
    }

    @Test
    fun `the screen stays on while the Game goes on and the board shows, and goes off at a Result or a pause`() {
        val owner = owner()
        owner.start(Facing.PASS)
        owner.resume()
        assertTrue(owner.awake.value)
        owner.agreeDraw()
        assertTrue(!owner.awake.value, "a Result lets it sleep")
        owner.start(Facing.PASS)
        assertTrue(owner.awake.value)
        owner.pause()
        assertTrue(!owner.awake.value)
    }

    @Test
    fun `a slide is published after its Move`() {
        val owner = owner()
        owner.start(Facing.PASS)
        val plies = mutableListOf<Int>()
        CoroutineScope(Dispatchers.Unconfined).also { scopes += it }.launch {
            owner.motion.filterNotNull().collect { plies += owner.state.value!!.game!!.game.ply }
        }
        owner.play(checkNotNull(owner.state.value!!.game!!.game.position.moveFromUci("e2e4")), slide = true)
        assertEquals(listOf(1), plies)
    }
}
