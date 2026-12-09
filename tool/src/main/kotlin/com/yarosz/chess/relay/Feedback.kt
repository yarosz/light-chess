package com.yarosz.chess.relay

import kotlinx.serialization.Serializable

/**
 * One Beta feedback message (PV76), as `POST /v3/feedback` carries it: the player's own [message],
 * the Tool's [version] and the wire names of the beta features on. Nothing else: no Seat, no Game id,
 * no key, nothing about the phone.
 */
@Serializable
data class Feedback(val message: String, val version: String, val features: List<String>) {
    /** The request body, as the review page shows it and as it is sent. */
    fun body(): String = Protocol.json.encodeToString(serializer(), this)

    companion object {
        /** The longest message the Relay takes, in characters. */
        const val MAX_CHARS = 2_000

        /** Beta feedback's path: the Relay's, not a protocol route, so not a [Route]. */
        const val PATH = "/v3/feedback"
    }
}
