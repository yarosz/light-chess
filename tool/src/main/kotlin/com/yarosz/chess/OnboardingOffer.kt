package com.yarosz.chess

import android.util.Log
import java.io.File
import java.io.IOException

/**
 * Whether How to play opens at launch (PV92): only on a fresh install's first launch, as
 * [WhatsNewOwner.freshInstall] tells it, and only once. The offer is recorded as `how_to_play.txt`
 * in filesDir the moment How to play opens, not when it ends, so a kill midway never offers it twice.
 * Process-wide, like [WhatsNewOwner], so a second activity in the same process is not offered it either.
 */
class OnboardingOffer private constructor(dir: File, private val fresh: Boolean) {
    private val file = SaveFile(dir, FILE, { OFFERED }, { text -> text.trim().takeIf { it == OFFERED } })
    private var offered = file.load() != null

    /** True once, on a fresh install's first launch; records the offer before How to play opens. */
    fun takeAtLaunch(): Boolean {
        if (!fresh || offered) return false
        offered = true
        try {
            file.save(OFFERED)
        } catch (e: IOException) {
            Log.w("Chess", "$FILE save failed", e)
        }
        return true
    }

    companion object {
        const val FILE = "how_to_play.txt"
        private const val OFFERED = "offered"
        private val owners = HashMap<String, OnboardingOffer>()

        fun of(filesDir: File): OnboardingOffer = synchronized(owners) {
            owners.getOrPut(filesDir.canonicalPath) { OnboardingOffer(filesDir, WhatsNewOwner.of(filesDir).freshInstall) }
        }

        /** Drops [filesDir]'s owner: for tests, whose temporary directories come and go. */
        internal fun forget(filesDir: File) {
            synchronized(owners) { owners.remove(filesDir.canonicalPath) }
        }
    }
}
