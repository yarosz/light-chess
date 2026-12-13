package com.yarosz.chess

/**
 * Where a screen reports how long it took to show (PV97's gate on the Games page): set only by the
 * benchmark build type (src/benchmark), so in every other build nothing is measured or logged.
 */
object ScreenTiming {
    @Volatile
    var report: ((String) -> Unit)? = null

    /** The Games page's line: its rows, its merge, and its first frame drawn, in ms from when it began composing. */
    fun gamesPage(rows: Int, opened: Long, merged: Long, drawn: Long): String =
        "games-page rows=$rows merge=${ms(merged - opened)} firstFrame=${ms(drawn - opened)}"

    private fun ms(nanos: Long) = "%.1f".format(nanos / 1e6)
}
