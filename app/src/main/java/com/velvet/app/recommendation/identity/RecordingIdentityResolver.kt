package com.velvet.app.recommendation.identity

import com.velvet.app.data.BoundedCache
import com.velvet.app.data.Song
import com.velvet.app.playback.SongIdentity
import com.velvet.app.recommendation.model.MusicalWorkRef
import com.velvet.app.recommendation.model.ProviderTrackRef
import com.velvet.app.recommendation.model.ReleaseAudioClass
import com.velvet.app.recommendation.model.TrackIdentity
import com.velvet.app.recommendation.model.VersionKind
import java.util.Locale

/**
 * Separates provider item identity, canonical recording identity (performance/arrangement),
 * and underlying musical work identity while delegating matching heuristics to [SongIdentity].
 */
object RecordingIdentityResolver {

    private val workCache = BoundedCache<String, MusicalWorkRef>(1_500)
    private val identityCache = BoundedCache<String, TrackIdentity>(1_500)

    private fun songCacheKey(song: Song): String =
        "${song.id}|${song.title}|${song.artist}|${song.album.orEmpty()}|${song.durationSec}|" +
            "${song.isTopicRelease}|${song.isUploaderVerified}|${song.rawUploaderName.orEmpty()}|" +
            "${song.hasSquareArtwork}|${song.releaseDescriptionHint.orEmpty()}|${song.isYouTubeMusicCatalog}"

    private val WORK_VERSION_PAREN_REGEX = Regex(
        """[\[(][^)\]]*\b(?:remix|remixed|dj\s+mix|club\s+mix|slowed|reverb|lofi|lo-fi|sped\s+up|speed\s+up|speedup|""" +
            """nightcore|acoustic|unplugged|live|concert|cover|instrumental|karaoke|mashup|remaster|remastered|""" +
            """reprise|jhankar|encore|version)\b[^)\]]*[\])]""",
        RegexOption.IGNORE_CASE,
    )

    private val WORK_VERSION_TAIL_REGEX = Regex(
        """(?i)(?:\s*-\s*(?:dj\s+)?(?:remix|live(?:\s+performance|\s+concert|\s+session)?|acoustic|unplugged|""" +
            """slowed(?:\s*\+?\s*reverb)?|reverb|lofi|lo-fi|mashup|instrumental|karaoke|cover(?:\s+by\s+.*)?)|""" +
            """\b(?:live\s+performance|live\s+concert|dj\s+remix|slowed\s*\+?\s*reverb)\b)$""",
    )

    fun resolveWork(song: Song): MusicalWorkRef {
        val key = songCacheKey(song)
        return workCache.getOrPut(key) {
            val rawTitle = song.title.trim()
            val baseTitle = WORK_VERSION_TAIL_REGEX.replace(
                WORK_VERSION_PAREN_REGEX.replace(rawTitle, " "),
                " ",
            ).trim().ifBlank { rawTitle }
            val parsed = SongIdentity.normalizeTitle(baseTitle)
            val rawParsed = SongIdentity.normalizeTitle(rawTitle)
            val artists = (SongIdentity.normalizeArtists(song.artist) + rawParsed.extraArtists)
                .filter { it.isNotBlank() }
                .toSet()
            val primary = artists.firstOrNull() ?: song.artist.lowercase(Locale.ROOT).trim().take(20)
            MusicalWorkRef(
                workId = "work:${parsed.comparisonKey}|$primary",
                normalizedTitle = parsed.cleanTitle,
                comparisonKey = parsed.comparisonKey,
                primaryArtists = artists,
                albumOrWorkTitle = rawParsed.movie ?: song.album,
            )
        }
    }

    fun resolve(
        song: Song,
        musicBrainzRecordingId: String? = null,
        isrc: String? = null,
        fetchedAtMillis: Long = 0L,
    ): TrackIdentity {
        val cacheKey = "${songCacheKey(song)}|${musicBrainzRecordingId.orEmpty()}|${isrc.orEmpty()}"
        if (fetchedAtMillis == 0L) {
            identityCache[cacheKey]?.let { return it }
        }
        val parsed = SongIdentity.normalizeTitle(song.title)
        val work = resolveWork(song)
        val classification = ReleaseAudioClassifier.classifyForGeneratedQueue(song)
        val versionKind = ReleaseAudioClassifier.detectVersionKind(song)
        val versionSuffix = versionBucket(versionKind, parsed.versionTags)

        val primaryArtist = work.primaryArtists.firstOrNull()
            ?: song.artist.lowercase(Locale.ROOT).trim().take(20)
        val canonicalRecId = when {
            !isrc.isNullOrBlank() -> "rec:isrc:${isrc.trim().uppercase(Locale.ROOT)}"
            !musicBrainzRecordingId.isNullOrBlank() -> "rec:mbid:${musicBrainzRecordingId.trim()}"
            else -> "rec:${work.comparisonKey}|$primaryArtist|$versionSuffix"
        }

        val evidence = buildSet {
            addAll(classification.evidence)
            add("version_kind:${versionKind.name.lowercase(Locale.ROOT)}")
            if (!isrc.isNullOrBlank()) add("isrc")
            if (!musicBrainzRecordingId.isNullOrBlank()) add("musicbrainz_id")
            if (!parsed.movie.isNullOrBlank() || !song.album.isNullOrBlank()) add("album_or_movie_present")
        }

        val identityConfidence = when {
            !isrc.isNullOrBlank() || !musicBrainzRecordingId.isNullOrBlank() -> 0.98
            classification.audioClass == ReleaseAudioClass.VERIFIED_TOPIC_AUDIO && parsed.comparisonKey.isNotBlank() -> 0.92
            classification.isVerifiedOriginalAudio && parsed.comparisonKey.isNotBlank() && work.primaryArtists.isNotEmpty() -> 0.85
            parsed.comparisonKey.isNotBlank() && work.primaryArtists.isNotEmpty() -> 0.72
            else -> 0.45
        }

        val providerRef = ProviderTrackRef(
            provider = "youtube",
            providerItemId = song.id,
            playbackLocator = song.artistUrl,
            uploaderOrChannel = song.rawUploaderName ?: song.artist,
            verifiedChannel = song.isUploaderVerified,
            isTopicChannel = song.isTopicRelease || classification.audioClass == ReleaseAudioClass.VERIFIED_TOPIC_AUDIO,
            fetchedAtMillis = fetchedAtMillis,
        )

        val computed = TrackIdentity(
            providerRefs = listOf(providerRef),
            canonicalRecordingId = canonicalRecId,
            workId = work.workId,
            musicBrainzRecordingId = musicBrainzRecordingId,
            isrc = isrc,
            confidence = identityConfidence,
            versionKind = versionKind,
            releaseClassification = classification,
            identityEvidence = evidence,
        )
        if (fetchedAtMillis == 0L) {
            identityCache[cacheKey] = computed
        }
        return computed
    }

    /**
     * Checks whether two provider tracks represent the exact same underlying recording
     * (never collapsing distinct live, remix, cover, acoustic, or studio recordings).
     */
    fun isSameRecording(a: Song, b: Song): Boolean {
        if (a.id.isNotBlank() && a.id == b.id) return true
        val vA = ReleaseAudioClassifier.detectVersionKind(a)
        val vB = ReleaseAudioClassifier.detectVersionKind(b)
        if (!areVersionKindsCompatibleForRecordingMatch(vA, vB)) return false
        return SongIdentity.isStrictMatch(a, b)
    }

    /**
     * Checks whether two tracks share the same musical composition/work even if one is
     * studio original and another is acoustic/live/remix/cover.
     */
    fun isSameMusicalWork(a: Song, b: Song): Boolean {
        val wA = resolveWork(a)
        val wB = resolveWork(b)
        if (wA.comparisonKey.isBlank() || wB.comparisonKey.isBlank()) return false
        if (wA.comparisonKey != wB.comparisonKey) return false
        return wA.primaryArtists.isEmpty() || wB.primaryArtists.isEmpty() ||
            wA.primaryArtists.any { it in wB.primaryArtists }
    }

    private val HONORIFIC_NOISE_WORDS = setOf(
        "shree", "shri", "sri", "jai", "om", "maa", "mata", "baba", "lord",
        "the", "a", "an", "of", "vol", "part", "chapter", "full", "original",
    )

    /**
     * Well-known devotional works are COMPOSITION FAMILIES: every rendition/creator/script variant
     * of the same work shares one key so Autoplay/Radio can keep at most one slot, while the next
     * songs come from other works of the same deity and feel. Keys are evidence-only title keys;
     * unknown titles keep the existing comparison key unchanged.
     */
    private data class DevotionalFamily(val familyKey: String, val aliases: List<String>)

    private val DEVOTIONAL_FAMILIES = listOf(
        DevotionalFamily("family:devotional:hanuman_chalisa", listOf("hanuman chalisa", "hanuman chaalisa", "hanuman chalisha")),
        DevotionalFamily("family:devotional:hanuman_aarti", listOf("hanuman aarti", "hanuman arti")),
        DevotionalFamily("family:devotional:hanuman_ashtak", listOf("sankat mochan hanuman ashtak", "sankat mochan hanuman astak")),
        DevotionalFamily("family:devotional:bajrang_baan", listOf("bajrang baan", "bajrang ban")),
        DevotionalFamily("family:devotional:hanuman_stotra", listOf("hanuman stotra", "hanuman stotram")),
        DevotionalFamily("family:devotional:shiv_chalisa", listOf("shiv chalisa")),
        DevotionalFamily("family:devotional:shiv_tandav_stotram", listOf("shiv tandav stotra", "shiv tandav stotram")),
        DevotionalFamily("family:devotional:gayatri_mantra", listOf("gayatri mantra")),
        DevotionalFamily("family:devotional:om_jai_jagdish_hare", listOf("om jai jagdish hare", "jagdish hare aarti")),
        DevotionalFamily("family:devotional:mahamrityunjaya_mantra", listOf("mahamrityunjaya mantra", "mahamrityunjay mantra")),
        DevotionalFamily("family:devotional:durga_chalisa", listOf("durga chalisa")),
        DevotionalFamily("family:devotional:krishna_aarti", listOf("krishna aarti", "krishna arti")),
        DevotionalFamily("family:devotional:ram_raksha_stotra", listOf("ram raksha stotra", "ram raksha stotram")),
        DevotionalFamily("family:devotional:vishnu_sahasranama", listOf("vishnu sahasranama", "vishnu sahasranam")),
    )

    private val FAMILY_HONORIFIC_REGEX = Regex("""\b(?:shree|shri|sri|jai|jay|jy|om)\b""")
    private val FAMILY_AAI_REGEX = Regex("""\b(?:chaalisa|chalisha)\b""")
    private val FAMILY_SPACE_REGEX = Regex("""\s+""")

    private val DEVOTIONAL_FAMILY_BY_ALIAS: Map<String, String> = buildMap {
        DEVOTIONAL_FAMILIES.forEach { family ->
            family.aliases.forEach { alias -> put(normalizeDevotionalFamilyPhrase(alias), family.familyKey) }
        }
    }

    /** Also catches real uploads like "Hanuman Chalisa Superfast" that keep the work phrase plus a style suffix. */
    private val DEVOTIONAL_FAMILY_PATTERNS: List<Pair<Regex, String>> = DEVOTIONAL_FAMILIES
        .flatMap { family ->
            family.aliases.map { alias ->
                Regex("""\b${Regex.escape(normalizeDevotionalFamilyPhrase(alias))}\b""") to family.familyKey
            }
        }
        .sortedByDescending { it.first.pattern.length }

    private fun normalizeDevotionalFamilyPhrase(raw: String): String {
        var s = SongIdentity.collapseHindiLatinVariants(raw.lowercase(Locale.ROOT))
        s = FAMILY_HONORIFIC_REGEX.replace(s, " ")
        s = s.replace(Regex("""\bhnuman\b"""), "hanuman")
        s = s.replace(Regex("""\bsiw\b"""), "shiv")
        s = s.replace(Regex("""\barti\b"""), "aarti")
        s = FAMILY_AAI_REGEX.replace(s, "chalisa")
        s = s.replace(Regex("""\bastak\b"""), "ashtak")
        s = s.replace(Regex("""\btandaw\b"""), "tandav")
        s = s.replace(Regex("""\bban\b"""), "baan")
        return FAMILY_SPACE_REGEX.replace(s, " ").trim()
    }

    private val COMPOSITION_VARIANT_STRIP_REGEX = Regex(
        """\b(?:superfast|super\s+fast|lofi|lo\s+fi|slowed|reverb|remix|remixed|cover|live|unplugged|version|""" +
            """108\s*times|108x|full|female|male|part\s*[12i]{1,2}|original|official|audio|video)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun extractCompositionKey(song: Song): String {
        val baseKey = resolveWork(song).comparisonKey
        if (baseKey.isBlank()) return ""
        val strippedVariants = COMPOSITION_VARIANT_STRIP_REGEX.replace(baseKey, " ")
        val normalized = normalizeDevotionalFamilyPhrase(strippedVariants)
        if (normalized.isBlank()) return baseKey
        DEVOTIONAL_FAMILY_BY_ALIAS[normalized]?.let { return it }
        DEVOTIONAL_FAMILY_PATTERNS.firstOrNull { (pattern, _) -> pattern.containsMatchIn(normalized) }?.second?.let { return it }
        val coreTokens = normalized.split(' ')
            .filter { it.isNotBlank() && it !in HONORIFIC_NOISE_WORDS }
        return if (coreTokens.isNotEmpty()) coreTokens.joinToString(" ") else normalized
    }

    fun canonicalCompositionTitleKey(song: Song): String = extractCompositionKey(song)

    /**
     * Detects when two tracks represent the same underlying song/chalisa/bhajan composition title
     * regardless of singer or uploader (e.g., "Hanuman Chalisa - Hariharan" vs "Shree Hanuman Chalisa - Gulshan Kumar"),
     * preventing Autoplay / Similar Songs from repeating the same title in a queue.
     */
    fun isSameCompositionTitle(a: Song, b: Song): Boolean {
        val kA = extractCompositionKey(a)
        val kB = extractCompositionKey(b)
        if (kA.isBlank() || kB.isBlank()) return false
        if (kA == kB) return true

        val cleanA = kA.split(' ').filter { it.length >= 2 && it !in HONORIFIC_NOISE_WORDS }.toSet()
        val cleanB = kB.split(' ').filter { it.length >= 2 && it !in HONORIFIC_NOISE_WORDS }.toSet()
        if (cleanA.isEmpty() || cleanB.isEmpty()) return false
        if (cleanA == cleanB) return true

        val overlap = cleanA.intersect(cleanB).size
        val maxSim = overlap.toDouble() / maxOf(cleanA.size, cleanB.size).toDouble()
        if (maxSim > 0.75) return true

        val tokensA = cleanA.filter { it.length >= 3 }.toSet()
        val tokensB = cleanB.filter { it.length >= 3 }.toSet()
        if (tokensA.size >= 2 && tokensB.size >= 2) {
            val smaller = minOf(tokensA.size, tokensB.size)
            val overlap3 = tokensA.intersect(tokensB).size
            if (overlap3 == smaller && smaller >= 2) return true
        }
        return false
    }

    /**
     * Selects the cleanest verified studio audio upload within a duplicate recording cluster
     * for recommendation surfaces. Returns null if no candidate passes verified studio audio policy.
     */
    fun selectBestVerifiedOriginalAudio(group: List<Song>): Song? {
        if (group.isEmpty()) return null
        val verified = group.filter { ReleaseAudioClassifier.classifyForGeneratedQueue(it).isVerifiedOriginalAudio }
        if (verified.isEmpty()) return null
        return verified.maxWithOrNull(
            compareBy<Song> { ReleaseAudioClassifier.classifyForGeneratedQueue(it).audioClass.qualityTier }
                .thenBy { ReleaseAudioClassifier.classifyForGeneratedQueue(it).confidence }
                .thenBy { it.durationSec > 0 }
                .thenBy { !it.album.isNullOrBlank() }
                .thenBy { it.hasSquareArtwork }
                .thenByDescending { it.id },
        )
    }

    private fun areVersionKindsCompatibleForRecordingMatch(a: VersionKind, b: VersionKind): Boolean {
        if (a == b) return true
        val unverifiedOrStudio = setOf(VersionKind.ORIGINAL_STUDIO, VersionKind.UNKNOWN, VersionKind.OFFICIAL_MUSIC_VIDEO)
        if (a in unverifiedOrStudio && b in unverifiedOrStudio) return true
        return false
    }

    private fun versionBucket(kind: VersionKind, extraTags: Set<String>): String = when (kind) {
        VersionKind.ORIGINAL_STUDIO -> "studio"
        VersionKind.UNKNOWN -> if (extraTags.isEmpty()) "studio" else extraTags.sorted().joinToString(",")
        VersionKind.OFFICIAL_MUSIC_VIDEO -> "official_video"
        VersionKind.LYRIC_VIDEO -> "lyric_video"
        VersionKind.VISUALIZER -> "visualizer"
        else -> kind.name.lowercase(Locale.ROOT)
    }
}
