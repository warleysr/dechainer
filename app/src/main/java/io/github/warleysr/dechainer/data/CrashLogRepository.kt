package io.github.warleysr.dechainer.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.core.content.edit
import io.github.warleysr.dechainer.BuildConfig
import io.github.warleysr.dechainer.DechainerAccessibilityService
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object CrashLogRepository {

    private const val CRASH_DIR = "crash_logs"
    private const val EXPORT_DIR = "crash_exports"
    private const val EVENTS_FILE = "service_events.log"
    private const val PREFS_NAME = "crash_log_prefs"
    private const val KEY_LAST_EXIT_TIMESTAMP = "last_exit_timestamp"

    internal const val MAX_CRASH_FILES = 20
    internal const val MAX_EVENT_LINES = 100
    private const val MAX_TRACE_BYTES = 64 * 1024
    private const val MAX_LOGCAT_LINES = 200

    private val installed = AtomicBoolean(false)
    private val fileLock = Any()

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                saveUncaughtException(appContext, thread, throwable)
            } catch (_: Throwable) {
                // Never throw from the uncaught exception handler itself.
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    internal fun saveUncaughtException(
        context: Context,
        thread: Thread,
        throwable: Throwable,
        nowMillis: Long = System.currentTimeMillis()
    ): File? {
        return synchronized(fileLock) {
            val dir = crashDir(context)
            val id = UUID.randomUUID().toString().substring(0, 8)
            val file = File(dir, "crash_${nowMillis}_$id.txt")
            val stackTrace = StringWriter().also { sw ->
                throwable.printStackTrace(PrintWriter(sw))
            }.toString()

            val report = buildString {
                appendLine("=== UNCAUGHT EXCEPTION ===")
                appendLine("Timestamp: ${formatIsoUtc(nowMillis)} (local: ${formatLocal(nowMillis)})")
                appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) [${BuildConfig.BUILD_TYPE}]")
                appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("PID: ${Process.myPid()}")
                appendLine("Thread: ${thread.name} (id=${thread.id})")
                appendLine("AccessibilityService running: ${DechainerAccessibilityService.isRunning}")
                appendLine()
                appendLine(stackTrace.trimEnd())
            }
            file.writeText(report)
            trimCrashFiles(dir)
            file
        }
    }

    fun captureHistoricalProcessExits(context: Context): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
        val exits = try {
            am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_CRASH_FILES)
        } catch (_: Throwable) {
            return 0
        }
        if (exits.isEmpty()) return 0

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastRecorded = prefs.getLong(KEY_LAST_EXIT_TIMESTAMP, 0L)
        var maxTimestamp = lastRecorded
        var captured = 0

        // Process oldest to newest so file ordering and trimming stay consistent.
        val sortedExits = exits.sortedBy { it.timestamp }
        for (exit in sortedExits) {
            if (exit.timestamp <= lastRecorded) continue
            if (exit.timestamp > maxTimestamp) {
                maxTimestamp = exit.timestamp
            }
            if (!isAbnormalExit(exit.reason, exit.status, exit.description, exit.importance)) continue

            val trace = readTraceSafely(exit)
            saveProcessExit(
                context = context,
                timestamp = exit.timestamp,
                reason = exit.reason,
                status = exit.status,
                importance = exit.importance,
                processName = exit.processName,
                pssKb = exit.pss,
                rssKb = exit.rss,
                description = exit.description,
                trace = trace
            )
            captured++
        }

        if (maxTimestamp > lastRecorded) {
            prefs.edit { putLong(KEY_LAST_EXIT_TIMESTAMP, maxTimestamp) }
        }
        return captured
    }

    internal fun isAbnormalExit(
        reason: Int,
        status: Int,
        description: String?,
        importance: Int = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    ): Boolean {
        return when (reason) {
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_SIGNALED,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> true
            ApplicationExitInfo.REASON_OTHER -> {
                if (status != 0) return true
                if (importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED) return false
                !description.isNullOrBlank()
            }
            else -> false
        }
    }

    internal fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        else -> "REASON_$reason"
    }

    internal fun saveProcessExit(
        context: Context,
        timestamp: Long,
        reason: Int,
        status: Int,
        importance: Int,
        processName: String?,
        pssKb: Long,
        rssKb: Long,
        description: String?,
        trace: String?
    ): File {
        return synchronized(fileLock) {
            val dir = crashDir(context)
            val reasonLabel = reasonName(reason)
            val file = File(dir, "exit_${timestamp}_${reasonLabel}.txt")
            val content = buildString {
                appendLine("=== PROCESS EXIT ($reasonLabel) ===")
                appendLine("Timestamp: ${formatIsoUtc(timestamp)} (local: ${formatLocal(timestamp)})")
                appendLine("Process: ${processName ?: "unknown"}")
                appendLine("Reason: $reasonLabel ($reason), status=$status, importance=$importance")
                appendLine("Memory: PSS=${pssKb}KB, RSS=${rssKb}KB")
                if (!description.isNullOrBlank()) {
                    appendLine("Description: $description")
                }
                if (!trace.isNullOrBlank()) {
                    appendLine()
                    appendLine("--- Trace ---")
                    appendLine(trace.trimEnd())
                }
            }
            file.writeText(content)
            trimCrashFiles(dir)
            file
        }
    }

    fun recordServiceEvent(context: Context, event: String, nowMillis: Long = System.currentTimeMillis()) {
        try {
            synchronized(fileLock) {
                val file = File(crashDir(context), EVENTS_FILE)
                val line = "${formatIsoUtc(nowMillis)} | $event"
                val existing = if (file.exists()) file.readLines() else emptyList()
                val updated = (existing + line).takeLast(MAX_EVENT_LINES)
                file.writeText(updated.joinToString("\n") + "\n")
            }
        } catch (_: Throwable) {
            // Best-effort diagnostic breadcrumb; never break service lifecycle.
        }
    }

    fun getCrashLogFiles(context: Context): List<File> {
        synchronized(fileLock) {
            val dir = crashDir(context)
            return dir.listFiles { file ->
                file.isFile && file.name != EVENTS_FILE && file.name.endsWith(".txt")
            }?.sortedByDescending { extractTimestamp(it.name) ?: it.lastModified() } ?: emptyList()
        }
    }

    fun getCrashLogCount(context: Context): Int = getCrashLogFiles(context).size

    fun getLatestCrashTimestamp(context: Context): Long? {
        val newest = getCrashLogFiles(context).firstOrNull() ?: return null
        return extractTimestamp(newest.name) ?: newest.lastModified()
    }

    fun hasAnyLogs(context: Context): Boolean {
        synchronized(fileLock) {
            if (getCrashLogFiles(context).isNotEmpty()) return true
            val eventsFile = File(crashDir(context), EVENTS_FILE)
            return eventsFile.exists() && eventsFile.length() > 0L
        }
    }

    fun buildExportReport(
        context: Context,
        includeLogcat: Boolean = true,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val crashFiles = getCrashLogFiles(context)
        val eventsText = synchronized(fileLock) {
            val eventsFile = File(crashDir(context), EVENTS_FILE)
            if (eventsFile.exists()) eventsFile.readText().trim() else ""
        }

        val isDeviceOwner = try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            dpm?.isDeviceOwnerApp(context.packageName) == true
        } catch (_: Throwable) {
            false
        }

        val batteryExempt = try {
            BatteryOptimization.isExempt(context)
        } catch (_: Throwable) {
            false
        }

        return buildString {
            appendLine("========================================")
            appendLine("Dechainer Diagnostic & Crash Report")
            appendLine("========================================")
            appendLine("Generated: ${formatIsoUtc(nowMillis)} (local: ${formatLocal(nowMillis)})")
            appendLine("App version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) [${BuildConfig.BUILD_TYPE}]")
            appendLine("Package: ${context.packageName}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("Device Owner: $isDeviceOwner")
            appendLine("AccessibilityService running: ${DechainerAccessibilityService.isRunning}")
            appendLine("Battery optimization exempt: $batteryExempt")
            appendLine("Recorded crash/exit logs: ${crashFiles.size}")
            appendLine()

            if (crashFiles.isEmpty()) {
                appendLine("=== CRASH & PROCESS EXIT LOGS ===")
                appendLine("(No crashes or abnormal process exits recorded)")
                appendLine()
            } else {
                appendLine("=== CRASH & PROCESS EXIT LOGS (${crashFiles.size}) ===")
                appendLine()
                crashFiles.forEachIndexed { index, file ->
                    appendLine("--- [${index + 1}/${crashFiles.size}] ${file.name} ---")
                    appendLine(file.readText().trimEnd())
                    appendLine()
                }
            }

            if (eventsText.isNotBlank()) {
                appendLine("=== ACCESSIBILITY SERVICE EVENTS ===")
                appendLine(eventsText)
                appendLine()
            }

            if (includeLogcat) {
                val logcat = readOwnLogcat()
                if (logcat.isNotBlank()) {
                    appendLine("=== RECENT APP LOGCAT (WARNINGS & ERRORS) ===")
                    appendLine(logcat)
                    appendLine()
                }
            }
        }
    }

    fun writeExportFileToCache(context: Context, nowMillis: Long = System.currentTimeMillis()): File {
        val dir = File(context.cacheDir, EXPORT_DIR).apply { mkdirs() }
        // Keep only the newly generated export file in cache.
        dir.listFiles()?.forEach { it.delete() }
        val exportFile = File(dir, suggestedExportFileName(nowMillis))
        exportFile.writeText(buildExportReport(context, includeLogcat = true, nowMillis = nowMillis))
        return exportFile
    }

    fun suggestedExportFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        return "dechainer-crash-logs-${fmt.format(Date(nowMillis))}.txt"
    }

    fun clearAllLogs(context: Context) {
        synchronized(fileLock) {
            crashDir(context).listFiles()?.forEach { it.delete() }
            File(context.cacheDir, EXPORT_DIR).listFiles()?.forEach { it.delete() }
        }
    }

    private fun crashDir(context: Context): File {
        return File(context.filesDir, CRASH_DIR).apply { mkdirs() }
    }

    private fun trimCrashFiles(dir: File) {
        val files = dir.listFiles { file ->
            file.isFile && file.name != EVENTS_FILE && file.name.endsWith(".txt")
        }?.sortedByDescending { extractTimestamp(it.name) ?: it.lastModified() } ?: return

        if (files.size > MAX_CRASH_FILES) {
            files.drop(MAX_CRASH_FILES).forEach { it.delete() }
        }
    }

    private fun extractTimestamp(fileName: String): Long? {
        val parts = fileName.removeSuffix(".txt").split('_')
        return parts.getOrNull(1)?.toLongOrNull()
    }

    private fun readTraceSafely(exit: ApplicationExitInfo): String? {
        return try {
            exit.traceInputStream?.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                var truncated = false
                while (true) {
                    val remaining = MAX_TRACE_BYTES - total
                    if (remaining <= 0) {
                        truncated = stream.read() != -1
                        break
                    }
                    val n = stream.read(buf, 0, minOf(buf.size, remaining))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                if (total == 0) {
                    null
                } else {
                    val text = out.toString(Charsets.UTF_8.name())
                    if (truncated) "$text\n... (truncated at ${MAX_TRACE_BYTES / 1024}KB)" else text
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readOwnLogcat(): String {
        return try {
            val process = ProcessBuilder("logcat", "-d", "-t", MAX_LOGCAT_LINES.toString(), "-v", "threadtime", "*:W")
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor(2, TimeUnit.SECONDS)
            process.destroy()
            output.trim()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun formatIsoUtc(millis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(millis))
    }

    private fun formatLocal(millis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return fmt.format(Date(millis))
    }
}
