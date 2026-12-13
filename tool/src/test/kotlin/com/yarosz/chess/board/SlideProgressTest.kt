package com.yarosz.chess.board

import com.yarosz.chess.rules.Move
import com.yarosz.chess.rules.Square
import kotlin.test.Test
import kotlin.test.assertEquals

class SlideProgressTest {
    private val e4 = Motion(Move(Square.parse("e2")!!, Square.parse("e4")!!), id = 1)
    private val e5 = Motion(Move(Square.parse("e7")!!, Square.parse("e5")!!), id = 2)

    @Test
    fun `a slide's first frame draws its piece on its from square, not landed`() {
        // The board's last slide ended (value 1); the next Move arrives with its Motion, and the frame
        // that first draws it comes before its effect has started the slide.
        assertEquals(0f, slideProgress(e5, playing = e4, value = 1f))
        assertEquals(0f, slideProgress(e4, playing = null, value = 1f), "the board's first slide")
    }

    @Test
    fun `once its slide has started, a Motion follows it to the landing`() {
        assertEquals(0f, slideProgress(e5, playing = e5, value = 0f))
        assertEquals(0.5f, slideProgress(e5, playing = e5, value = 0.5f))
        assertEquals(1f, slideProgress(e5, playing = e5, value = 1f))
    }

    @Test
    fun `with no Motion every piece stands on its square`() {
        assertEquals(1f, slideProgress(null, playing = e4, value = 1f))
    }
}
