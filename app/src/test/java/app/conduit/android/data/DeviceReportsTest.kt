package app.conduit.android.data

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DeviceReportsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val folder = DeviceReports.crashFolder(app)
    private val reports = DeviceReports(app)
    private val day = 86_400_000L

    private fun crash(at: Long, error: Throwable = IllegalStateException("boom")) = DeviceReports.saveCrash(folder, at, "0.3.1 (44)", error)

    private fun exit(at: Long, reason: Int, trace: String? = null) = shadowOf(app.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(
        ApplicationExitInfoBuilder.newBuilder().setProcessName(app.packageName).setTimestamp(at).setReason(reason).setStatus(11)
            .setProcessStateSummary("0.3.0 (43)".toByteArray())
            .apply { trace?.let { setTraceInputStream(ByteArrayInputStream(it.toByteArray())) } }.build(),
    )

    @Test
    fun `a crash keeps classes and frames and none of what its messages quote`() {
        val cause = IllegalArgumentException("Dear diary\nat home, token=abc")
        crash(5_000, IllegalStateException("couldn't draw: Dear diary", cause))
        val report = reports.load().single()
        assertEquals(DeviceReport.Kind.Crash, report.kind)
        assertEquals("0.3.1 (44)", report.version)
        assertTrue(report.detail, report.detail.startsWith("java.lang.IllegalStateException\n    at app.conduit.android.data.DeviceReportsTest."))
        assertTrue(report.detail, "\nCaused by: java.lang.IllegalArgumentException\n    at " in report.detail)
        assertFalse(report.detail, "diary" in report.detail || "token" in report.detail)
    }

    @Test
    fun `Android's record gives the freezes and native crashes, with the main thread alone`() {
        val trace = "----- pid 9 -----\nCmd line: app\n\n\"main\" prio=5 tid=1 Blocked\n  at app.conduit.Foo.bar(Foo.kt:3)\n\n\"other\" prio=5\n  at app.conduit.Other.run(Other.kt:1)\n"
        exit(9_000, ApplicationExitInfo.REASON_ANR, trace)
        exit(8_000, ApplicationExitInfo.REASON_CRASH_NATIVE)
        exit(7_000, ApplicationExitInfo.REASON_USER_REQUESTED)
        exit(6_000, ApplicationExitInfo.REASON_LOW_MEMORY)
        crash(8_500)
        val loaded = reports.load()
        assertEquals(listOf(DeviceReport.Kind.Freeze, DeviceReport.Kind.Crash, DeviceReport.Kind.NativeCrash), loaded.map { it.kind })
        assertEquals("\"main\" prio=5 tid=1 Blocked\n  at app.conduit.Foo.bar(Foo.kt:3)", loaded[0].detail)
        assertEquals("signal 11", loaded[2].detail)
        assertEquals("0.3.0 (43)", loaded[2].version)
        val file = DeviceReports.export(loaded)
        assertTrue(file, loaded.all { it.summary in file && it.detail in file })
    }

    @Test
    fun `each report is asked about once, for a week`() {
        val now = 100 * day
        crash(now - 8 * day)
        crash(now - 2 * day)
        assertEquals(listOf(now - 2 * day), reports.unasked(now).map { it.at })
        reports.markAsked(reports.unasked(now))
        assertTrue(reports.unasked(now).isEmpty())
        crash(now - day)
        assertEquals(listOf(now - day), DeviceReports(app).unasked(now).map { it.at })
        assertEquals("they all stay listed", 3, reports.load().size)
    }

    @Test
    fun `five crashes are kept, and Clear hides Android's record too`() {
        repeat(7) { crash(1_000L + it) }
        assertEquals(listOf(1_006L, 1_005L, 1_004L, 1_003L, 1_002L), reports.load().map { it.at })
        exit(2_000, ApplicationExitInfo.REASON_ANR)
        reports.clear()
        assertTrue(reports.load().isEmpty())
        crash(System.currentTimeMillis() + 1_000)
        assertEquals(1, reports.load().size)
    }

    @Test
    fun `the crash handler writes the report before the app dies`() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> }
            DiagLog.installCrashHandler()
            DiagLog.saveReport = { at, error -> DeviceReports.saveCrash(folder, at, "0.3.1 (44)", error) }
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), IllegalStateException("private words"))
            assertTrue(reports.load().single().detail.startsWith("java.lang.IllegalStateException\n"))
        } finally {
            DiagLog.saveReport = null
            DiagLog.clear()
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }
}
