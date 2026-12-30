package com.velvet.app.engine

import android.app.Service
import com.velvet.app.VelvetApp
import com.velvet.app.playback.PlaybackService

/**
 * Process-lifetime gate for the experimental playback engine.
 * Read ONCE per process so both engines can NEVER run or own the MediaSession simultaneously.
 * Changing the Developer option takes effect on the next app restart.
 */
object PlaybackEngineFlag {
    @Volatile
    private var snapshot: Boolean? = null

    val isNewEngineActive: Boolean
        get() = snapshot ?: synchronized(this) {
            snapshot ?: runCatching { VelvetApp.library.data.value.newPlaybackEngine }
                .getOrDefault(false)
                .also { snapshot = it }
        }

    fun activeServiceClass(): Class<out Service> =
        if (isNewEngineActive) EnginePlaybackService::class.java else PlaybackService::class.java

    /** Test-only override helper; production reads Library once per process. */
    internal fun resetForTest(enabled: Boolean) {
        snapshot = enabled
    }
}
