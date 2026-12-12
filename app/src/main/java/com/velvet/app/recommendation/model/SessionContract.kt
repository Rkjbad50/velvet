package com.velvet.app.recommendation.model

import kotlinx.serialization.Serializable

/**
 * Immutable identity frozen when a playback session starts.
 *
 * Autoplay/Radio candidates are only accepted while they still match this contract. It is safe
 * in old backups because every field has a default and [schemaVersion] defaults to 0.
 */
@Serializable
data class SessionContract(
    val schemaVersion: Int = 0,
    val sessionId: String = "",
    val seedId: String = "",
    val seedTitle: String = "",
    val mode: String = RecommendationMode.AUTOPLAY_REFILL.name,
    val languageIds: Set<String> = emptySet(),
    val compositionKey: String = "",
    val category: String? = null,
    val format: String? = null,
    val deityIds: Set<String> = emptySet(),
    val eraBucket: String? = null,
    val createdAtMs: Long = 0L,
)
