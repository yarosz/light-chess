package com.yarosz.chess.relay

import okhttp3.Interceptor
import okhttp3.Request

/**
 * A Cloudflare Access service token for the staging Relay, `https://staging.chessfax.com`, which sits
 * behind Cloudflare Access; production does not (decision log PV83). A test build carries one only
 * when the machine that built it supplied it (tool/build.gradle.kts); release never does, so
 * [RelayConfig.access] is null there.
 *
 * [stamp] puts the token's two headers on a request to staging and takes them off a request to any
 * other host, so they never reach production or a local Worker.
 */
class StagingAccess private constructor(private val clientId: String, private val clientSecret: String) {

    fun stamp(request: Request): Request {
        val builder = request.newBuilder().removeHeader(CLIENT_ID).removeHeader(CLIENT_SECRET)
        if (request.url.host == HOST) builder.header(CLIENT_ID, clientId).header(CLIENT_SECRET, clientSecret)
        return builder.build()
    }

    /**
     * An application interceptor, the kind OkHttp also runs for a WebSocket's upgrade (it skips
     * network interceptors there). A client that adds it must not follow redirects: OkHttp copies a
     * request's headers into the redirected one, whatever its host.
     */
    val interceptor: Interceptor get() = Interceptor { chain -> chain.proceed(stamp(chain.request())) }

    override fun toString() = "StagingAccess"

    companion object {
        const val HOST = "staging.chessfax.com"
        const val CLIENT_ID = "CF-Access-Client-Id"
        const val CLIENT_SECRET = "CF-Access-Client-Secret"

        /** Both halves, or no token: null when either is empty. */
        fun of(clientId: String, clientSecret: String): StagingAccess? =
            if (clientId.isEmpty() || clientSecret.isEmpty()) null else StagingAccess(clientId, clientSecret)
    }
}
