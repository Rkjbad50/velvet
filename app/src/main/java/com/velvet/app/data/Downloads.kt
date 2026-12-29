package com.velvet.app.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.velvet.app.diagnostics.DiagnosticsLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/**
 * Offline song downloader with verified audio container checks, automatic client-failover
 * retry, instant UI feedback, and throttled Android system notification progress.
 */
class Downloads(private val context: Context, private val client: OkHttpClient, private val library: Library) {

    private class Attempt(val number: Long, val title: String) {
        lateinit var job: Job
        val call = AtomicReference<Call?>(null)

        fun cancel() {
            job.cancel()
            call.get()?.cancel()
        }
    }

    private val dir = File(context.filesDir, "downloads").apply { mkdirs() }
    private val notifier = DownloadNotificationManager(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(2)
    private val attempts = ConcurrentHashMap<String, Attempt>()
    private val fileLocks = ConcurrentHashMap<String, Any>()
    private val attemptNumbers = AtomicLong()
    private val batchCompletedCount = AtomicInteger(0)

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** Songs currently downloading, with 0..1 progress. */
    val progress: StateFlow<Map<String, Float>> = _progress

    init {
        scope.launch { reconcileAndResume() }
    }

    /** The finished playable file for a song, or null. Only ever looks inside the downloads folder. */
    fun fileFor(id: String): File? {
        if (!isValidVideoId(id)) return null
        return File(dir, id).takeIf { it.isFile && it.length() > 0 }
    }

    fun isDownloading(id: String) = attempts.containsKey(id)

    fun download(song: Song, silentToast: Boolean = false) {
        if (!isValidVideoId(song.id) || fileFor(song.id) != null) return
        val attempt = Attempt(attemptNumbers.incrementAndGet(), song.title)
        attempt.job = scope.launch(start = CoroutineStart.LAZY) { run(song, attempt) }
        // register before starting, atomically, so two taps can't start two downloads
        if (attempts.putIfAbsent(song.id, attempt) != null) {
            attempt.job.cancel()
            return
        }
        library.addPendingDownload(song)
        _progress.update { it + (song.id to 0f) }
        if (!silentToast) {
            toast("Downloading: ${song.title}")
        }
        notifier.showProgress(
            title = song.title,
            activeCount = attempts.size,
            percent = 0,
            indeterminate = true,
            force = true,
        )
        attempt.job.start()
    }

    fun downloadAll(songs: List<Song>) {
        val pending = songs.filter { isValidVideoId(it.id) && fileFor(it.id) == null && !isDownloading(it.id) }
        if (pending.isEmpty()) return
        toast(if (pending.size == 1) "Downloading: ${pending.first().title}" else "Downloading ${pending.size} songs…")
        pending.forEach { download(it, silentToast = true) }
    }

    fun remove(id: String) {
        attempts.remove(id)?.cancel()
        library.removeDownload(id)
        scope.launch { synchronized(lockFor(id)) { File(dir, id).delete() } }
        if (attempts.isEmpty()) notifier.cancelProgress()
    }

    fun removeAll(ids: List<String>) = ids.forEach(::remove)

    /** Disk space used by downloads. Blocking: call off the main thread. */
    fun usedBytes(): Long = dir.listFiles().orEmpty().sumOf { it.length() }

    // ---------------------------------------------------------------- one download

    private suspend fun run(song: Song, attempt: Attempt) {
        val part = File(dir, "${song.id}.${attempt.number}.part")
        var completed = false
        try {
            slots.withPermit { fetchWithRetry(song, part, attempt) }
            coroutineContext.ensureActive()
            synchronized(lockFor(song.id)) {
                // a remove() that won the race leaves nothing behind
                if (attempts[song.id] !== attempt) throw CancellationException("removed")
                val target = File(dir, song.id)
                try {
                    java.nio.file.Files.move(
                        part.toPath(),
                        target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: Exception) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                library.completeDownload(song)
            }
            completed = true
            batchCompletedCount.incrementAndGet()
        } catch (e: CancellationException) {
            part.delete()
        } catch (e: Exception) {
            part.delete()
            library.removePendingDownload(song.id)
            DiagnosticsLogger.w(
                "Downloads",
                "Download failed for ${song.id}: ${e.javaClass.simpleName}: ${e.message}",
            )
            toast("Download failed: ${song.title}")
            notifier.showFailed(song.title, e.message)
        } finally {
            attempts.remove(song.id, attempt)
            _progress.update { it - song.id }
            val remaining = attempts.size
            if (remaining == 0) {
                val done = batchCompletedCount.getAndSet(0)
                if (done > 0) {
                    notifier.showCompleted(done, song.title)
                    if (done == 1 && completed) toast("Downloaded: ${song.title}")
                } else {
                    notifier.cancelProgress()
                }
            } else {
                val avgPct = (_progress.value.values.average().takeIf { !it.isNaN() } ?: 0.0) * 100.0
                notifier.showProgress(
                    title = song.title,
                    activeCount = remaining,
                    percent = avgPct.toInt(),
                    indeterminate = avgPct <= 0.0,
                    force = true,
                )
            }
        }
    }

    private suspend fun fetchWithRetry(song: Song, part: File, attempt: Attempt) {
        try {
            fetch(song, part, attempt)
        } catch (e: CancellationException) {
            throw e
        } catch (first: Exception) {
            DiagnosticsLogger.w("Downloads", "Retrying ${song.id} after ${first.javaClass.simpleName}: ${first.message}")
            part.delete()
            StreamResolver.invalidate(song.id)
            fetch(song, part, attempt)
        }
    }

    // Ranged requests with plain GET for JioSaavn/ANDROID_VR/VISIONOS and POST [0x78, 0] only for NEWPIPE
    private suspend fun fetch(song: Song, part: File, attempt: Attempt) {
        val stream = StreamResolver.resolve(song.id, song)
        var total = Regex("""[?&]clen=(\d+)""").find(stream.url)?.groupValues?.get(1)?.toLongOrNull()
        var position = 0L
        var requestNo = 0

        FileOutputStream(part).use { out ->
            while (true) {
                coroutineContext.ensureActive()
                val end = (position + CHUNK - 1).let { e -> total?.let { minOf(e, it - 1) } ?: e }
                val sep = if ('?' in stream.url) "&" else "?"
                val requestBuilder = Request.Builder()
                    .url("${stream.url}${sep}rn=${++requestNo}")
                    .header("Range", "bytes=$position-$end")
                    .apply { stream.headers.forEach { (k, v) -> header(k, v) } }
                if (stream.clientId == "NEWPIPE") {
                    requestBuilder.post(byteArrayOf(0x78, 0).toRequestBody())
                }
                val request = requestBuilder.build()
                val call = client.newCall(request)
                attempt.call.set(call)

                var finished = false
                call.execute().use { response ->
                    when {
                        response.code == 416 && position > 0 && total.let { it == null || position >= it } -> finished = true
                        !response.isSuccessful -> throw IOException("HTTP ${response.code}")
                        response.code == 200 -> {
                            out.channel.truncate(0)
                            out.channel.position(0)
                            position = copy(response.body.byteStream(), out, song, total)
                            total = position
                            finished = true
                        }
                        else -> {
                            val range = parseContentRange(response.header("Content-Range"))
                                ?: throw IOException("Missing Content-Range")
                            if (range.first != position) throw IOException("Range starts at ${range.first}, expected $position")
                            if (total == null) total = range.third
                            val got = copy(response.body.byteStream(), out, song, total, position)
                            if (got == 0L) throw IOException("Empty range")
                            position += got
                        }
                    }
                }
                attempt.call.set(null)
                if (finished || total.let { it != null && position >= it }) break
            }
            out.fd.sync()
        }
        val expected = total
        if (expected != null && part.length() != expected) throw IOException("Incomplete download (${part.length()} of $expected)")
        if (part.length() == 0L) throw IOException("Empty download")
        if (!isValidAudioContainer(part)) throw IOException("Invalid audio file received")
    }

    /** Copies a response body to the file in small pieces; updates UI & throttled notification progress. */
    private suspend fun copy(input: java.io.InputStream, out: FileOutputStream, song: Song, total: Long?, base: Long = 0): Long {
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        input.use {
            while (true) {
                coroutineContext.ensureActive()
                val n = it.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                written += n
                if (total != null && total > 0) {
                    val pct = ((base + written).toFloat() / total).coerceIn(0f, 1f)
                    _progress.update { p -> p + (song.id to pct) }
                    val activeMap = _progress.value
                    val avg = ((activeMap.values.average().takeIf { !it.isNaN() } ?: pct.toDouble()) * 100.0).toInt()
                    notifier.showProgress(
                        title = song.title,
                        activeCount = attempts.size.coerceAtLeast(1),
                        percent = avg,
                        indeterminate = false,
                    )
                }
            }
        }
        return written
    }

    // "bytes 0-1048575/3456789" -> (0, 1048575, 3456789); total may be "*"
    private fun parseContentRange(header: String?): Triple<Long, Long, Long?>? {
        val m = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""").find(header ?: return null) ?: return null
        return Triple(m.groupValues[1].toLong(), m.groupValues[2].toLong(), m.groupValues[3].toLongOrNull())
    }

    // ---------------------------------------------------------------- startup

    private fun reconcileAndResume() {
        val files = dir.listFiles().orEmpty()
        files.filter { it.name.endsWith(".part") }.forEach { it.delete() }

        val finished = files.filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0 && isValidAudioContainer(it) }
            .map { it.name }
            .toSet()
        // Delete any corrupt leftover file that failed audio container validation
        files.filter { it.isFile && !it.name.endsWith(".part") && it.name !in finished }.forEach { it.delete() }

        val data = library.data.value
        data.downloads.filter { it.id !in finished }.forEach { library.removeDownload(it.id) }

        deleteUntrackedDownloadFiles(dir, data, library.trustedForFileCleanup)

        data.pendingDownloads.forEach { song ->
            if (song.id in finished) library.completeDownload(song) else download(song, silentToast = true)
        }
    }

    private fun lockFor(id: String) = fileLocks.getOrPut(id) { Any() }

    private fun toast(message: String) = Handler(Looper.getMainLooper()).post {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    internal companion object {
        const val CHUNK = 1L shl 20

        /** Checks magic bytes so an HTML/JSON error page is never stored as a playable offline track. */
        internal fun isValidAudioContainer(file: File): Boolean {
            if (!file.isFile || file.length() < 12) return false
            val header = ByteArray(12)
            val read = runCatching { FileInputStream(file).use { it.read(header) } }.getOrDefault(0)
            if (read < 12) return false
            val b0 = header[0].toInt() and 0xFF
            val b1 = header[1].toInt() and 0xFF
            val b2 = header[2].toInt() and 0xFF
            val b3 = header[3].toInt() and 0xFF
            // MP4 / M4A / AAC container ("ftyp" at offset 4)
            if (header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
            ) return true
            // WebM / Matroska EBML
            if (b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3) return true
            // Ogg ("OggS")
            if (header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
            ) return true
            // FLAC ("fLaC")
            if (header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
                header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
            ) return true
            // MP3 ("ID3" or ADTS/MPEG frame sync 0xFF 0xEx/0xFx)
            if (header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) return true
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) return true
            return false
        }

        /** Deletes untracked download files only when the library file itself loaded cleanly. */
        fun deleteUntrackedDownloadFiles(dir: File, data: LibraryData, trustedForFileCleanup: Boolean) {
            if (!trustedForFileCleanup) return
            val known = data.downloads.map { it.id }.toSet() + data.pendingDownloads.map { it.id }
            dir.listFiles().orEmpty()
                .filter { it.isFile && !it.name.endsWith(".part") && it.name !in known }
                .forEach { it.delete() }
        }
    }
}
