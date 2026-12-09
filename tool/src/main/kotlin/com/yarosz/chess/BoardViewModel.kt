package com.yarosz.chess

import android.view.KeyEvent
import com.thelightphone.sdk.LightViewModel
import com.yarosz.chess.board.TakenKeys
import com.yarosz.chess.board.Wheel

/**
 * The view model of a screen that draws a board: the only kind that takes the wheel, to step through
 * its Moves (R1.9, F2, PV80). Every other screen extends [LightViewModel], whose keys all go to
 * LightOS, so the wheel sets brightness there. [onWheel] says whether the board takes a press; the
 * key-up and repeats follow that press ([TakenKeys], R4.17), so a wheel key the board used never
 * reaches LightOS's flashlight or brightness, and one it left alone reaches LightOS whole.
 */
abstract class BoardViewModel<T> : LightViewModel<T>() {
    private val keys = TakenKeys()

    /** A wheel press: true if the screen takes it. Asked once per press, never for its repeats. */
    protected abstract fun onWheel(key: Wheel): Boolean

    final override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        keys.down(keyCode, repeat = event.repeatCount > 0) { Wheel.of(keyCode)?.let(::onWheel) ?: false }

    final override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent): Boolean = keys.repeat(keyCode)

    final override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = keys.up(keyCode)
}
