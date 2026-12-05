package com.yarosz.chess

import com.yarosz.chess.board.LastMoveMark
import com.yarosz.chess.correspondence.CorrespondenceGame
import com.yarosz.chess.relay.EntryKind
import com.yarosz.chess.rules.Game
import com.yarosz.chess.rules.Move

/**
 * What a Correspondence Game's board draws (F11, PV43): [game] up to the Ply [ply], with [lastMove]
 * marked as [mark]. A Move of the user's that the Relay hasn't stored yet (chosen and not sent, being
 * sent, or the Pending Entry) is drawn as played, its Captured Pieces included, and marked
 * [LastMoveMark.UNSENT]; once the Relay stores it, it is the log's last Move, marked as any other.
 */
data class FriendBoard(val game: Game, val ply: Int, val lastMove: Move?, val mark: LastMoveMark) {
    val position get() = game.positions[ply]

    companion object {
        /**
         * The board for [corr] with [chosen] (F11), in Review at [reviewPly] when it is before the latest
         * Ply. The Pending Entry counts only when it is a Move and the Game isn't Stopped: a Stopped
         * Game sends nothing, so its board shows the Relay's Position. When the Relay refuses the entry
         * (rolled back, `time_up`), the Pending Entry is gone and the board is the log's again.
         */
        fun of(corr: CorrespondenceGame, chosen: Move?, reviewPly: Int? = null): FriendBoard {
            val played = corr.log?.game ?: Game.of()
            if (reviewPly != null && reviewPly < played.ply) {
                return FriendBoard(played, reviewPly, played.moves.getOrNull(reviewPly - 1), LastMoveMark.PLAYED)
            }
            val unsent = chosen ?: pendingMove(corr, played)
            val after = unsent?.let { runCatching { played + it }.getOrNull() }
            if (unsent != null && after != null) return FriendBoard(after, after.ply, unsent, LastMoveMark.UNSENT)
            return FriendBoard(played, played.ply, played.moves.lastOrNull(), LastMoveMark.PLAYED)
        }

        private fun pendingMove(corr: CorrespondenceGame, played: Game): Move? {
            val pending = corr.pending?.takeIf { it.entryKind == EntryKind.MOVE && corr.halt == null } ?: return null
            if (pending.ply != played.ply + 1) return null
            return pending.uci?.let(played.position::moveFromUci)
        }
    }
}
