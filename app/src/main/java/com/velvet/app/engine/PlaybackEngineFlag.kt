package com.velvet.app.engine

import android.app.Service

/**
 * Phase 6 cutover: [EnginePlaybackService] is now the single default playback engine.
 */
object PlaybackEngineFlag {
    val isNewEngineActive: Boolean = true

    fun activeServiceClass(): Class<out Service> = EnginePlaybackService::class.java
}
