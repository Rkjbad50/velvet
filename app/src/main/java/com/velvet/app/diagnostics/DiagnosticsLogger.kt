package com.velvet.app.diagnostics

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe 500-line in-memory ring buffer logger with rolling persistent log file support.
 * Automatically redacts signed streaming URLs, authorization tokens, and cookies
 * before storing and logging, exposing only host + videoId for signed URLs.
 */
object DiagnosticsLogger {
    const val MAX_CAPACITY = 500
    const val MAX_FILE_BYTES = 256 * 1024L

    @Volatile
    var verboseLoggingEnabled: Boolean = false

    private val VERBOSE_INFO_TAGS = setOf(
        "PERF-DEBUG",
        "SWIPE",
        "StreamPrefetch",
        "Autoplay",
        "Runway",
        "HOME_FEED",
        "HOME_CHART",
    )

    private val lock = Any()
    private val diskLock = Any()
    private val ringBuffer = ArrayDeque<LogEntry>(MAX_CAPACITY)
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val cookieColonRegex = Regex("""(?i)(cookie\s*[:=]\s*)([^\r\n;,]+)""")
    private val setCookieRegex = Regex("""(?i)\b(set-cookie\s*[:=]\s*)([^\r\n]+)""")
    private val cookieKeyRegex = Regex("""(?i)\b(SAPISID|SSID|HSID|SID|APISID)=([^;\s&]+)""")
    private val bearerRegex = Regex("""(?i)(authorization\s*[:=]\s*Bearer\s+)[^\r\n;,]+""")
    private val tokenParamRegex = Regex("""(?i)\b(access_token|refresh_token|id_token|auth_token|api_key)=([^\s&]+)""")
    private val urlRegex = Regex("""https?://[^\s"'<>\)]+""")
    private val videoIdQueryRegex = Regex("""[?&](?:v|docid|id)=([a-zA-Z0-9_-]{11})""")
    private val videoIdPathRegex = Regex("""/([a-zA-Z0-9_-]{11})(?:/|\?|$)""")

    @Volatile
    private var logDir: File? = null
    @Volatile
    private var lastFlowEmitMs: Long = 0L
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val pendingDiskEntries = ConcurrentLinkedQueue<LogEntry>()
    private val diskFlushScheduled = AtomicBoolean(false)
    private val writerExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "velvet-diag-writer").apply { isDaemon = true }
    }

    fun attachLogDirectory(dir: File) {
        synchronized(lock) {
            logDir = dir
        }
        writerExecutor.execute {
            runCatching {
                val loaded = synchronized(diskLock) {
                    if (!dir.exists()) dir.mkdirs()
                    readTailFromDiskLocked(dir)
                }
                if (loaded.isNotEmpty()) {
                    val snapshot = synchronized(lock) {
                        if (ringBuffer.isEmpty()) {
                            loaded.forEach { entry ->
                                if (ringBuffer.size >= MAX_CAPACITY) ringBuffer.removeFirst()
                                ringBuffer.addLast(entry)
                            }
                        }
                        ringBuffer.toList()
                    }
                    _entries.value = snapshot
                }
            }
        }
    }

    fun detachLogDirectoryForTest() {
        synchronized(lock) {
            logDir = null
        }
    }

    fun log(level: LogLevel, tag: String, message: String) {
        if (level == LogLevel.INFO && !verboseLoggingEnabled && tag in VERBOSE_INFO_TAGS) {
            return
        }
        val sanitized = redact(message)
        val now = System.currentTimeMillis()
        val entry = LogEntry(
            timestamp = now,
            level = level,
            tag = tag,
            message = sanitized
        )

        val entriesSnapshot: List<LogEntry>?
        val activeLogDir: File?
        synchronized(lock) {
            if (ringBuffer.size >= MAX_CAPACITY) {
                ringBuffer.removeFirst()
            }
            ringBuffer.addLast(entry)
            activeLogDir = logDir
            // In production (activeLogDir != null), only snapshot & emit StateFlow when Developer UI is subscribed
            // and throttled to 2/sec. In unit tests (activeLogDir == null), always update immediately.
            val shouldEmitFlow = if (activeLogDir == null) {
                true
            } else {
                _entries.subscriptionCount.value > 0 && (now - lastFlowEmitMs >= 500L)
            }
            entriesSnapshot = if (shouldEmitFlow) {
                lastFlowEmitMs = now
                ringBuffer.toList()
            } else {
                null
            }
        }
        if (entriesSnapshot != null) {
            _entries.value = entriesSnapshot
        }
        if (activeLogDir != null) {
            pendingDiskEntries.add(entry)
            if (diskFlushScheduled.compareAndSet(false, true)) {
                writerExecutor.schedule(
                    {
                        diskFlushScheduled.set(false)
                        synchronized(diskLock) {
                            flushPendingDiskLocked()
                        }
                    },
                    1_000L,
                    TimeUnit.MILLISECONDS,
                )
            }
        }

        runCatching {
            when (level) {
                LogLevel.INFO -> Log.i(tag, sanitized)
                LogLevel.WARN -> Log.w(tag, sanitized)
                LogLevel.ERROR -> Log.e(tag, sanitized)
            }
        }
    }

    fun i(tag: String, message: String) = log(LogLevel.INFO, tag, message)
    fun w(tag: String, message: String) = log(LogLevel.WARN, tag, message)
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val detail = if (throwable != null) "$message\n${throwable.stackTraceToString()}" else message
        log(LogLevel.ERROR, tag, detail)
    }

    fun tailFormatted(limit: Int = 200): List<String> {
        if (limit <= 0) return emptyList()
        synchronized(lock) {
            if (ringBuffer.isNotEmpty()) {
                return ringBuffer.takeLast(limit).map(::formatEntry)
            }
            val dir = logDir ?: return emptyList()
            val logFile = File(dir, "diagnostics.log")
            if (!logFile.exists()) return emptyList()
            return runCatching {
                logFile.readLines().takeLast(limit)
            }.getOrDefault(emptyList())
        }
    }

    fun flush() {
        synchronized(diskLock) {
            flushPendingDiskLocked()
        }
    }

    fun clear() {
        pendingDiskEntries.clear()
        synchronized(lock) {
            ringBuffer.clear()
            _entries.value = emptyList()
        }
        synchronized(diskLock) {
            logDir?.let { dir ->
                runCatching { File(dir, "diagnostics.log").delete() }
                runCatching { File(dir, "diagnostics.log.1").delete() }
            }
        }
    }

    private fun formatEntry(entry: LogEntry): String {
        val formattedTime = synchronized(timeFormat) {
            timeFormat.format(Date(entry.timestamp))
        }
        return "$formattedTime | ${entry.level.name} | [${entry.tag}] ${entry.message.replace('\n', ' ')}"
    }

    private fun flushPendingDiskLocked() {
        val dir = logDir ?: run {
            pendingDiskEntries.clear()
            return
        }
        val batch = ArrayList<LogEntry>()
        while (true) {
            val next = pendingDiskEntries.poll() ?: break
            batch.add(next)
        }
        if (batch.isEmpty()) return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val currentFile = File(dir, "diagnostics.log")
            if (currentFile.exists() && currentFile.length() >= MAX_FILE_BYTES) {
                val backup = File(dir, "diagnostics.log.1")
                if (backup.exists()) backup.delete()
                currentFile.renameTo(backup)
            }
            val sb = StringBuilder(batch.size * 96)
            for (entry in batch) {
                sb.append(formatEntry(entry)).append('\n')
            }
            FileOutputStream(currentFile, true).use { fos ->
                fos.write(sb.toString().toByteArray(Charsets.UTF_8))
                fos.flush()
            }
        }
    }

    private fun readTailFromDiskLocked(dir: File): List<LogEntry> {
        val currentFile = File(dir, "diagnostics.log")
        val backupFile = File(dir, "diagnostics.log.1")
        val lines = buildList {
            if (backupFile.exists()) {
                runCatching { addAll(backupFile.readLines().takeLast(MAX_CAPACITY)) }
            }
            if (currentFile.exists()) {
                runCatching { addAll(currentFile.readLines().takeLast(MAX_CAPACITY)) }
            }
        }.takeLast(MAX_CAPACITY)
        val out = ArrayList<LogEntry>(lines.size)
        for (line in lines) {
            val parts = line.split(" | ", limit = 3)
            if (parts.size == 3) {
                val level = runCatching { LogLevel.valueOf(parts[1].trim()) }.getOrDefault(LogLevel.INFO)
                val ts = runCatching {
                    synchronized(timeFormat) { timeFormat.parse(parts[0].trim())?.time }
                }.getOrNull() ?: System.currentTimeMillis()
                val rest = parts[2]
                val tag = rest.substringAfter("[", "Persisted").substringBefore("]", "Persisted")
                val msg = rest.substringAfter("] ", rest)
                out.add(LogEntry(timestamp = ts, level = level, tag = tag, message = msg))
            }
        }
        return out
    }

    /**
     * Redacts sensitive information:
     * - Cookies: Cookie: ..., Set-Cookie: ...
     * - Authorization tokens, account credentials, bearer tokens
     * - Signed streaming URLs: stripped to host + videoId only
     */
    fun redact(input: String): String {
        var text = input

        // 1. Redact cookies
        text = text.replace(cookieColonRegex) {
            "${it.groupValues[1]}[REDACTED_COOKIE]"
        }
        text = text.replace(setCookieRegex) {
            "${it.groupValues[1]}[REDACTED_COOKIE]"
        }
        text = text.replace(cookieKeyRegex) {
            "${it.groupValues[1]}=[REDACTED_COOKIE]"
        }

        // 2. Redact accounts, bearer tokens, passwords & YouTube session identifiers
        text = text.replace(bearerRegex) {
            "${it.groupValues[1]}[REDACTED_AUTH]"
        }
        text = text.replace(tokenParamRegex) {
            "${it.groupValues[1]}=[REDACTED_AUTH]"
        }
        text = text.replace(Regex("""(?i)(visitor_data|po_token|x-goog-visitor-id)\s*[:=]\s*[^\s&;,]+""")) {
            "${it.groupValues[1]}=[REDACTED_SESSION]"
        }

        // 3. Redact signed URLs (googlevideo, or URLs with signature / expire) to host + videoId only
        text = text.replace(urlRegex) { matchResult ->
            redactUrl(matchResult.value)
        }

        return text
    }

    fun redactUrl(urlString: String): String {
        val isSignedHint = urlString.contains("googlevideo.com", ignoreCase = true) ||
            urlString.contains("expire=") ||
            urlString.contains("signature=") ||
            urlString.contains("sig=")
        val uri = runCatching { URI(urlString) }.getOrNull()
        val host = uri?.host
        if (uri == null || host == null) {
            return if (isSignedHint) "[UNPARSEABLE_SIGNED_URL_REDACTED]" else urlString
        }

        if (isSignedHint) {
            val videoId = videoIdQueryRegex.find(urlString)?.groupValues?.get(1)
                ?: videoIdPathRegex.find(urlString)?.groupValues?.get(1)
            val path = uri.path?.take(15) ?: ""
            return if (videoId != null) {
                "https://$host$path... [videoId=$videoId]"
            } else {
                "https://$host$path... [signed params redacted]"
            }
        }
        return urlString
    }
}
