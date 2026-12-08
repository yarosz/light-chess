package com.yarosz.chess.relay

/**
 * Every request the Tool sends (protocol.md "Request shapes (v3)"), as its fixed method and path:
 * no Game id, Invite Code, join token or seat secret is ever in a path or a query string. [wire] is
 * the request's name in protocol/vectors/requests-v3.json, which the tests hold every request to.
 *
 * [v] is the `v` of the request's body: [Protocol.REQUEST_VERSION] for every `POST` but an append,
 * whose `v` is its Game's pin; none for a `GET`.
 */
enum class Route(val method: String, val path: String, val v: String? = Protocol.REQUEST_VERSION) {
    HEALTH("GET", "/health", null),
    GAMES_CREATE("POST", "/v3/games"),
    INVITE_REDEEM("POST", "/v3/invites/redeem"),
    GAME_JOIN("POST", "/v3/games/join"),
    INVITE_CANCEL("POST", "/v3/invites/cancel"),
    SYNC("POST", "/v3/sync"),
    EVENTS_APPEND("POST", "/v3/events", null),
    LIVE_TICKET("POST", "/v3/live/ticket"),
    LIVE("GET", "/v3/live", null),
    MATCH_OPEN("POST", "/v3/match"),
    MATCH_READ("GET", "/v3/match", null),
    MATCH_CANCEL("POST", "/v3/match/cancel"),

    /**
     * The Switch (PV61) on v3: chessfax/relay PR 18's shape, with the Ticket's bearer and a body of
     * `v` and `timeControl`, answering as `POST /v2/match/switch`. protocol.md v2.1.0 names it but
     * does not list it yet; this entry is the one place its path and `v` change if the protocol's
     * text differs.
     */
    MATCH_SWITCH("POST", "/v3/match/switch"),
    ;

    val wire: String get() = name.lowercase()

    /** [v], for a route whose body carries the request's version. */
    val version: String get() = checkNotNull(v) { "$wire's body carries no request version" }
}
