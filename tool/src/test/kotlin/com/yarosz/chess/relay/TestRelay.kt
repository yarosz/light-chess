package com.yarosz.chess.relay

import java.io.File
import java.net.URI

/**
 * The one rule for a test's Relay (decision log PV58): staging, `https://staging.chessfax.com`, or a
 * local Worker (http:// to 127.0.0.1, localhost or 10.0.2.2, with an optional port), never production,
 * whose Public Log is permanent. It is not a copy: [pattern] is read from tool/build.gradle.kts, where
 * Gradle refuses a debug build's `-Prelay.url` with the same pattern, and [RULE] is that script's
 * `isTestRelay`, which BoundaryTest finds there word for word. The tests that play real Games
 * (RelayEndToEndTest, SecondPhoneTest) refuse any other URL through [require].
 */
object TestRelay {
    /** `isTestRelay` in tool/build.gradle.kts, word for word; [allows] is the same expression. */
    const val RULE = "fun isTestRelay(url: String): Boolean =\n" +
        "    !runCatching { URI(url).host }.getOrNull().isNullOrEmpty() && Regex(testRelayPattern).matches(url)"

    /** The build script's `testRelayPattern`. Unit tests run in tool/, beside it. */
    val pattern: String by lazy {
        val build = File("build.gradle.kts").readText()
        checkNotNull(Regex("^val testRelayPattern = \"\"\"(.+)\"\"\"$", RegexOption.MULTILINE).find(build)) {
            "tool/build.gradle.kts has no testRelayPattern"
        }.groupValues[1]
    }

    fun allows(url: String): Boolean =
        !runCatching { URI(url).host }.getOrNull().isNullOrEmpty() && Regex(pattern).matches(url)

    /** [url] without trailing slashes, as Gradle trims `-Prelay.url`; fails on anything [allows] refuses. */
    fun require(url: String, property: String): String {
        val trimmed = url.trimEnd('/')
        check(allows(trimmed)) {
            "-D$property must be https://staging.chessfax.com or a local Worker, never production, whose " +
                "Public Log is permanent (PV58); got $url"
        }
        return trimmed
    }
}
