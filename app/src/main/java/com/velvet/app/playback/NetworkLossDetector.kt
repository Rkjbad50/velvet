package com.velvet.app.playback

import java.net.UnknownHostException

/**
 * Pure helper distinguishing true offline / DNS loss from server or source errors.
 * Keeps JioSaavn and YouTube from being invalidated, evicted, or skipped when the user's
 * own internet drops.
 */
object NetworkLossDetector {

    /**
     * Returns true if the device currently lacks a validated internet connection, OR if any
     * exception in [error]'s cause chain is an [UnknownHostException] (including those wrapped
     * inside plain `IOException`s by StreamResolver).
     */
    fun isNetworkLoss(hasValidatedNetwork: Boolean, error: Throwable): Boolean {
        if (!hasValidatedNetwork) return true
        val seen = HashSet<Throwable>()
        var cur: Throwable? = error
        while (cur != null && seen.add(cur)) {
            if (cur is UnknownHostException) return true
            cur = cur.cause
        }
        return false
    }
}
