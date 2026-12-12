package com.velvet.app.playback

import com.velvet.app.data.Song
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Pure Kotlin Song Identity & Deduplication Engine (Zero Android dependencies).
 * Provides high-precision "same song" detection across uploads, transliteration tolerance,
 * semantic version tag awareness, canonical grouping, and optimal representative picking.
 */
object SongIdentity {

    const val STRICT_THRESHOLD = 0.76
    const val LOOSE_THRESHOLD = 0.58

    private val VERSION_TAG_REGEX = Regex(
        """\b(remix|remixed|dj remix|club mix|slowed|reverb|lo-?fi|sped up|speed up|speedup|nightcore|""" +
            """acoustic|unplugged|live|cover|instrumental|karaoke|mashup|remastered|remaster|reprise|""" +
            """jhankar(?: beat)?|encore|female version|male version|sad version|sad)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val NOISE_BRACKETS_REGEX = Regex(
        """\((?:official|video|audio|lyric|lyrics|lyrical|hd|4k|8k|hq|full song|full video|video song|audio song|""" +
            """visualizer|original soundtrack|ost|film version|music video|full track|hook step|dance video|""" +
            """status|whatsapp|ringtone|t-series|zee music|sony music|yrf|tips|saregama|speed records|vevo|""" +
            """remastered|edit|version)[^)]*\)""",
        RegexOption.IGNORE_CASE,
    )

    private val NOISE_SQUARE_REGEX = Regex(
        """\[(?:official|video|audio|lyric|lyrics|lyrical|hd|4k|8k|hq|full song|full video|video song|audio song|""" +
            """visualizer|original soundtrack|ost|film version|music video|full track|hook step|dance video|""" +
            """status|whatsapp|ringtone|t-series|zee music|sony music|yrf|tips|saregama|speed records|vevo|""" +
            """remastered|edit|version)[^\]]*\]""",
        RegexOption.IGNORE_CASE,
    )

    private val NOISE_CURLY_REGEX = Regex(
        """\{(?:official|video|audio|lyric|lyrics|lyrical|hd|4k|8k|hq|full song|full video|video song|audio song|""" +
            """visualizer|original soundtrack|ost|film version|music video|full track|hook step|dance video|""" +
            """status|whatsapp|ringtone|t-series|zee music|sony music|yrf|tips|saregama|speed records|vevo|""" +
            """remastered|edit|version)[^}]*\}""",
        RegexOption.IGNORE_CASE,
    )

    private val MOVIE_REGEX = Regex(
        """(?:\(|\[|\b)(?:from\s+["']?([^)"']+)["']?|film:\s*([^)"'\]]+)|movie:\s*([^)"'\]]+))(?:\)|\]|\b)""",
        RegexOption.IGNORE_CASE,
    )

    private val DASH_SPLIT_REGEX = Regex("""\s+-\s+""")
    private val DASH_EM_SPLIT_REGEX = Regex("""\s+[–—-]\s+""")
    private val MOVIE_PAREN_END_REGEX = Regex("""\(([^)]+)\)$""")
    private val COMBINING_MARKS_REGEX = Regex("\\p{M}")
    private val NON_ALNUM_SPACE_REGEX = Regex("""[^\p{L}0-9\s]""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val ARTIST_SPLIT_REGEX = Regex(""",|&|/|\bfeat\.?\b|\bft\.?\b|\bwith\b|\band\b|\bx\b""", RegexOption.IGNORE_CASE)
    private val DIGIT_TOKEN_REGEX = Regex("""\b\d+\b""")
    private val UPLOAD_PHRASE_REGEXES = listOf(
        "official video", "official audio", "lyric video", "lyrical video", "audio song",
        "video song", "full video", "full audio", "full song", "lyrical song", "original track",
        "jukebox", "full track", "audio track", "video", "audio", "lyrical", "song", "t-series", "vevo",
    ).map { phrase -> Regex("""\b$phrase\b""", RegexOption.IGNORE_CASE) }
    private val VARIANT_REMIX_REGEX = Regex("""\b(?:remix|remixed|dj|club mix|mashup|megamix|jukebox|nonstop|non-stop|8d|bass boosted)\b""")
    private val VARIANT_LIVE_REGEX = Regex("""\b(?:live|unplugged|concert|acoustic session)\b""")
    private val VARIANT_COVER_REGEX = Regex("""\b(?:cover|female cover|male cover|guitar cover|piano cover|karaoke|instrumental)\b""")
    private val VARIANT_SHORT_REGEX = Regex("""\b(?:status|whatsapp status|ringtone|shorts|#shorts)\b""")
    private val VIBE_ROMANTIC_REGEX = Regex("""\b(?:romantic|love|ishq|pyar|pyaar|mohabbat|dil|heart)\b""")
    private val VIBE_SAD_REGEX = Regex("""\b(?:sad|broken|bewafa|dard|tanha|alone|cry|tears|judai)\b""")
    private val VIBE_LOFI_REGEX = Regex("""\b(?:lofi|lo-fi|slowed|reverb|study|sleep|rain)\b""")
    private val VIBE_PARTY_REGEX = Regex("""\b(?:party|club|dance|dj|remix|mashup|bhangra|item)\b""")
    private val VIBE_WORKOUT_REGEX = Regex("""\b(?:workout|gym|fitness|pump|power|training|bass boosted|phonk)\b""")
    private val VIBE_DEVOTIONAL_REGEX = Regex("""\b(?:bhajan|aarti|arti|chalisa|mantra|stotra|stotram|kirtan|devotional|hanuman|shiv|krishna|ram|gayatri|mata)\b""")
    private val VIBE_RAP_REGEX = Regex("""\b(?:rap|hip hop|hip-hop|hiphop|drill|trap|diss|freestyle|cypher|mc )\b""")
    private val VIBE_RETRO_REGEX = Regex("""\b(?:90s|80s|70s|retro|classic|evergreen|old is gold|golden era|vintage)\b""")
    private val VIBE_CHILL_REGEX = Regex("""\b(?:chill|vibe|acoustic|unplugged|breeze|late night|midnight)\b""")
    private val VIBE_INSTRUMENTAL_REGEX = Regex("""\b(?:instrumental|karaoke|piano|flute|guitar|violin|theme|bgm|ost)\b""")
    private val LANG_PUNJABI_REGEX = Regex("""\b(?:punjabi|sidhu moose wala|diljit|karan aujla|ap dhillon|gurdas|ammy virk|jass manak|speed records|white hill)\b""")
    private val LANG_BHOJPURI_REGEX = Regex("""\b(?:bhojpuri|pawan singh|khesari|nirahua|manoj tiwari|akanksha|shilpi raj)\b""")
    private val LANG_SOUTH_REGEX = Regex("""\b(?:tamil|telugu|malayalam|kannada|kollywood|tollywood|anirudh|ar rahman|sid sriram|thaman|dsp)\b""")
    private val LANG_HINDI_REGEX = Regex("""\b(?:hindi|bollywood|arijit|shreya ghoshal|sonu nigam|kishore kumar|lata mangeshkar|udit narayan|alka yagnik|kumar sanu|jubin|atif|darshan|pritam|vishal|t-series|zee music|yrf|saregama)\b""")
    private val LANG_ENGLISH_REGEX = Regex("""\b(?:the|you|my|love|night|dream|baby|tonight|taylor swift|weeknd|drake|ed sheeran|billie|coldplay|eminem)\b""")

    private val FEAT_REGEX = Regex(
        """(?:\(|\[|\b)(?:feat\.?|ft\.?|featuring|with)\s+([^)"'\]]+)(?:\)|\]|\b)""",
        RegexOption.IGNORE_CASE,
    )

    val RECORD_LABELS = setOf(
        "t-series", "tseries", "zee music company", "zee music", "sony music india", "sony music",
        "yrf", "tips official", "tips", "speed records", "saregama music", "saregama", "shemaroo",
        "venus", "eros now", "desimusicfactory", "desi music factory", "white hill music", "times music",
    )

    data class ParsedTitle(
        val cleanTitle: String,
        val comparisonKey: String,
        val movie: String?,
        val extraArtists: Set<String>,
        val versionTags: Set<String>,
    )

    /**
     * Normalizes a song title:
     * - Detects and preserves semantic version tags (remix, acoustic, live, etc.)
     * - Extracts movie / album segment
     * - Extracts featured artist credits
     * - Strips upload noise (Official Video, HD, Jukebox, VEVO, etc.)
     * - Creates a phonetic / transliteration-tolerant comparison key for Hindi Latin script & Devanagari
     */
    fun normalizeTitle(raw: String): ParsedTitle {
        var text = raw.trim()

        // 1. Extract semantic version tags BEFORE noise stripping
        val versionTags = mutableSetOf<String>()
        VERSION_TAG_REGEX.findAll(text).forEach { m ->
            val tag = m.value.lowercase(Locale.ROOT)
            val canonicalTag = when {
                tag.contains("remix") || tag.contains("club mix") -> "remix"
                tag.contains("slowed") -> "slowed"
                tag.contains("reverb") -> "reverb"
                tag.contains("lofi") || tag.contains("lo-fi") -> "lofi"
                tag.contains("sped") || tag.contains("speed") || tag.contains("nightcore") -> "sped up"
                tag.contains("acoustic") -> "acoustic"
                tag.contains("unplugged") -> "unplugged"
                tag.contains("live") -> "live"
                tag.contains("cover") -> "cover"
                tag.contains("instrumental") -> "instrumental"
                tag.contains("karaoke") -> "karaoke"
                tag.contains("mashup") -> "mashup"
                tag.contains("remaster") -> "remastered"
                tag.contains("reprise") -> "reprise"
                tag.contains("jhankar") -> "jhankar"
                tag.contains("encore") -> "encore"
                tag.contains("female") -> "female version"
                tag.contains("male") -> "male version"
                tag.contains("sad") -> "sad version"
                else -> tag
            }
            versionTags.add(canonicalTag)
        }

        // 2. Extract Movie / Film segment
        var movie: String? = null
        val movieMatch = MOVIE_REGEX.find(text)
        if (movieMatch != null) {
            movie = (movieMatch.groupValues[1].ifEmpty { movieMatch.groupValues[2] }.ifEmpty { movieMatch.groupValues[3] }).trim()
            text = text.replace(movieMatch.value, " ")
        }

        // 3. Extract featured / with credits
        val extraArtists = mutableSetOf<String>()
        val featMatch = FEAT_REGEX.find(text)
        if (featMatch != null) {
            val artistsRaw = featMatch.groupValues[1]
            extraArtists.addAll(normalizeArtists(artistsRaw))
            text = text.replace(featMatch.value, " ")
        }

        // 4. Pipe segments: "Title | Movie | Artist"
        val pipeParts = text.split("|")
        if (pipeParts.size > 1) {
            text = pipeParts[0].trim()
            for (i in 1 until pipeParts.size) {
                val seg = pipeParts[i].trim()
                if (seg.isBlank()) continue
                val segLow = seg.lowercase(Locale.ROOT)
                if (RECORD_LABELS.any { segLow.contains(it) } || segLow.contains("jukebox")) continue
                if (movie == null && !segLow.contains("song") && !segLow.contains("video") && !segLow.contains("audio")) {
                    movie = seg
                } else {
                    extraArtists.add(segLow)
                }
            }
        }

        // 5. Dash segments: "Title - Movie" or "Title - Audio/Video/Lyrical"
        val dashParts = text.split(DASH_SPLIT_REGEX)
        if (dashParts.size > 1) {
            text = dashParts[0].trim()
            for (i in 1 until dashParts.size) {
                val seg = dashParts[i].trim()
                val segLow = seg.lowercase(Locale.ROOT)
                if (segLow.contains("audio") || segLow.contains("video") || segLow.contains("lyrical") || segLow.contains("track") || segLow.contains("song")) {
                    continue // pure upload label noise
                }
                if (!VERSION_TAG_REGEX.containsMatchIn(seg)) {
                    if (movie == null) movie = seg
                    else extraArtists.add(segLow)
                }
            }
        }

        // 6. Parenthesized movie/film at end: "Title (Movie)"
        val movieParen = MOVIE_PAREN_END_REGEX.find(text)
        if (movie == null && movieParen != null) {
            val pot = movieParen.groupValues[1].trim()
            val potLow = pot.lowercase(Locale.ROOT)
            if (!potLow.contains("video") && !potLow.contains("audio") && !potLow.contains("version") && !VERSION_TAG_REGEX.containsMatchIn(pot)) {
                movie = pot
                text = text.replace(movieParen.value, " ")
            }
        }

        // 7. Strip noise brackets
        text = NOISE_BRACKETS_REGEX.replace(text, " ")
        text = NOISE_SQUARE_REGEX.replace(text, " ")
        text = NOISE_CURLY_REGEX.replace(text, " ")

        // 8. Transliterate Devanagari FIRST before stripping marks
        val transliterated = transliterateDevanagariToLatin(text)

        // 9. Strip upload phrases
        var lower = transliterated.lowercase(Locale.ROOT)
        for (phraseRegex in UPLOAD_PHRASE_REGEXES) {
            lower = phraseRegex.replace(lower, " ")
        }

        val nfkd = Normalizer.normalize(lower, Normalizer.Form.NFKD)
        val stripped = COMBINING_MARKS_REGEX.replace(nfkd, "")
        val cleanLetters = NON_ALNUM_SPACE_REGEX.replace(stripped, " ").replace(WHITESPACE_REGEX, " ").trim()

        val comparisonKey = collapseHindiLatinVariants(cleanLetters)

        return ParsedTitle(
            cleanTitle = cleanLetters,
            comparisonKey = comparisonKey,
            movie = movie?.trim()?.takeIf { it.isNotBlank() },
            extraArtists = extraArtists,
            versionTags = versionTags,
        )
    }

    /**
     * Splits artist credits on standard separators, casefolds, strips channel/topic noise,
     * and filters out unknown/empty values. Returns a Set of normalized artist names.
     */
    fun normalizeArtists(raw: String): Set<String> {
        if (raw.isBlank()) return emptySet()
        val tokens = raw.split(ARTIST_SPLIT_REGEX)
        val result = mutableSetOf<String>()
        val ignored = setOf("various artists", "various", "unknown", "null", "va", "unknown artist", "artist") + RECORD_LABELS

        for (token in tokens) {
            val transliterated = transliterateDevanagariToLatin(token)
            val nfkd = Normalizer.normalize(transliterated.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            val stripped = COMBINING_MARKS_REGEX.replace(nfkd, "")
            var clean = stripped
                .replace(" - topic", "")
                .replace("- topic", "")
                .replace("vevo", "")
                .replace("official", "")
                .replace("records", "")
                .replace("music", "")
                .replace(NON_ALNUM_SPACE_REGEX, " ")
                .replace(WHITESPACE_REGEX, " ")
                .trim()

            // Transliterate Devanagari artist names to Latin for consistent matching
            clean = collapseHindiLatinVariants(clean)

            if (clean.isNotBlank() && clean !in ignored) {
                result.add(clean)
            }
        }
        return result
    }

    /**
     * Calculates the "same song" probability score in [0.0, 1.0] between two tracks.
     */
    fun sameSong(a: Song, b: Song): Double {
        // 1. Identical Video ID => 1.0
        if (a.id.isNotBlank() && a.id == b.id) return 1.0

        val parsedA = normalizeTitle(a.title)
        val parsedB = normalizeTitle(b.title)

        // 2. Semantic Version Tags
        val isMaleA = parsedA.versionTags.contains("male version")
        val isFemaleA = parsedA.versionTags.contains("female version")
        val isMaleB = parsedB.versionTags.contains("male version")
        val isFemaleB = parsedB.versionTags.contains("female version")
        if ((isMaleA && isFemaleB) || (isFemaleA && isMaleB)) return 0.0

        val nonGenderA = parsedA.versionTags.filter { it != "male version" && it != "female version" }.toSet()
        val nonGenderB = parsedB.versionTags.filter { it != "male version" && it != "female version" }.toSet()
        if (nonGenderA != nonGenderB) {
            return 0.0
        }

        // Distinct numbers in title (e.g. Track 1 vs Track 2, Part 1 vs Part 2)
        val numsA = DIGIT_TOKEN_REGEX.findAll(parsedA.cleanTitle).map { it.value }.joinToString(" ")
        val numsB = DIGIT_TOKEN_REGEX.findAll(parsedB.cleanTitle).map { it.value }.joinToString(" ")
        if (numsA.isNotEmpty() && numsB.isNotEmpty() && numsA != numsB) return 0.0

        // 3. Duration Closeness Check
        val dA = a.durationSec
        val dB = b.durationSec
        val durationScore: Double
        if (dA > 0 && dB > 0) {
            val diff = abs(dA - dB)
            durationScore = when {
                diff <= 4 -> 1.0
                diff <= 10 -> 0.82
                diff <= 15 -> 0.45
                else -> {
                    // Over 15s difference: cannot be same song unless comparison titles are identical
                    if (parsedA.comparisonKey != parsedB.comparisonKey) {
                        return 0.0
                    }
                    0.20
                }
            }
        } else {
            durationScore = 0.75 // Duration unknown on one or both sides
        }

        // 4. Title Similarity (Token-set ratio + Normalized Levenshtein)
        val titleScore = computeTitleSimilarity(parsedA.comparisonKey, parsedB.comparisonKey)
        if (titleScore < 0.45) {
            return 0.0 // Insufficient title correlation
        }

        // 5. Artist Overlap Check
        val artistsA = normalizeArtists(a.artist) + parsedA.extraArtists
        val artistsB = normalizeArtists(b.artist) + parsedB.extraArtists

        val artistScore: Double
        if (artistsA.isNotEmpty() && artistsB.isNotEmpty()) {
            var inter = 0
            for (art in artistsA) {
                for (brt in artistsB) {
                    if (art == brt || art.contains(brt) || brt.contains(art)) {
                        inter++
                        break
                    }
                }
            }
            val union = artistsA.size + artistsB.size - inter
            val jaccard = if (union > 0) inter.toDouble() / union.toDouble() else 0.0
            artistScore = if (inter > 0) {
                max(jaccard, 0.75)
            } else if (titleScore >= 0.95 && durationScore >= 0.95) {
                0.20
            } else {
                0.0
            }
        } else {
            // One or both sides missing reliable artist (channel name / Various Artists)
            artistScore = if (titleScore >= 0.85 && durationScore >= 0.8) 0.80 else 0.50
        }

        // 6. Movie / Album Bonus or Penalty
        var movieBonus = 0.0
        val movieA = parsedA.movie ?: a.album
        val movieB = parsedB.movie ?: b.album
        if (movieA != null && movieB != null) {
            val ma = normalizePrimaryText(movieA)
            val mb = normalizePrimaryText(movieB)
            if (ma == mb || ma.contains(mb) || mb.contains(ma)) {
                movieBonus = 0.10
            } else if (titleScore < 0.90) {
                // Different movies with non-identical titles
                movieBonus = -0.15
            }
        }

        // 7. Weighted Composite Score
        val composite = (0.55 * titleScore) + (0.25 * artistScore) + (0.20 * durationScore) + movieBonus
        return composite.coerceIn(0.0, 1.0)
    }

    fun isStrictMatch(a: Song, b: Song): Boolean = sameSong(a, b) >= STRICT_THRESHOLD

    fun isLooseMatch(a: Song, b: Song): Boolean = sameSong(a, b) >= LOOSE_THRESHOLD

    /**
     * Clusters tracks into duplicate groups using union-find with hash-bucket pre-filtering.
     * Returns a map of songId -> canonicalGroupId.
     */
    fun canonicalGroupId(songs: List<Song>): Map<String, String> {
        if (songs.isEmpty()) return emptyMap()
        val n = songs.size
        val parent = IntArray(n) { it }

        fun find(i: Int): Int {
            var root = i
            while (root != parent[root]) root = parent[root]
            var curr = i
            while (curr != root) {
                val nxt = parent[curr]
                parent[curr] = root
                curr = nxt
            }
            return root
        }

        fun union(i: Int, j: Int) {
            val rootI = find(i)
            val rootJ = find(j)
            if (rootI != rootJ) parent[rootI] = rootJ
        }

        // Bucket by first token + duration band (20s) to avoid O(n^2) over entire catalog
        val buckets = mutableMapOf<String, MutableList<Int>>()
        for (i in 0 until n) {
            val s = songs[i]
            val parsed = normalizeTitle(s.title)
            val firstToken = parsed.comparisonKey.split(" ").firstOrNull() ?: ""
            val durBand = if (s.durationSec > 0) (s.durationSec / 20).toInt() else -1
            val key = "$firstToken|$durBand"
            buckets.getOrPut(key) { mutableListOf() }.add(i)
            if (durBand > 0) {
                // Also add to adjacent duration bands
                buckets.getOrPut("$firstToken|${durBand - 1}") { mutableListOf() }.add(i)
                buckets.getOrPut("$firstToken|${durBand + 1}") { mutableListOf() }.add(i)
            }
        }

        val checkedPairs = mutableSetOf<Long>()
        for (bucket in buckets.values) {
            val size = bucket.size
            for (i in 0 until size) {
                for (j in i + 1 until size) {
                    val idxA = bucket[i]
                    val idxB = bucket[j]
                    val pairKey = (idxA.toLong() shl 32) or (idxB.toLong() and 0xFFFFFFFFL)
                    if (checkedPairs.add(pairKey)) {
                        if (isStrictMatch(songs[idxA], songs[idxB])) {
                            union(idxA, idxB)
                        }
                    }
                }
            }
        }

        val result = mutableMapOf<String, String>()
        for (i in 0 until n) {
            val leader = songs[find(i)]
            val leaderParsed = normalizeTitle(leader.title)
            val groupId = "group:${leaderParsed.comparisonKey}|${leader.artist.lowercase(Locale.ROOT).take(15)}"
            result[songs[i].id] = groupId
        }
        return result
    }

    /**
     * Computes the canonical group ID for a single song based on its normalized comparison key and artist.
     */
    fun canonicalGroupId(song: Song): String {
        val parsed = normalizeTitle(song.title)
        return "group:${parsed.comparisonKey}|${song.artist.lowercase(Locale.ROOT).take(15)}"
    }

    enum class AudioClassification(val tier: Int) {
        ORIGINAL_TOPIC_AUDIO(600),
        RECORD_LABEL_STUDIO_AUDIO(500),
        OFFICIAL_MUSIC_VIDEO(200),
        LYRICAL_VIDEO(100),
        FILM_DIALOGUE_VERSION(50),
        ENHANCED_REUPLOAD(40),
        REMIX_OR_ALTERNATE_VERSION(30),
        COVER_OR_UGC(20),
        UNKNOWN(10);

        val isOriginalStudioAudio: Boolean
            get() = this == ORIGINAL_TOPIC_AUDIO || this == RECORD_LABEL_STUDIO_AUDIO
    }

    fun classifySong(song: Song): AudioClassification {
        val titleLow = song.title.lowercase(Locale.ROOT)
        val artistLow = song.artist.lowercase(Locale.ROOT)

        // Check for Dialogue / Scene uploads
        if (titleLow.contains("dialogue") || titleLow.contains("scene") || titleLow.contains("film scene") || titleLow.contains("movie clip")) {
            return AudioClassification.FILM_DIALOGUE_VERSION
        }

        // Check for Lyrics / Lyrical videos
        if (titleLow.contains("lyric video") || titleLow.contains("lyrical video") || titleLow.contains("lyrics video") || titleLow.contains("full lyrics") || titleLow.contains("lyrical song")) {
            return AudioClassification.LYRICAL_VIDEO
        }

        // Check for Enhanced Re-uploads (4K, 8K, 60fps AI upscaled re-uploads)
        if (titleLow.contains("4k 60fps") || titleLow.contains("8k ultra") || titleLow.contains("ai enhanced") || (titleLow.contains("4k") && titleLow.contains("remastered video"))) {
            return AudioClassification.ENHANCED_REUPLOAD
        }

        // Check for Remix / Slowed / Reverb / Sped Up / Nightcore
        if (VERSION_TAG_REGEX.containsMatchIn(titleLow)) {
            val hasRemixOrAltered = listOf("remix", "slowed", "reverb", "lofi", "lo-fi", "sped up", "nightcore", "mashup").any { titleLow.contains(it) }
            if (hasRemixOrAltered) {
                return AudioClassification.REMIX_OR_ALTERNATE_VERSION
            }
        }

        // Check for Covers / Fan Edits
        if (titleLow.contains("cover by") || titleLow.contains("acoustic cover") || titleLow.contains("guitar cover") || titleLow.contains("fan edit")) {
            return AudioClassification.COVER_OR_UGC
        }

        // Check for Original Topic Audio (Topic, preferredMusicSource)
        if (song.preferredMusicSource || artistLow.endsWith("- topic") || artistLow.endsWith(" - topic")) {
            return AudioClassification.ORIGINAL_TOPIC_AUDIO
        }

        // Official Record Label Studio Audio
        if (titleLow.contains("official audio") || titleLow.contains("original audio") || titleLow.contains("original soundtrack") || titleLow.contains("audio song") || titleLow.contains("full audio")) {
            return AudioClassification.RECORD_LABEL_STUDIO_AUDIO
        }

        // Official Music Video
        if (titleLow.contains("official music video") || titleLow.contains("official video") || titleLow.contains("music video")) {
            return AudioClassification.OFFICIAL_MUSIC_VIDEO
        }

        // If channel is a known record label and not marked as video, treat as studio audio candidate
        if (RECORD_LABELS.any { artistLow.contains(it) } && !titleLow.contains("video")) {
            return AudioClassification.RECORD_LABEL_STUDIO_AUDIO
        }

        return AudioClassification.UNKNOWN
    }

    /**
     * Selects the highest-quality representative upload inside a duplicate group:
     * 1. If user already played or liked a member, keep that videoId so history stays consistent.
     * 2. Official studio audio (Topic audio / preferredMusicSource / official audio) > Official video (OMV) > UGC/Lyrical.
     * 3. Metadata completeness and duration reliability.
     */
    fun selectRepresentative(group: List<Song>, playedOrLikedIds: Set<String> = emptySet()): Song {
        if (group.size == 1) return group.first()

        // 1. Prioritize already played or liked track
        val existing = group.firstOrNull { it.id in playedOrLikedIds }
        if (existing != null) return existing

        // 2. Score by upload quality tier
        return group.maxWithOrNull(
            compareBy<Song> { classifySong(it).tier }
                .thenBy { it.durationSec > 0 }
                .thenBy { it.album != null }
                .thenBy { it.artistUrl != null }
                .thenByDescending { it.id }, // Stable deterministic tie-breaker
        ) ?: group.first()
    }

    // --- Internal Helpers ---

    private fun normalizePrimaryText(text: String): String {
        val nfkd = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        val stripped = nfkd.replace(Regex("\\p{M}"), "")
        return stripped.replace(Regex("""[^\p{L}0-9\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
    }

    private fun computeTitleSimilarity(s1: String, s2: String): Double {
        if (s1 == s2) return 1.0
        val tokensA = s1.split(" ").filter { it.isNotBlank() }.toSet()
        val tokensB = s2.split(" ").filter { it.isNotBlank() }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0.0

        val common = tokensA.intersect(tokensB)
        val isSubset = common.size == minOf(tokensA.size, tokensB.size)
        val tokenRatio = (2.0 * common.size) / (tokensA.size + tokensB.size)
        val effectiveTokenRatio = if (isSubset && common.isNotEmpty()) maxOf(tokenRatio, 0.90) else tokenRatio
        if (tokensA == tokensB) return 1.0

        val maxLen = max(s1.length, s2.length)
        val levSim = if (maxLen == 0) 1.0 else 1.0 - (levenshtein(s1, s2).toDouble() / maxLen)

        return (0.60 * effectiveTokenRatio) + (0.40 * levSim)
    }

    private fun levenshtein(s1: String, s2: String): Int {
        val dp = IntArray(s2.length + 1) { it }
        for (i in 1..s1.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..s2.length) {
                val temp = dp[j]
                dp[j] = if (s1[i - 1] == s2[j - 1]) prev else minOf(prev, dp[j], dp[j - 1]) + 1
                prev = temp
            }
        }
        return dp[s2.length]
    }

    /**
     * Collapses transliteration variants for Hindi in Latin script:
     * aa->a, ee->i, oo->u, v->w, ph->f, double letters -> single letter.
     */
    fun collapseHindiLatinVariants(raw: String): String {
        var s = raw.lowercase(Locale.ROOT)
        s = s.replace("aa", "a")
        s = s.replace("ee", "i")
        s = s.replace("oo", "u")
        s = s.replace("v", "w")
        s = s.replace("ph", "f")
        s = s.replace("kh", "k")
        s = s.replace("gh", "g")
        s = s.replace("jh", "j")
        s = s.replace("dh", "d")
        s = s.replace("bh", "b")
        s = s.replace("sh", "s")
        s = s.replace("toh", "to")
        s = s.replace("yeh", "ye")
        s = s.replace("woh", "wo")

        // Collapse duplicate consecutive characters (e.g. "sanamm" -> "sanam", "gustakhiyaan" -> "gustakhiyan")
        val sb = StringBuilder()
        var lastChar = ' '
        for (ch in s) {
            if (ch != lastChar || !ch.isLetter()) {
                sb.append(ch)
                lastChar = ch
            }
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    /**
     * Fast, lightweight Devanagari to Latin phonetic transliterator.
     */
    fun transliterateDevanagariToLatin(text: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when (c) {
                'अ' -> sb.append("a")
                'आ' -> sb.append("aa")
                'इ' -> sb.append("i")
                'ई' -> sb.append("ee")
                'उ' -> sb.append("u")
                'ऊ' -> sb.append("oo")
                'ऋ' -> sb.append("ri")
                'ए' -> sb.append("e")
                'ऐ' -> sb.append("ai")
                'ओ' -> sb.append("o")
                'औ' -> sb.append("au")
                'ं', 'ँ' -> sb.append("n")
                'ः' -> sb.append("h")
                'ा' -> sb.append("a")
                'ि' -> sb.append("i")
                'ी' -> sb.append("i")
                'ु' -> sb.append("u")
                'ू' -> sb.append("u")
                'ृ' -> sb.append("ri")
                'े' -> sb.append("e")
                'ै' -> sb.append("ai")
                'ो' -> sb.append("o")
                'ौ' -> sb.append("au")
                '्' -> { /* virama: suppresses inherent vowel */ }
                'क' -> sb.append("k")
                'ख' -> sb.append("kh")
                'ग' -> sb.append("g")
                'घ' -> sb.append("gh")
                'च' -> sb.append("ch")
                'छ' -> sb.append("chh")
                'ज' -> sb.append("j")
                'झ' -> sb.append("jh")
                'ट', 'त' -> sb.append("t")
                'ठ', 'थ' -> sb.append("th")
                'ड', 'द' -> sb.append("d")
                'ढ', 'ध' -> sb.append("dh")
                'ण', 'न' -> sb.append("n")
                'प' -> sb.append("p")
                'फ' -> sb.append("ph")
                'ब' -> sb.append("b")
                'भ' -> sb.append("bh")
                'म' -> sb.append("m")
                'य' -> sb.append("y")
                'र' -> sb.append("r")
                'ल' -> sb.append("l")
                'व' -> sb.append("v")
                'श', 'ष', 'स' -> sb.append("s")
                'ह' -> sb.append("h")
                '\u093C' -> { /* nukta: ignore */ }
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    // ==================== Part 1: Canonical Track Profile & Anti-Duplicate Engine ====================

    enum class TrackVariantType {
        SLOWED_REVERB,
        REMIX,
        LIVE,
        COVER,
        SHORT,
        LONG_MIX,
        STUDIO,
    }

    enum class TrackVibeTag {
        ROMANTIC,
        SAD,
        LOFI,
        PARTY,
        WORKOUT,
        DEVOTIONAL,
        RAP_HIPHOP,
        RETRO,
        CHILL,
        INSTRUMENTAL,
    }

    enum class TrackLanguageHint {
        HINDI,
        PUNJABI,
        ENGLISH,
        BHOJPURI,
        SOUTH,
        UNKNOWN,
    }

    enum class TrackDurationBucket {
        SHORT,
        STANDARD,
        LONG,
    }

    data class NormalizedArtistResult(
        val primaryArtist: String,
        val allArtists: List<String>,
        val isLabelChannel: Boolean,
    )

    data class TrackProfile(
        val canonicalKey: String,
        val normalizedTitle: String,
        val comparisonKey: String,
        val primaryArtist: String,
        val featuredArtists: Set<String>,
        val variantType: TrackVariantType,
        val vibeTags: Set<TrackVibeTag>,
        val languageHint: TrackLanguageHint,
        val durationBucket: TrackDurationBucket,
    )

    private val PROFILE_NOISE_HINT_REGEX = Regex(
        """\b(?:official|video|audio|lyric|lyrics|lyrical|hd|4k|8k|hq|full song|full video|""" +
            """status|whatsapp|ringtone|t-series|zee music|sony music|yrf|tips|saregama|speed records|vevo)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Resolves clean performing artists, stripping Topic/VEVO/record-label noise and extracting
     * performing artist credits from `"Artist - Song"` or `"Song - Artist"` label titles.
     */
    fun normalizeArtistProfile(
        rawArtist: String,
        rawTitle: String = "",
        rawUploader: String? = null,
    ): NormalizedArtistResult {
        val artistRawLow = rawArtist.lowercase(Locale.ROOT).trim()
        val uploaderLow = rawUploader.orEmpty().lowercase(Locale.ROOT).trim()
        val isLabel = RECORD_LABELS.any { label ->
            artistRawLow.contains(label) || uploaderLow.contains(label)
        }

        val fromTitleDash = if (isLabel || artistRawLow.isBlank()) {
            extractArtistCandidatesFromTitle(rawTitle)
        } else {
            emptyList()
        }
        val fromArtistField = if (isLabel && (fromTitleDash.isNotEmpty() || RECORD_LABELS.any { artistRawLow == it || artistRawLow.contains(it) })) {
            emptyList()
        } else {
            normalizeArtists(rawArtist).toList()
        }
        val combined = (fromArtistField + fromTitleDash + normalizeTitle(rawTitle).extraArtists)
            .map { it.trim() }
            .filter { it.isNotBlank() && it !in RECORD_LABELS }
            .distinct()

        return NormalizedArtistResult(
            primaryArtist = combined.firstOrNull().orEmpty(),
            allArtists = combined,
            isLabelChannel = isLabel,
        )
    }

    private fun extractArtistCandidatesFromTitle(rawTitle: String): List<String> {
        val pipeClean = rawTitle.split("|").firstOrNull().orEmpty().trim()
        val dashSegments = pipeClean.split(DASH_EM_SPLIT_REGEX).map { it.trim() }.filter { it.isNotBlank() }
        if (dashSegments.size < 2) return emptyList()
        val firstSeg = dashSegments[0]
        val secondSeg = dashSegments[1]
        val firstLow = firstSeg.lowercase(Locale.ROOT)
        val secondLow = secondSeg.lowercase(Locale.ROOT)
        // Prefer the segment that is not pure promotional/video noise and not obviously the label name.
        val candidates = mutableListOf<String>()
        if (!PROFILE_NOISE_HINT_REGEX.containsMatchIn(secondLow) && RECORD_LABELS.none { secondLow.contains(it) }) {
            candidates.addAll(normalizeArtists(secondSeg))
        }
        if (candidates.isEmpty() && !PROFILE_NOISE_HINT_REGEX.containsMatchIn(firstLow) && RECORD_LABELS.none { firstLow.contains(it) }) {
            candidates.addAll(normalizeArtists(firstSeg))
        }
        return candidates
    }

    /**
     * Extracts variant type, vibe tags, language hint, duration bucket, and canonical key
     * BEFORE promotional noise stripping discards discriminating signals.
     */
    fun extractTrackProfile(song: Song): TrackProfile {
        val rawTitle = song.title
        val rawArtist = song.artist
        val rawUploader = song.rawUploaderName.orEmpty()
        val combinedRaw = "$rawTitle $rawArtist $rawUploader ${song.releaseDescriptionHint.orEmpty()}".lowercase(Locale.ROOT)
        val duration = song.durationSec

        val variantType = detectVariantType(rawTitle.lowercase(Locale.ROOT), duration)
        val vibeTags = detectVibeTags(combinedRaw)
        val languageHint = detectLanguageHint(rawTitle, rawArtist, rawUploader, combinedRaw)
        val durationBucket = when {
            duration in 1L..74L -> TrackDurationBucket.SHORT
            duration > 420L -> TrackDurationBucket.LONG
            else -> TrackDurationBucket.STANDARD
        }

        val parsed = normalizeTitle(rawTitle)
        val artistProfile = normalizeArtistProfile(rawArtist, rawTitle, rawUploader.takeIf { it.isNotBlank() })
        val titleKey = parsed.comparisonKey.ifBlank { normalizePrimaryText(rawTitle) }
        val artistKey = artistProfile.primaryArtist.ifBlank { "unknown" }
        val canonicalKey = "$titleKey::$artistKey"

        return TrackProfile(
            canonicalKey = canonicalKey,
            normalizedTitle = parsed.cleanTitle,
            comparisonKey = titleKey,
            primaryArtist = artistProfile.primaryArtist,
            featuredArtists = parsed.extraArtists,
            variantType = variantType,
            vibeTags = vibeTags,
            languageHint = languageHint,
            durationBucket = durationBucket,
        )
    }

    private fun detectVariantType(titleLow: String, durationSec: Long): TrackVariantType = when {
        listOf("slowed", "reverb", "lofi slowed", "sped up", "speed up", "speedup", "nightcore").any {
            titleLow.contains(it)
        } -> TrackVariantType.SLOWED_REVERB

        VARIANT_REMIX_REGEX.containsMatchIn(titleLow) -> TrackVariantType.REMIX

        VARIANT_LIVE_REGEX.containsMatchIn(titleLow) -> TrackVariantType.LIVE

        VARIANT_COVER_REGEX.containsMatchIn(titleLow) -> TrackVariantType.COVER

        (durationSec in 1L..74L) || VARIANT_SHORT_REGEX.containsMatchIn(titleLow) -> TrackVariantType.SHORT

        durationSec > 480L -> TrackVariantType.LONG_MIX

        else -> TrackVariantType.STUDIO
    }

    private fun detectVibeTags(combinedRaw: String): Set<TrackVibeTag> = buildSet {
        if (VIBE_ROMANTIC_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.ROMANTIC)
        if (VIBE_SAD_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.SAD)
        if (VIBE_LOFI_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.LOFI)
        if (VIBE_PARTY_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.PARTY)
        if (VIBE_WORKOUT_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.WORKOUT)
        if (VIBE_DEVOTIONAL_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.DEVOTIONAL)
        if (VIBE_RAP_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.RAP_HIPHOP)
        if (VIBE_RETRO_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.RETRO)
        if (VIBE_CHILL_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.CHILL)
        if (VIBE_INSTRUMENTAL_REGEX.containsMatchIn(combinedRaw)) add(TrackVibeTag.INSTRUMENTAL)
    }

    private fun detectLanguageHint(
        rawTitle: String,
        rawArtist: String,
        rawUploader: String,
        combinedRaw: String,
    ): TrackLanguageHint {
        val full = "$rawTitle $rawArtist $rawUploader"
        if (full.any { it in '\u0A00'..'\u0A7F' } ||
            LANG_PUNJABI_REGEX.containsMatchIn(combinedRaw)
        ) {
            return TrackLanguageHint.PUNJABI
        }
        if (LANG_BHOJPURI_REGEX.containsMatchIn(combinedRaw)) {
            return TrackLanguageHint.BHOJPURI
        }
        if (LANG_SOUTH_REGEX.containsMatchIn(combinedRaw) ||
            full.any { it in '\u0B80'..'\u0CFF' || it in '\u0D00'..'\u0D7F' }
        ) {
            return TrackLanguageHint.SOUTH
        }
        if (full.any { it in '\u0900'..'\u097F' } ||
            LANG_HINDI_REGEX.containsMatchIn(combinedRaw)
        ) {
            return TrackLanguageHint.HINDI
        }
        val asciiRatio = if (rawTitle.isEmpty()) 0.0 else rawTitle.count { it.code < 128 }.toDouble() / rawTitle.length
        if (asciiRatio > 0.90 && LANG_ENGLISH_REGEX.containsMatchIn(combinedRaw)) {
            return TrackLanguageHint.ENGLISH
        }
        return TrackLanguageHint.UNKNOWN
    }

    /** Canonical fingerprint (`normalizedTitle::primaryNormalizedArtist`). */
    fun canonicalKeyOf(song: Song): String = extractTrackProfile(song).canonicalKey

    /**
     * Canonical duplicate detection combining videoId, `canonicalKey`, normalized token similarity (>= 0.80),
     * and title substring containment + artist token overlap.
     */
    fun isSameSong(a: Song, b: Song, ignoreVariantMismatch: Boolean = false): Boolean {
        if (a.id.isNotBlank() && a.id == b.id) return true
        val pA = extractTrackProfile(a)
        val pB = extractTrackProfile(b)
        val tagsA = normalizeTitle(a.title).versionTags
        val tagsB = normalizeTitle(b.title).versionTags
        if (!ignoreVariantMismatch && (pA.variantType != pB.variantType || tagsA != tagsB)) return false
        if (pA.comparisonKey.isNotBlank() && pA.comparisonKey == pB.comparisonKey &&
            (pA.primaryArtist == pB.primaryArtist || pA.primaryArtist.isBlank() || pB.primaryArtist.isBlank())
        ) {
            return true
        }
        val artistsA = (normalizeArtists(a.artist) + pA.featuredArtists + pA.primaryArtist).filter { it.isNotBlank() }.toSet()
        val artistsB = (normalizeArtists(b.artist) + pB.featuredArtists + pB.primaryArtist).filter { it.isNotBlank() }.toSet()
        val samePrimaryOrUnknown = pA.primaryArtist.isBlank() || pB.primaryArtist.isBlank() ||
            pA.primaryArtist == pB.primaryArtist || artistsA.any { it in artistsB }

        if (samePrimaryOrUnknown && pA.comparisonKey.isNotBlank() && pB.comparisonKey.isNotBlank()) {
            val sim = computeTitleSimilarity(pA.comparisonKey, pB.comparisonKey)
            if (sim >= 0.80) return true
            val minLen = minOf(pA.comparisonKey.length, pB.comparisonKey.length)
            if (minLen >= 6 && artistsA.any { it in artistsB } &&
                (pA.comparisonKey.contains(pB.comparisonKey) || pB.comparisonKey.contains(pA.comparisonKey))
            ) {
                return true
            }
        }
        return sameSong(a, b) >= STRICT_THRESHOLD && (ignoreVariantMismatch || pA.variantType == pB.variantType)
    }

    /**
     * Picks the highest-quality upload when duplicates collapse:
     * 1. Preferred variant (studio unless a non-studio variant is explicitly requested).
     * 2. "- Topic" / verified official audio over lyric videos / random uploads.
     * 3. Standard studio duration (120s..390s) over <75s or >480s.
     * 4. Cleaner raw title with fewer promotional spam keywords.
     */
    fun selectBetterSource(
        a: Song,
        b: Song,
        requestedVariant: TrackVariantType = TrackVariantType.STUDIO,
    ): Song {
        val pA = extractTrackProfile(a)
        val pB = extractTrackProfile(b)

        val variantRankA = when (pA.variantType) {
            requestedVariant -> 3
            TrackVariantType.STUDIO -> 2
            else -> 0
        }
        val variantRankB = when (pB.variantType) {
            requestedVariant -> 3
            TrackVariantType.STUDIO -> 2
            else -> 0
        }
        if (variantRankA != variantRankB) return if (variantRankA > variantRankB) a else b

        val tierA = classifySong(a).tier + (if (a.isTopicRelease) 200 else 0) + (if (a.isYouTubeMusicCatalog) 120 else 0) + (if (a.isUploaderVerified) 60 else 0)
        val tierB = classifySong(b).tier + (if (b.isTopicRelease) 200 else 0) + (if (b.isYouTubeMusicCatalog) 120 else 0) + (if (b.isUploaderVerified) 60 else 0)
        if (tierA != tierB) return if (tierA > tierB) a else b

        val durScoreA = when (a.durationSec) {
            in 120L..390L -> 3
            in 75L..480L -> 2
            in 1L..74L, in 481L..Long.MAX_VALUE -> 0
            else -> 1
        }
        val durScoreB = when (b.durationSec) {
            in 120L..390L -> 3
            in 75L..480L -> 2
            in 1L..74L, in 481L..Long.MAX_VALUE -> 0
            else -> 1
        }
        if (durScoreA != durScoreB) return if (durScoreA > durScoreB) a else b

        val spamA = PROFILE_NOISE_HINT_REGEX.findAll(a.title).count()
        val spamB = PROFILE_NOISE_HINT_REGEX.findAll(b.title).count()
        if (spamA != spamB) return if (spamA < spamB) a else b

        return if (a.viewCount >= b.viewCount) a else b
    }
}
