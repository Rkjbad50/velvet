package com.velvet.app.recommendation.ranking

import com.velvet.app.data.Song
import com.velvet.app.recommendation.model.TrackFeatureRecord

/**
 * Which listening scene a track belongs to.
 *
 * Language is far too coarse to carry this: "Hindi" contains Bollywood playback, Haryanvi regional
 * pop, Bhojpuri, and devotional. R Maan and Kishore Kumar are both "Hindi" and share nothing.
 */
enum class Scene {
    BOLLYWOOD_PLAYBACK,
    REGIONAL_HARYANVI,
    REGIONAL_BHOJPURI,
    REGIONAL_PUNJABI,
    DEVOTIONAL,
    INDIE_POP,
    CLASSICAL,
    UNKNOWN,
}

/**
 * Artist -> scene, curated.
 *
 * A table, not a guess: no text rule reliably separates Haryanvi pop from Bollywood playback, and a
 * wrong guess is worse than UNKNOWN. Keep this list in one file so adding a name is a one-line
 * change. Names are normalised to lowercase.
 */
object SceneRegistry {

    private val haryanvi = setOf(
        "r maan", "raju punjabi", "sapna choudhary", "amit saini rohtakiya", "masoom sharma",
        "kd desi rock", "renuka panwar", "gulzaar chhaniwala", "pardeep bhaan", "vikram sarkari",
    )

    private val bhojpuri = setOf(
        "pawan singh", "khesari lal yadav", "nirahua", "dinesh lal yadav", "shubham sharma",
        "anjali raghav", "akshara singh",
    )

    private val punjabi = setOf(
        "diljit dosanjh", "sidhu moose wala", "karan aujla", "ap dhillon", "shubh", "guru randhawa",
        "b praak", "ammy virk",
    )

    // Only artists whose catalog is overwhelmingly devotional stay here; multi-genre Bollywood
    // playback singers (e.g. Hariharan, Shankar Mahadevan, Jubin Nautiyal, Suresh Wadkar) are
    // classified at the track level via DEVOTIONAL_TITLE_REGEX / TrackFeatureRecord.
    private val devotionalArtists = setOf(
        "anuradha paudwal", "lakhbir singh lakkha", "gulshan kumar",
    )

    private val DEVOTIONAL_TITLE_REGEX = Regex(
        """(?i)\b(chalisa|aarti|arti|bhajan|stotram|stotra|mantra|ashtak|keertan|kirtan)\b""",
    )

    fun sceneOf(artist: String, title: String): Scene {
        val key = normalise(artist)
        if (key in haryanvi) return Scene.REGIONAL_HARYANVI
        if (key in bhojpuri) return Scene.REGIONAL_BHOJPURI
        if (key in punjabi) return Scene.REGIONAL_PUNJABI
        if (key in devotionalArtists) return Scene.DEVOTIONAL
        if (DEVOTIONAL_TITLE_REGEX.containsMatchIn(title)) return Scene.DEVOTIONAL
        return Scene.UNKNOWN
    }

    fun factsFor(song: Song, features: TrackFeatureRecord?): RankFacts {
        val primaryArtist = features?.artistDisplayNames?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: song.artist
        val eraDecade = features?.eraStartYear?.let { (it / 10) * 10 }
            ?: features?.eraBucket?.let { bucket ->
                Regex("""(19\d0|20\d0)""").find(bucket)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }
        var scene = sceneOf(primaryArtist, song.title)
        if (scene == Scene.UNKNOWN) {
            scene = inferDynamicScene(song, features)
        }
        return RankFacts(
            artist = normalise(primaryArtist),
            composer = features?.artistDisplayNames?.firstOrNull()?.takeIf { it.isNotBlank() }
                ?: song.artist.takeIf { it.isNotBlank() },
            label = song.rawUploaderName?.takeIf { it.isNotBlank() },
            eraDecade = eraDecade,
            scene = scene,
        )
    }

    private fun inferDynamicScene(
        song: Song,
        features: TrackFeatureRecord?,
    ): Scene {
        val regionTokens = features?.regionIds.orEmpty().map { it.lowercase() }
        val genreTokens = (
            features?.genreIds?.keys.orEmpty() +
                features?.subgenreIds?.keys.orEmpty() +
                features?.musicTypes?.keys.orEmpty().map { it.name }
            ).map { it.lowercase() }
        val metaText = listOfNotNull(song.album, song.releaseDescriptionHint, song.rawUploaderName)
            .joinToString(" ")
            .lowercase()

        val isFeatureDevotional = (features?.devotionalFormatIds?.isNotEmpty() == true) ||
            features?.musicTypes?.keys?.any {
                it == com.velvet.app.recommendation.model.MusicType.DEVOTIONAL ||
                    it == com.velvet.app.recommendation.model.MusicType.BHAJAN ||
                    it == com.velvet.app.recommendation.model.MusicType.AARTI ||
                    it == com.velvet.app.recommendation.model.MusicType.CHALISA ||
                    it == com.velvet.app.recommendation.model.MusicType.MANTRA ||
                    it == com.velvet.app.recommendation.model.MusicType.QAWALI
            } == true ||
            genreTokens.any {
                it.contains("devotional") || it.contains("bhajan") || it.contains("aarti") ||
                    it.contains("chalisa") || it.contains("mantra") || it.contains("kirtan") ||
                    it.contains("gurbani") || it.contains("shabad") || it.contains("qawwali") ||
                    it.contains("qawali")
            }
        if (isFeatureDevotional) return Scene.DEVOTIONAL

        val combined = (regionTokens + genreTokens + listOf(metaText)).joinToString(" ")
        return when {
            regionTokens.any { it.contains("haryanvi") || it == "hr" } ||
                HARYANVI_REGEX.containsMatchIn(combined) -> Scene.REGIONAL_HARYANVI
            regionTokens.any { it.contains("bhojpuri") || it == "bh" } ||
                BHOJPURI_REGEX.containsMatchIn(combined) -> Scene.REGIONAL_BHOJPURI
            regionTokens.any { it.contains("punjabi") || it == "pa" } ||
                PUNJABI_REGEX.containsMatchIn(combined) -> Scene.REGIONAL_PUNJABI
            genreTokens.any {
                it.contains("classical") || it.contains("hindustani") ||
                    it.contains("carnatic") || it.contains("ghazal")
            } || CLASSICAL_REGEX.containsMatchIn(metaText) ->
                Scene.CLASSICAL
            genreTokens.any {
                it.contains("indie") || it.contains("lofi") || it.contains("lo-fi") ||
                    it.contains("synth") || it.contains("alt_pop")
            } || INDIE_REGEX.containsMatchIn(metaText) ->
                Scene.INDIE_POP
            genreTokens.any {
                it.contains("bollywood") || it.contains("filmi") || it.contains("soundtrack")
            } || BOLLYWOOD_REGEX.containsMatchIn(metaText) -> Scene.BOLLYWOOD_PLAYBACK
            else -> Scene.UNKNOWN
        }
    }

    private val HARYANVI_REGEX = Regex("""\bharyanvi\b""")
    private val BHOJPURI_REGEX = Regex("""\bbhojpuri\b""")
    private val PUNJABI_REGEX = Regex("""\bpunjabi\b""")
    private val CLASSICAL_REGEX = Regex("""\b(classical|hindustani|carnatic|ghazal)\b""")
    private val INDIE_REGEX = Regex("""\b(indie|lo-fi|lofi)\b""")
    private val BOLLYWOOD_REGEX = Regex("""\b(from\s+"|original motion picture|soundtrack|bollywood)\b""")

    fun normalise(artist: String): String = artist
        .lowercase()
        .substringBefore(',')
        .substringBefore('&')
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

data class RankFacts(
    val artist: String,
    val composer: String? = null,
    val label: String? = null,
    val eraDecade: Int? = null,
    val scene: Scene,
)

/**
 * Scene coherence as a multiplier.
 *
 * A multiplier of [SCENE_BOOST] ensures a scene-mate with a mediocre relevance score beats an
 * out-of-scene track with high popularity. Popularity is tiny and additive so it only orders
 * within a scene.
 */
object SceneRanker {

    /** 3.0 is enough to beat the popularity spread on a normal queue. */
    const val SCENE_BOOST = 3.0

    /** Popularity may reorder inside a scene, never across one. */
    const val POPULARITY_WEIGHT = 0.05

    fun isSceneMate(seed: RankFacts, candidate: RankFacts): Boolean {
        if (seed.artist.isNotBlank() && same(seed.artist, candidate.artist)) return true
        if (!seed.composer.isNullOrBlank() && same(seed.composer, candidate.composer)) return true
        if (seed.scene != Scene.UNKNOWN && seed.scene == candidate.scene) return true
        if (!seed.label.isNullOrBlank() && same(seed.label, candidate.label) &&
            seed.eraDecade != null && seed.eraDecade == candidate.eraDecade
        ) return true
        return false
    }

    fun score(relevance: Double, seed: RankFacts, candidate: RankFacts, popularityPercentile: Double): Double {
        val boost = if (isSceneMate(seed, candidate)) SCENE_BOOST else 1.0
        return relevance * boost + popularityPercentile.coerceIn(0.0, 1.0) * POPULARITY_WEIGHT
    }

    private fun same(a: String?, b: String?): Boolean =
        !a.isNullOrBlank() && !b.isNullOrBlank() && a.equals(b, ignoreCase = true)
}

/**
 * Chooses what actually enters the queue without padding a short scene-local pool with
 * unrelated popular tracks.
 */
object QueueFiller {

    fun fill(
        seed: RankFacts,
        local: List<Pair<String, RankFacts>>,
        general: List<Pair<String, RankFacts>>,
        target: Int,
        minLocal: Int = 12,
    ): List<String> {
        if (local.size >= minLocal) return local.take(target).map { it.first }

        val out = ArrayList<String>(target)
        local.forEach { out.add(it.first) }
        for (candidate in general) {
            if (out.size >= target) break
            if (!SceneRanker.isSceneMate(seed, candidate.second)) continue
            if (candidate.first in out) continue
            out.add(candidate.first)
        }
        return out
    }
}
