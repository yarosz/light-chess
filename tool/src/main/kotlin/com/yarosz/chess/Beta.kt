package com.yarosz.chess

import android.util.Log
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A feature behind the beta switch (PV76). Turning beta on turns on every entry. [wire] is the name a
 * Beta feedback message lists it by, the only place it ever leaves the phone; [display] is the name the
 * review page shows.
 */
enum class BetaFeature(val wire: String, val display: String) {
    /** Fax numbers (PV79): Play online's way to play someone again. */
    FAX_NUMBERS("fax-numbers", "Fax numbers"),

    /** How to play (PV82): Settings' row that replays the guided first Game. */
    HOW_TO_PLAY("how-to-play", "How to play"),
    ;

    companion object {
        fun ofWire(wire: String): BetaFeature? = entries.firstOrNull { it.wire == wire }
    }
}

/** The beta switch's build-time facts (PV76). */
object Beta {
    /**
     * Whether this build has a beta at all. A release that sets it false hides the switch's effect
     * and Home's Beta feedback row, whatever the phone saved.
     */
    const val AVAILABLE = true

    /** Taps on About's version line that offer to turn beta on, or off. */
    const val TAPS = 7
}

/**
 * The beta switch (PV76): whether this phone has turned beta features on, kept through [SaveFile] as
 * `beta.txt` in filesDir and sent nowhere. Not a secret and not a security boundary: anyone can find
 * it. Process-wide, like [ModeOwner]. With [available] false (a release without a beta) nothing is
 * on, whatever `beta.txt` says, and the file stays for a later build that has one.
 */
class BetaOwner private constructor(dir: File, val available: Boolean) {
    private val file = SaveFile(dir, FILE, { if (it) ON else OFF }, { text -> text.trim().let { if (it == ON) true else if (it == OFF) false else null } })
    private val onFlow = MutableStateFlow(available && file.load() == true)

    /** Whether beta features are on: what the phone saved, while the build has a beta. */
    val on: StateFlow<Boolean> = onFlow

    fun isOn(feature: BetaFeature): Boolean = feature in features()

    /** The features on now, in the registry's order: all of them while beta is on, else none. */
    fun features(): List<BetaFeature> = if (onFlow.value) BetaFeature.entries else emptyList()

    fun set(on: Boolean) {
        onFlow.value = available && on
        try {
            file.save(on)
        } catch (e: IOException) {
            Log.w("Chess", "$FILE save failed", e)
        }
    }

    companion object {
        const val FILE = "beta.txt"
        private const val ON = "on"
        private const val OFF = "off"
        private val owners = HashMap<String, BetaOwner>()

        fun of(filesDir: File, available: Boolean = Beta.AVAILABLE): BetaOwner =
            synchronized(owners) { owners.getOrPut(filesDir.canonicalPath) { BetaOwner(filesDir, available) } }

        /** Drops [filesDir]'s owner: for tests, whose temporary directories come and go. */
        internal fun forget(filesDir: File) {
            synchronized(owners) { owners.remove(filesDir.canonicalPath) }
        }
    }
}

/** What [Beta.TAPS] taps on About's version line offer (PV76). */
enum class BetaOffer { TURN_ON, TURN_OFF }

/**
 * The taps on one About page's version line (PV76): every [Beta.TAPS]th offers to turn beta on, or
 * off while it is on, and counting starts again. A build without a beta offers nothing.
 */
class VersionTaps(private val beta: BetaOwner) {
    private var count = 0

    fun tap(): BetaOffer? {
        if (!beta.available || ++count < Beta.TAPS) return null
        count = 0
        return if (beta.on.value) BetaOffer.TURN_OFF else BetaOffer.TURN_ON
    }
}
