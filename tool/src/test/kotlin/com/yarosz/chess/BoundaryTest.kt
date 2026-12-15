package com.yarosz.chess

import com.yarosz.chess.relay.RelayConfig
import com.yarosz.chess.relay.TestRelay
import java.io.File
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

/**
 * Two boundaries, held on the source (replacing v3 PR 1's NoNetworkYetTest):
 *
 * - The network (ADR 0004, W1, W8): only [FriendOwner] makes the Relay's client, and only once
 *   RelayConfig.url is set; nothing of Puzzles or the computer reaches it. FriendOwnerTest shows that
 *   an empty store sends nothing and schedules no job, and that an empty URL makes no owner at all.
 * - The engine (W10, contradiction 6): no Correspondence Game code reaches the engine, the Book, the
 *   Game Hint, the evals or a Takeback.
 */
class BoundaryTest {

    private val main = File("src/main/kotlin/com/yarosz/chess")

    private fun sources(): Sequence<File> = main.walkTopDown().filter { it.isFile && it.extension == "kt" }

    private fun lines(file: File) = file.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }

    @Test
    fun `only FriendOwner constructs the Relay's client, the transport and the sync engine`() {
        val constructions = Regex("""(?<!TimeControl\.)(?<!class )\b(OkHttpTransport|OkHttpLiveConnector|RelayClient|Correspondence|LiveOwner)\(""")
        val definitions = setOf("relay/RelayTransport.kt", "relay/RelayClient.kt", "correspondence/Correspondence.kt", "correspondence/LiveOwner.kt")
        val uses = sources()
            .filter { it.relativeTo(main).path !in definitions }
            .flatMap { file -> lines(file).filter { constructions.containsMatchIn(it) }.map { "${file.relativeTo(main)}: ${it.trim()}" } }
            .toList()
        assertEquals(listOf("FriendOwner.kt"), uses.map { it.substringBefore(':') }.distinct(), "$uses")
    }

    @Test
    fun `FriendOwner makes a client and the live connector only after checking that the URL is set`() {
        val owner = File(main, "FriendOwner.kt").readText()
        val check = owner.indexOf("if (url.isEmpty()) return null")
        val client = owner.indexOf("OkHttpTransport(url, http)")
        val live = owner.indexOf("OkHttpLiveConnector(url, ")
        assertTrue(check in 0 until client, "the URL check comes before the client")
        assertTrue(check in 0 until live, "the URL check comes before the live connector")
    }

    @Test
    fun `only a Correspondence Game's board asks for a live socket (ADR 0004 rule 2, U6)`() {
        val callers = { call: Regex ->
            sources()
                .filter { file -> file.name != "FriendOwner.kt" && !file.relativeTo(main).path.startsWith("correspondence/") }
                .filter { file -> lines(file).any { call.containsMatchIn(it) } }
                .map { it.relativeTo(main).path }
                .sorted()
                .toList()
        }
        assertEquals(listOf("FriendGameScreen.kt"), callers(Regex("""\.(watch|unwatch)\(""")))
        // A pause only closes: every Play a friend screen that can be on top over a board, or just after one, calls it.
        assertEquals(
            listOf("FaxScreen.kt", "FriendGameScreen.kt", "FriendListScreen.kt", "FriendScreen.kt"),
            callers(Regex("""\bfriends\??\.pause\(""")),
        )
    }

    @Test
    fun `Puzzles, Games against the computer and In-person Games never reach the network`() {
        val network = Regex("""\b(FriendOwner|OkHttpTransport|OkHttpLiveConnector|LiveConnector|LiveOwner|RelayClient|Correspondence|okhttp3)\b""")
        for (path in listOf("PuzzleOwner.kt", "GameOwner.kt", "InPersonOwner.kt", "InPersonScreen.kt", "games", "puzzles", "engine", "book", "rules", "board")) {
            val root = File(main, path)
            val files = if (root.isDirectory) root.walkTopDown().filter { it.isFile }.toList() else listOf(root)
            for (file in files) for (line in lines(file)) assertFalse(network.containsMatchIn(line), "${file.relativeTo(main)}: $line")
        }
    }

    @Test
    fun `the engine and the Book never touch a Correspondence Game (W10)`() {
        val engine = Regex("""\b(EngineHost|Engine|PirarucuEngine|LevelPlayer|LevelRequest|Book|BookPolicy|GameOwner|GameFlow|evals?|takeback|Takeback|hint|Hint)\b""")
        val friendFiles = sources().filter { it.relativeTo(main).path.startsWith("correspondence/") || it.name.startsWith("Friend") }.toList()
        assertTrue(friendFiles.size >= 8, "${friendFiles.map { it.name }}")
        for (file in friendFiles) for (line in lines(file)) {
            // The strip's enum states in its KDoc that it has no Hint or Takeback; code lines may not name them.
            assertFalse(engine.containsMatchIn(line), "${file.relativeTo(main)}: ${line.trim()}")
        }
        assertTrue(FriendButton.entries.none { it.label == UiCopy.HINT || it.label == UiCopy.TAKEBACK || it.label == UiCopy.MOVE_NOW })
    }

    @Test
    fun `the Relay URL is empty or HTTPS, and a debug build may name a local Worker (W8)`() {
        assertTrue(RelayConfig.URL.isEmpty() || RelayConfig.URL.startsWith("https://"), RelayConfig.URL)
        assertTrue(RelayConfig.url.isEmpty() || RelayConfig.allowed(RelayConfig.url), RelayConfig.url)
        assertTrue(RelayConfig.allowed("https://chess-relay.example.workers.dev"))
        assertTrue(RelayConfig.allowed("http://127.0.0.1:8787"))
        assertTrue(RelayConfig.allowed("http://10.0.2.2:8787"))
        assertFalse(RelayConfig.allowed("http://relay.example.com"))
        assertFalse(RelayConfig.allowed("http://10.0.2.3:8787"))
        assertFalse(RelayConfig.allowed("ftp://127.0.0.1"))
    }

    @Test
    fun `the committed Relay URL is ChessFax's address, the Commons' in protocol (W11, PV40, PV42)`() {
        assertEquals("https://chessfax.com", RelayConfig.URL)
        // The Relay's tests hold wrangler.jsonc to the same file: no workers_dev, no routes, the address named.
        val commons = Regex(""""address":\s*"([^"]+)"""").find(File("../protocol/commons.json").readText())?.groupValues?.get(1)
        assertEquals(commons, RelayConfig.URL, "protocol/commons.json names the address the Tool ships")
    }

    @Test
    fun `a debug build talks to staging or a local Worker, never production or RelayConfig_URL (PV58)`() {
        // Unit tests compile against their variant's BuildConfig: under testDebugUnitTest this is what a
        // debug APK resolves. testReleaseUnitTest sees release's, which is RelayConfig.URL by design.
        assumeTrue("the debug variant's BuildConfig", BuildConfig.BUILD_TYPE == "debug")
        val url = RelayConfig.url
        assertTrue(TestRelay.allows(url), "a debug build resolves to $url, outside the test Relay rule")
        assertTrue(url != RelayConfig.URL, "a debug build never falls back to the committed URL")
    }

    @Test
    fun `the build script's test Relay rule refuses production and anything but staging or a local Worker (PV58)`() {
        val build = File("build.gradle.kts").readText()
        // TestRelay runs the script's own pattern and isTestRelay, word for word; Gradle applies it to
        // a debug build's -Prelay.url and to benchmark's staging.
        assertTrue(TestRelay.RULE in build, "tool/build.gradle.kts's isTestRelay is TestRelay.RULE")
        assertTrue("""val stagingRelay = "$STAGING"""" in build)
        val accepted = listOf(
            STAGING, "http://10.0.2.2:8787", "http://10.0.2.2", "http://127.0.0.1:8787", "http://localhost:8787",
        )
        for (url in accepted) assertTrue(TestRelay.allows(url), "refused $url")
        val refused = listOf(
            "https://chessfax.com", "https:///chessfax.com", "https://x.chessfax.com", "https://club.chessfax.com",
            "https://chess-relay.yarosz.com", "https://example.com", "http://staging.chessfax.com",
            "https://staging.chessfax.com.example.com", "https://staging.chessfax.com:443",
            "https://staging.chessfax.com/v2", "https://staging.chessfax.com@chessfax.com",
            "https://chessfax.com#staging.chessfax.com", "http://10.0.2.2.example.com", "http://127.0.0.1@chessfax.com",
            "https://10.0.2.2:8787", "", "staging.chessfax.com",
        )
        for (url in refused) assertFalse(TestRelay.allows(url), "allowed $url")
        // Three slashes: no host at all, though OkHttp would still reach chessfax.com.
        assertEquals(null, URI("https:///chessfax.com").host)

        // Release keeps defaultConfig's empty RELAY_URL, so it talks to RelayConfig.URL (W8, what Light
        // builds); debug defaults to staging and refuses anything isTestRelay refuses; benchmark is staging.
        val defaultConfig = build.substringAfter("defaultConfig {").substringBefore("buildTypes {")
        assertTrue("""buildConfigField("String", "RELAY_URL", "\"\"")""" in defaultConfig)
        val debug = build.substringAfter("debug {").substringBefore("release {")
        assertTrue("""?: stagingRelay""" in debug)
        assertTrue("""require(isTestRelay(relayUrl))""" in debug)
        assertTrue("""buildConfigField("String", "RELAY_URL", "\"${'$'}relayUrl\"")""" in debug)
        val release = build.substringAfter("release {").substringBefore("create(\"benchmark\")")
        assertFalse("RELAY_URL" in release, "release sets no RELAY_URL of its own")
        val benchmark = build.substringAfter("create(\"benchmark\") {").substringBefore("buildFeatures {")
        assertTrue("""buildConfigField("String", "RELAY_URL", "\"${'$'}stagingRelay\"")""" in benchmark)
    }

    @Test
    fun `release carries no staging Access token, and the build script gives it no way to get one (PV83)`() {
        val build = File("build.gradle.kts").readText()
        val code = build.lines().filterNot { it.trim().startsWith("//") }.joinToString("\n")
        val defaultConfig = build.substringAfter("defaultConfig {").substringBefore("buildTypes {")
        for (field in listOf("RELAY_ACCESS_ID", "RELAY_ACCESS_SECRET")) {
            assertTrue("""buildConfigField("String", "$field", "\"\"")""" in defaultConfig, "defaultConfig's $field is empty")
        }
        val release = build.substringAfter("release {").substringBefore("create(\"benchmark\")")
        for (word in listOf("RELAY_ACCESS", "stagingAccess", "relay.access", "CF_ACCESS")) assertFalse(word in release, "release names $word")
        // The token is read in stagingAccess() alone, and only debug and benchmark call it.
        val reader = code.substringAfter("fun stagingAccess()").substringBefore("\nandroid {")
        for (source in listOf("relay.accessId", "relay.accessSecret", "CF_ACCESS_CLIENT_ID", "CF_ACCESS_CLIENT_SECRET")) {
            assertEquals(1, Regex(Regex.escape("\"$source\"")).findAll(code).count(), "$source is read once")
            assertTrue("\"$source\"" in reader, "$source is read in stagingAccess()")
        }
        val debug = build.substringAfter("debug {").substringBefore("release {")
        val benchmark = build.substringAfter("create(\"benchmark\") {").substringBefore("buildFeatures {")
        assertEquals(3, Regex("""stagingAccess\(\)""").findAll(code).count(), "defined once, called by debug and benchmark")
        assertTrue("= stagingAccess()" in debug && "= stagingAccess()" in benchmark)
        // No committed Gradle properties name the token: it comes from the machine that builds.
        for (path in listOf("../gradle.properties", "gradle.properties")) {
            val file = File(path)
            if (file.exists()) assertFalse("relay.access" in file.readText(), "$path names an Access token")
        }
        if (BuildConfig.BUILD_TYPE == "release") {
            assertEquals("", BuildConfig.RELAY_ACCESS_ID)
            assertEquals("", BuildConfig.RELAY_ACCESS_SECRET)
            assertEquals(null, RelayConfig.access)
        }
    }

    private companion object {
        /** Staging's custom domain (PV58), bound to the chessfax-staging Worker. */
        const val STAGING = "https://staging.chessfax.com"
    }

    @Test
    fun `only the debug build allows cleartext, and only to the local addresses`() {
        val config = File("src/debug/res/xml/network_security_config.xml").readText()
        assertTrue("""<base-config cleartextTrafficPermitted="false" />""" in config)
        val domains = Regex("""<domain[^>]*>([^<]+)</domain>""").findAll(config).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("10.0.2.2", "127.0.0.1"), domains)
        assertFalse(File("src/main/res/xml/network_security_config.xml").exists())
        assertFalse(File("src/release").exists(), "release has no source set of its own")
        val build = File("build.gradle.kts").readText()
        val debugBlock = build.substringAfter("debug {").substringBefore("release {")
        assertTrue("relay.url" in debugBlock, "the override is read in the debug block only")
        assertFalse("relay.url" in build.substringAfter("release {"), "no other build type reads it")
    }

    @Test
    fun `the review kit reaches only Chess preview, never a build of the Tool's own sources`() {
        // scripts/preview-build.sh --review copies it into a throwaway copy's src/debug; the repo's builds never see it.
        val kit = File("../scripts/review-kit/app")
        assertTrue(kit.isDirectory, "the kit lives outside the Tool")
        val tool = File("src").walkTopDown().filter { it.isFile && it.extension == "kt" && !it.path.startsWith("src/test") }
        tool.forEach { assertFalse("com.yarosz.chess.review" in it.readText(), "${it.path} reaches the review kit") }
        assertFalse(File("src/debug/kotlin").exists(), "debug has resources only; the kit's sources arrive in preview copies")
        val build = File("build.gradle.kts").readText()
        assertFalse("viewmodel.compose" in build, "the kit's extra dependency is added in preview copies only")
        assertFalse("review-kit" in build, "the build script never reaches into the kit")
        assertFalse("RECORD_AUDIO" in File("lighttool.toml").readText())
        File("src").listFiles().orEmpty().map { File(it, "AndroidManifest.xml") }.filter { it.isFile }
            .forEach { assertFalse("RECORD_AUDIO" in it.readText(), "${it.path} asks for the microphone") }
    }
}
