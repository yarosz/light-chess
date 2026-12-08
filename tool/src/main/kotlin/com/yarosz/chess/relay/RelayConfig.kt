package com.yarosz.chess.relay

import com.yarosz.chess.BuildConfig

/**
 * Where the Relay is (W8, W11). Light builds releases from the public commit, so the deployed Relay's
 * root URL is a committed constant: `https://chessfax.com`, ChessFax's address, a custom domain of the
 * Worker on a zone the maintainer owns (chessfax/relay README.md "Deploying", decision log PV40). 0.6.x shipped
 * `https://chess-relay.yarosz.com`, which stays served. A Game's identity holds no host, so a Game
 * started at the old address continues at this one. Only release builds use it: every other build
 * talks to staging ([url], PV58). With it set, Play a friend is on in every
 * build. An empty [URL] would turn it off: no Menu entry, no LightWork job, no request, and About
 * keeping the "never uses the network" line (W1).
 */
object RelayConfig {
    /** The deployed Relay, HTTPS only, no trailing slash (W11). Empty would mean: not deployed. */
    const val URL = "https://chessfax.com"

    /**
     * The URL this build talks to. Release, the build Light makes and signs, has an empty
     * BuildConfig.RELAY_URL and talks to [URL]. Debug and benchmark builds talk to staging,
     * `https://staging.chessfax.com`, so no test Game enters production's permanent Public Log
     * (PV58); a debug build's `-Prelay.url` may name a local Worker instead, never production
     * (tool/build.gradle.kts).
     */
    val url: String get() = BuildConfig.RELAY_URL.ifEmpty { URL }

    val enabled: Boolean get() = url.isNotEmpty()

    /**
     * The staging Relay's Cloudflare Access token, when this build carries one (PV83). Release never
     * does: its BuildConfig fields are defaultConfig's empty strings.
     */
    val access: StagingAccess? get() = StagingAccess.of(BuildConfig.RELAY_ACCESS_ID, BuildConfig.RELAY_ACCESS_SECRET)

    /**
     * Whether [url] may be a Relay's: HTTPS, or plain HTTP to this machine (127.0.0.1, localhost) or to
     * the Android emulator's alias for it (10.0.2.2), which only a debug build's network security
     * config lets through (tool/src/debug).
     */
    fun allowed(url: String): Boolean = url.startsWith("https://") || LOCAL.matches(url.trimEnd('/'))

    private val LOCAL = Regex("""http://(127\.0\.0\.1|localhost|10\.0\.2\.2)(:\d+)?""")
}
