package app.conduit.android.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.util.Locale

/** One crash or freeze of Conduit on this phone: where the app stopped, never what was on screen. */
data class DeviceReport(val at: Long, val kind: Kind, val version: String, val detail: String) {
    enum class Kind(val label: String) { Crash("Crash"), NativeCrash("Native crash"), Freeze("Freeze") }

    val summary: String get() = "${traceClock(at)}  ${kind.label}, $version"
}

/**
 * The crashes and freezes Settings > Diagnostics & logs lists and shares, and which of them the card
 * after a crash still asks about (iOS `MetricKitReports` and `CrashReportOffer`). They stay on the
 * phone until the person shares them: this project runs no server that could take them.
 *
 * Kotlin crashes are written down by [DiagLog]'s crash handler. Freezes and native crashes are
 * Android's own record of why the app ended, which it keeps from Android 11 on.
 */
class DeviceReports(private val context: Context) {
    private val prefs = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
    private val crashes = crashFolder(context)

    /** Newest first. Reads files: not for the main thread. */
    fun load(): List<DeviceReport> {
        val clearedAt = prefs.getLong(CLEARED_AT, 0)
        return (savedCrashes(crashes) + exits()).filter { it.at > clearedAt }.sortedByDescending { it.at }
    }

    /** The reports the card hasn't asked about, from the last seven days. */
    fun unasked(now: Long = System.currentTimeMillis()): List<DeviceReport> =
        load().filter { it.at > prefs.getLong(ASKED_THROUGH, 0) && now - it.at <= OFFER_AGE_MS }

    /** The card asks once per report. */
    fun markAsked(reports: List<DeviceReport>) {
        val newest = reports.maxOfOrNull { it.at } ?: return
        prefs.edit().putLong(ASKED_THROUGH, newest).apply()
    }

    /** Android's own records can't be deleted, so the ones up to now are left out from here on. */
    fun clear() {
        crashes.deleteRecursively()
        prefs.edit().putLong(CLEARED_AT, System.currentTimeMillis()).apply()
    }

    private fun exits(): List<DeviceReport> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val manager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return manager.getHistoricalProcessExitReasons(context.packageName, 0, 0).mapNotNull { exit ->
            val version = exit.processStateSummary?.toString(Charsets.UTF_8) ?: "version not known"
            when (exit.reason) {
                ApplicationExitInfo.REASON_ANR -> DeviceReport(
                    exit.timestamp, DeviceReport.Kind.Freeze, version,
                    runCatching { exit.traceInputStream?.bufferedReader()?.useLines(::mainThread) }.getOrNull()
                        ?: "Android kept no stack for it.",
                )
                ApplicationExitInfo.REASON_CRASH_NATIVE ->
                    DeviceReport(exit.timestamp, DeviceReport.Kind.NativeCrash, version, "signal ${exit.status}")
                else -> null
            }
        }
    }

    companion object {
        private const val ASKED_THROUGH = "reports_asked_through"
        private const val CLEARED_AT = "reports_cleared_at"
        private const val OFFER_AGE_MS = 7 * 86_400_000L
        private const val MAX_CRASHES = 5
        private const val MAX_FRAMES = 200

        fun crashFolder(context: Context) = File(context.filesDir, "diagnostics/crashes")

        /** Names this process' build, for Android to keep with the record of how it ended. */
        fun nameProcess(context: Context, build: String) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
            context.getSystemService(ActivityManager::class.java)?.setProcessStateSummary(build.toByteArray())
        }

        /** "0.3.1 (44)". */
        fun appBuild(context: Context): String {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
            return "${info.versionName} ($code)"
        }

        internal fun saveCrash(folder: File, at: Long, version: String, error: Throwable) {
            folder.mkdirs()
            File(folder, "$at.txt").writeText("$version\n${stackWithoutMessages(error)}")
            folder.listFiles().orEmpty().sortedByDescending { it.name }.drop(MAX_CRASHES).forEach { it.delete() }
        }

        internal fun savedCrashes(folder: File): List<DeviceReport> = folder.listFiles().orEmpty().mapNotNull { file ->
            val at = file.nameWithoutExtension.toLongOrNull() ?: return@mapNotNull null
            val text = runCatching { file.readText() }.getOrNull() ?: return@mapNotNull null
            DeviceReport(at, DeviceReport.Kind.Crash, text.substringBefore('\n'), text.substringAfter('\n'))
        }

        /** Exception classes and stack frames. A message can quote anything, so none is kept. */
        internal fun stackWithoutMessages(error: Throwable): String =
            generateSequence(error) { it.cause }.take(8).flatMapIndexed { i, cause ->
                listOf((if (i > 0) "Caused by: " else "") + cause.javaClass.name) + cause.stackTrace.map { "    at $it" }
            }.take(MAX_FRAMES).joinToString("\n")

        /** The main thread's part of a freeze's trace, which lists every thread. */
        internal fun mainThread(lines: Sequence<String>): String? =
            lines.dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }.take(MAX_FRAMES)
                .joinToString("\n").ifEmpty { null }

        /** The text file Share hands on. */
        fun export(reports: List<DeviceReport>): String = buildString {
            append("Hermes Conduit device reports\n${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ")
            append(Locale.getDefault().toLanguageTag()).append('\n')
            reports.forEach { append("\n${it.summary}\n${it.detail}\n") }
        }
    }
}
