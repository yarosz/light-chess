import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.light.sdk)
}

// The staging Relay (decision log PV58): every build but release talks to it, so a test Game never
// enters production's Public Log, which is permanent. Release, the build Light makes and signs, talks
// to RelayConfig.URL, production. A test build's Relay is staging or a local Worker, nothing else:
// testRelayPattern is the one rule, and the tests that play Games (RelayEndToEndTest, SecondPhoneTest)
// and BoundaryTest read this very line and run it (tool/src/test/.../relay/TestRelay.kt).
val stagingRelay = "https://staging.chessfax.com"
val testRelayPattern = """https://staging\.chessfax\.com|http://(127\.0\.0\.1|localhost|10\.0\.2\.2)(:[0-9]{1,5})?"""
fun isTestRelay(url: String): Boolean =
    !runCatching { URI(url).host }.getOrNull().isNullOrEmpty() && Regex(testRelayPattern).matches(url)

// The staging Relay's Cloudflare Access service token (decision log PV83): staging sits behind Access,
// production does not. It comes from this machine, never the repo: -Prelay.accessId and
// -Prelay.accessSecret (or the same keys in ~/.gradle/gradle.properties), else the environment's
// CF_ACCESS_CLIENT_ID and CF_ACCESS_CLIENT_SECRET. Both or neither. Only debug and benchmark call
// this; release keeps defaultConfig's empty strings, and the app sends the token to staging only
// (relay/StagingAccess.kt).
fun stagingAccess(): Pair<String, String> {
    fun read(property: String, variable: String) =
        providers.gradleProperty(property).orElse(providers.environmentVariable(variable)).getOrElse("")
    val id = read("relay.accessId", "CF_ACCESS_CLIENT_ID")
    val secret = read("relay.accessSecret", "CF_ACCESS_CLIENT_SECRET")
    require(id.isEmpty() == secret.isEmpty()) {
        "relay.accessId and relay.accessSecret (or CF_ACCESS_CLIENT_ID and CF_ACCESS_CLIENT_SECRET) go together: set both or neither"
    }
    require(Regex("[A-Za-z0-9._-]*").matches(id + secret)) { "the Access token is letters, digits, '.', '_' or '-'" }
    return id to secret
}

android {
    compileSdk = rootProject.ext["compileSdk"] as Int

    signingConfigs {
        create("lightsdkDev") {
            storeFile = file("../light-sdk/sdk/keys/lightsdk-dev.jks")
            storePassword = "android"
            keyAlias = "lightsdk-dev"
            keyPassword = "android"
            enableV3Signing = true
            enableV4Signing = true
        }
    }

    defaultConfig {
        minSdk = rootProject.ext["minSdk"] as Int
        targetSdk = rootProject.ext["targetSdk"] as Int

        // Empty here, so release talks to RelayConfig.URL, committed (W8). Debug and benchmark set
        // their own below, staging by default, and never production (PV58).
        buildConfigField("String", "RELAY_URL", "\"\"")
        // Empty here, so release carries no Access token (PV83). Debug and benchmark set theirs below.
        buildConfigField("String", "RELAY_ACCESS_ID", "\"\"")
        buildConfigField("String", "RELAY_ACCESS_SECRET", "\"\"")
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("lightsdkDev")
            // Staging, unless -Prelay.url=<url> points the build at another Relay, such as a local
            // `wrangler dev` Worker reached from the emulator as http://10.0.2.2:8787 (W8). Never
            // production (PV58). It goes into the debug variant's generated BuildConfig only; release
            // never reads it. src/debug's network security config allows the local cleartext.
            val relayUrl = providers.gradleProperty("relay.url").orNull?.trimEnd('/') ?: stagingRelay
            require(isTestRelay(relayUrl)) {
                "relay.url must be $stagingRelay or a local Worker (http:// to 127.0.0.1, localhost or 10.0.2.2, with an optional port), never production, whose Public Log is permanent (PV58); got $relayUrl"
            }
            buildConfigField("String", "RELAY_URL", "\"$relayUrl\"")
            val (accessId, accessSecret) = stagingAccess()
            buildConfigField("String", "RELAY_ACCESS_ID", "\"$accessId\"")
            buildConfigField("String", "RELAY_ACCESS_SECRET", "\"$accessSecret\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("lightsdkDev")
        }
        // The engine benchmark (scripts/bench.sh, decision E11): the only variant with src/benchmark.
        // Not debuggable by default, since ART runs a debuggable app slower; -Pbench.debuggable=true
        // builds the same APK debuggable, for comparison. Light's builder builds release only and
        // extracts src/main only, so it never sees this code.
        create("benchmark") {
            isDebuggable = providers.gradleProperty("bench.debuggable").orNull == "true"
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("lightsdkDev")
            matchingFallbacks += listOf("release")
            // The trigger (BenchEntryPoint): the suite runs once per build id, with this many runs.
            val runs = providers.gradleProperty("bench.runs").orNull ?: "5"
            require(runs.toIntOrNull() in 1..50) { "bench.runs must be 1-50, got $runs" }
            val id = providers.gradleProperty("bench.id").orNull ?: ""
            require(id.matches(Regex("[A-Za-z0-9_-]*"))) { "bench.id must be letters, digits, _ or -" }
            buildConfigField("int", "BENCH_RUNS", runs)
            buildConfigField("String", "BENCH_ID", "\"$id\"")
            // Which suite the trigger runs: the engine's searches, what History costs (HistoryBench, PV96), or
            // History's files seeded for timing the Games page as it opens (games-page, PV97).
            val suite = providers.gradleProperty("bench.suite").orNull ?: "engine"
            require(suite in setOf("engine", "history", "games-page")) { "bench.suite must be engine, history or games-page, got $suite" }
            buildConfigField("String", "BENCH_SUITE", "\"$suite\"")
            // Not the build Light makes, so not production's Relay either (PV58).
            require(isTestRelay(stagingRelay))
            buildConfigField("String", "RELAY_URL", "\"$stagingRelay\"")
            val (accessId, accessSecret) = stagingAccess()
            buildConfigField("String", "RELAY_ACCESS_ID", "\"$accessId\"")
            buildConfigField("String", "RELAY_ACCESS_SECRET", "\"$accessSecret\"")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    lint {
        warningsAsErrors = false
        error += "RestrictedApi"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            // Perft runs millions of immutable Positions; give the test JVM room.
            it.maxHeapSize = "2g"
            // -Dperft.deep=true adds the two slowest perft counts (PerftTest).
            it.systemProperty("perft.deep", providers.systemProperty("perft.deep").getOrElse("false"))
            // -Dbench.runs=<n> runs the engine benchmark suite on this JVM (BenchSuiteJvmTest).
            providers.systemProperty("bench.runs").orNull?.let { runs -> it.systemProperty("bench.runs", runs) }
            // -Dbench.history=<repeats> runs the History size benchmark on this JVM (HistoryBenchJvmTest, PV96).
            providers.systemProperty("bench.history").orNull?.let { repeats -> it.systemProperty("bench.history", repeats) }
            providers.systemProperty("bench.history.sizes").orNull?.let { sizes -> it.systemProperty("bench.history.sizes", sizes) }
            // -Dcalibrate=<modes> runs the Level calibration (LevelCalibrationTest, docs/levels.md).
            // -Dcorrespondence.seeds=<n> runs more seeds of CorrespondencePropertyTest; -Drelay.e2e=<url>
            // runs RelayEndToEndTest against a local Worker (chessfax/relay README.md); -Drelay.phone=<url> with
            // relay.phone.dir and relay.phone.cmd runs SecondPhoneTest, a second phone against the emulator
            // (relay.phone.fax=on turns its fax numbers on).
            // -Dconformance.write=<dir> writes the rules conformance vectors (scripts/conformance-vectors.sh).
            // -Drandom.games=<n> and -Drandom.games.seed=<s> size the random Games (scripts/random-games.sh).
            for (key in listOf("conformance.write", "random.games", "random.games.seed", "correspondence.seeds", "relay.e2e", "relay.phone", "relay.phone.dir", "relay.phone.cmd", "relay.phone.fax", "calibrate", "calibrate.threads", "calibrate.rounds", "calibrate.karballo", "calibrate.karballo.nodes", "calibrate.levels", "calibrate.set", "calibrate.seeds", "calibrate.elos", "calibrate.stockfish", "calibrate.stockfish.nodes", "calibrate.plan", "calibrate.pgn", "calibrate.firstRound")) {
                providers.systemProperty(key).orNull?.let { value -> it.systemProperty(key, value) }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(rootProject.ext["jvmTarget"] as String)
        targetCompatibility = JavaVersion.toVersion(rootProject.ext["jvmTarget"] as String)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.fromTarget(rootProject.ext["jvmTarget"] as String))
    }
}

dependencies {
    implementation(project(":sdk:client"))
    testImplementation(libs.kotlin.test)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

// Light's sdk:ui declares ML Kit and CameraX only for LightQrCodeScanner, which Chess never shows; ML
// Kit brings Play services, Firebase components and Google's Data Transport. None of it ships (decision
// log T1, lightphone/light-sdk#178). Calling the scanner would crash: a Tool that needs it drops this.
configurations.configureEach {
    exclude(group = "com.google.mlkit")
    exclude(group = "com.google.android.gms")
    exclude(group = "com.google.firebase")
    exclude(group = "com.google.android.datatransport")
    exclude(group = "com.google.android.odml")
    exclude(group = "androidx.camera")
}
