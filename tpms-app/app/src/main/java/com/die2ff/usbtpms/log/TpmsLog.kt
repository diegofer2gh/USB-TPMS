package com.die2ff.usbtpms.log

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.die2ff.usbtpms.BuildConfig
import com.die2ff.usbtpms.TpmsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One line of the in-app diagnostic log. */
data class LogEntry(
    val timeMs: Long,
    val level: Char,
    val tag: String,
    val message: String
) {
    fun format(): String =
        "${TpmsLog.formatTime(timeMs)} ${level}/$tag: $message"
}

/**
 * Persistent, user-visible diagnostic log.
 *
 * Everything that matters for support lives here: the frames received from the receiver,
 * connection changes, alarms (with their details), pairing/ID operations and sensor scans.
 *
 * - Kept in memory (ring buffer) for the on-screen viewer.
 * - Appended to `files/logs/tpms.log`, rotated at [MAX_FILE_BYTES], so it survives a
 *   process restart, a crash or a reboot.
 * - Exportable through Android's share sheet and attachable to a GitHub issue.
 */
object TpmsLog {
    private const val TAG = "TpmsLog"

    /** Number of lines kept for the in-app viewer. */
    private const val MAX_ENTRIES = 4000

    /** Rotate the file once it grows past this size (the old one is kept as .1). */
    private const val MAX_FILE_BYTES = 2_000_000L

    private const val FILE_NAME = "tpms.log"
    private const val DIR_NAME = "logs"

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val fileTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private var logFile: File? = null

    /**
     * File writes happen on a single background thread: the USB read loop calls into the log
     * for every frame, and opening a file there would stall monitoring on slow head units.
     */
    private val fileWriter = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "TpmsLogWriter").apply { isDaemon = true }
    }

    /** Last raw frame signature per position, used to avoid logging the same cache endlessly. */
    private val lastFrameSignature = HashMap<Int, String>()
    private val lastFrameTime = HashMap<Int, Long>()
    private const val FRAME_REPEAT_LOG_MS = 60_000L

    /** Rate limit for repeated parser warnings (bad checksums can repeat many times a second). */
    private var lastWarnMs = 0L
    private var lastWarnKey = ""

    fun formatTime(ms: Long): String = synchronized(timeFormat) { timeFormat.format(Date(ms)) }

    fun init(context: Context) {
        if (logFile != null) return
        synchronized(lock) {
            if (logFile != null) return
            val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
            val file = File(dir, FILE_NAME)
            rotateIfNeeded(file)
            logFile = file
        }
        i("Log", "---- log started: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}), " +
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL} ----")
    }

    private fun rotateIfNeeded(file: File) {
        try {
            if (file.exists() && file.length() > MAX_FILE_BYTES) {
                val old = File(file.parentFile, "$FILE_NAME.1")
                if (old.exists()) old.delete()
                file.renameTo(old)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not rotate log: ${e.message}")
        }
    }

    fun d(tag: String, message: String) = log('D', tag, message)
    fun i(tag: String, message: String) = log('I', tag, message)
    fun w(tag: String, message: String) = log('W', tag, message)
    fun e(tag: String, message: String) = log('E', tag, message)

    fun log(level: Char, tag: String, message: String) {
        val entry = LogEntry(System.currentTimeMillis(), level, tag, message)
        // Mirror to logcat as well: some head units keep logcat accessible over adb.
        when (level) {
            'E' -> Log.e(tag, message)
            'W' -> Log.w(tag, message)
            'D' -> Log.d(tag, message)
            else -> Log.i(tag, message)
        }
        synchronized(lock) {
            _entries.value = (_entries.value + entry).let {
                if (it.size > MAX_ENTRIES) it.subList(it.size - MAX_ENTRIES, it.size).toList() else it
            }
            val file = logFile ?: return
            val line = entry.format() + "\n"
            try {
                fileWriter.execute {
                    try {
                        if (file.length() > MAX_FILE_BYTES) rotateIfNeeded(file)
                        file.appendText(line)
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not write log file: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not queue log line: ${e.message}")
            }
        }
    }

    /**
     * Logs a frame received from the receiver. Repeated cached frames are only written
     * every [FRAME_REPEAT_LOG_MS] seconds so the log stays readable, while every change
     * is always recorded.
     */
    fun frame(tag: String, position: Int, hex: String, changed: Boolean) {
        val now = System.currentTimeMillis()
        val last = lastFrameSignature[position]
        val lastAt = lastFrameTime[position] ?: 0L
        if (!changed && last == hex && now - lastAt < FRAME_REPEAT_LOG_MS) return
        lastFrameSignature[position] = hex
        lastFrameTime[position] = now
        log('I', tag, "RX pos=0x${position.toString(16).uppercase().padStart(2, '0')} $hex${if (changed) "" else " (cached)"}")
    }

    /** Logs a parser warning, but never more than once every 5 s for the same key. */
    fun warnRateLimited(key: String, tag: String, message: String) {
        val now = System.currentTimeMillis()
        if (key == lastWarnKey && now - lastWarnMs < 5_000L) return
        lastWarnKey = key
        lastWarnMs = now
        log('W', tag, message)
    }

    /** Blocks until every queued line has hit the disk (used before exporting). */
    private fun flush(timeoutMs: Long = 2000) {
        try { fileWriter.submit { }.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {}
    }

    /** Everything in the file plus the in-memory tail, oldest first. */
    fun fullText(): String {
        flush()
        val fromFile = synchronized(lock) {
            val file = logFile
            try {
                if (file != null && file.exists()) file.readText() else ""
            } catch (e: Exception) {
                "Could not read log file: ${e.message}\n"
            }
        }
        val memory = _entries.value.joinToString("\n") { it.format() }
        // The file already contains most of the in-memory lines; append only what is missing
        // by timestamp to avoid a duplicated, confusing dump.
        val lastFileTs = fromFile.lineSequence()
            .mapNotNull { line -> runCatching { parseTime(line) }.getOrNull() }
            .lastOrNull() ?: 0L
        val tail = _entries.value.filter { it.timeMs > lastFileTs }.joinToString("\n") { it.format() }
        return when {
            fromFile.isBlank() -> memory
            tail.isBlank() -> fromFile
            else -> fromFile.trimEnd() + "\n" + tail
        }
    }

    /** Parses the "yyyy-MM-dd HH:mm:ss.SSS" prefix of a log line (23 chars). */
    private fun parseTime(line: String): Long {
        if (line.length < 23) return 0L
        return synchronized(fileTimeFormat) { fileTimeFormat.parse(line.substring(0, 23))?.time ?: 0L }
    }

    /** Builds the diagnostic header that makes an exported log useful on its own. */
    fun buildReport(): String {
        flush()
        val sb = StringBuilder()
        sb.appendLine("=== USB-TPMS diagnostic report ===")
        sb.appendLine("Generated: ${formatTime(System.currentTimeMillis())}")
        sb.appendLine("App: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}), package ${BuildConfig.APPLICATION_ID}")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("Locale: ${Locale.getDefault()}")
        sb.appendLine("USB connected: ${TpmsManager.isConnected.value}")
        sb.appendLine("Spare enabled: ${TpmsManager.spareEnabled.value}")
        sb.appendLine("Thresholds: low=${TpmsManager.lowPressurePsi.value} psi, high=${TpmsManager.highPressurePsi.value} psi, temp=${TpmsManager.highTempC.value} C")
        sb.appendLine("Silent-sensor alert: ${TpmsManager.offlineAlarmMinutes.value} min (0 = off), sound=${TpmsManager.offlineAlarmSound.value}")
        sb.appendLine("Sensor IDs: ${TpmsManager.sensorIds.value.entries.joinToString(", ") { "0x${it.key.toString(16)}:${it.value}" }.ifEmpty { "none" }}")
        val state = TpmsManager.tpmsState.value
        listOf(
            "FL" to state.frontLeft, "FR" to state.frontRight,
            "RL" to state.rearLeft, "RR" to state.rearRight, "SP" to state.spare
        ).forEach { (name, tire) ->
            if (tire != null) {
                val age = tire.measurementAgeMs() / 1000
                sb.appendLine(
                    "$name: ${"%.1f".format(tire.pressurePsi)} psi, ${tire.temperatureC} C, " +
                    "status=0x${tire.status.toString(16).padStart(2, '0')}, noSignal=${tire.noSignal}, " +
                    "batteryLow=${tire.isLowBattery}, cached=${tire.cached}, " +
                    "lastMeasured=${if (tire.lastChangeMs == null) "never" else "${age}s ago"}"
                )
            }
        }
        sb.appendLine("=== log ===")
        sb.append(fullText())
        return sb.toString()
    }

    /**
     * Writes a copy of the report to the cache dir and returns it, ready to be shared.
     * A file is needed because the share sheet expects a content:// URI.
     */
    fun exportForSharing(context: Context): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        // Keep only the latest export so the cache does not grow forever.
        dir.listFiles()?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val out = File(dir, "usb-tpms-log-$stamp.txt")
        out.writeText(buildReport())
        return out
    }

    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "USB-TPMS diagnostic log")
            putExtra(Intent.EXTRA_TEXT, "USB-TPMS v${BuildConfig.VERSION_NAME} diagnostic log attached.")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun clear() {
        // Let pending writes finish before deleting the file underneath them.
        flush()
        synchronized(lock) {
            _entries.value = emptyList()
            lastFrameSignature.clear()
            lastFrameTime.clear()
            try {
                logFile?.let { if (it.exists()) it.delete() }
                File(logFile?.parentFile, "$FILE_NAME.1").takeIf { it.exists() }?.delete()
            } catch (e: Exception) {
                Log.w(TAG, "Could not clear log file: ${e.message}")
            }
        }
        i("Log", "---- log cleared by user ----")
    }
}
