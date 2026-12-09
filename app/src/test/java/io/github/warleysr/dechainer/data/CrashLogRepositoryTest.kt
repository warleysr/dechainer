package io.github.warleysr.dechainer.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CrashLogRepositoryTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        CrashLogRepository.clearAllLogs(context)
    }

    @Test
    fun `starts empty after clear`() {
        assertEquals(0, CrashLogRepository.getCrashLogCount(context))
        assertNull(CrashLogRepository.getLatestCrashTimestamp(context))
        assertFalse(CrashLogRepository.hasAnyLogs(context))
    }

    @Test
    fun `saves uncaught exception with stack trace and metadata`() {
        val error = IllegalStateException("Boom in accessibility service")
        val file = CrashLogRepository.saveUncaughtException(
            context = context,
            thread = Thread.currentThread(),
            throwable = error,
            nowMillis = 1_700_000_000_000L
        )

        assertNotNull(file)
        assertTrue(file!!.exists())
        val content = file.readText()
        assertTrue(content.contains("UNCAUGHT EXCEPTION"))
        assertTrue(content.contains("IllegalStateException: Boom in accessibility service"))
        assertEquals(1, CrashLogRepository.getCrashLogCount(context))
        assertEquals(1_700_000_000_000L, CrashLogRepository.getLatestCrashTimestamp(context))
        assertTrue(CrashLogRepository.hasAnyLogs(context))
    }

    @Test
    fun `trims crash files beyond max limit keeping newest`() {
        val total = CrashLogRepository.MAX_CRASH_FILES + 5
        for (i in 1..total) {
            CrashLogRepository.saveUncaughtException(
                context = context,
                thread = Thread.currentThread(),
                throwable = RuntimeException("Crash #$i"),
                nowMillis = 1_700_000_000_000L + i * 1_000L
            )
        }

        val files = CrashLogRepository.getCrashLogFiles(context)
        assertEquals(CrashLogRepository.MAX_CRASH_FILES, files.size)
        assertEquals(1_700_000_000_000L + total * 1_000L, CrashLogRepository.getLatestCrashTimestamp(context))
        assertTrue(files.first().readText().contains("Crash #$total"))
    }

    @Test
    fun `abnormal exit filter accepts crashes and ANRs and ignores normal exits`() {
        assertTrue(CrashLogRepository.isAbnormalExit(ApplicationExitInfo.REASON_CRASH, 0, null))
        assertTrue(CrashLogRepository.isAbnormalExit(ApplicationExitInfo.REASON_CRASH_NATIVE, 11, null))
        assertTrue(CrashLogRepository.isAbnormalExit(ApplicationExitInfo.REASON_ANR, 0, null))
        assertTrue(CrashLogRepository.isAbnormalExit(ApplicationExitInfo.REASON_LOW_MEMORY, 0, null))
        assertTrue(CrashLogRepository.isAbnormalExit(ApplicationExitInfo.REASON_OTHER, 1, null))

        assertFalse(CrashLogRepository.isAbnormalExit(ApplicationExitInfo.REASON_EXIT_SELF, 0, null))
        assertFalse(CrashLogRepository.isAbnormalExit(ApplicationExitInfo.REASON_USER_REQUESTED, 0, null))
        assertFalse(CrashLogRepository.isAbnormalExit(ApplicationExitInfo.REASON_OTHER, 0, null))
        assertFalse(
            CrashLogRepository.isAbnormalExit(
                ApplicationExitInfo.REASON_OTHER,
                0,
                "cached idle & background restricted",
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
            )
        )
        assertFalse(
            CrashLogRepository.isAbnormalExit(
                ApplicationExitInfo.REASON_OTHER,
                0,
                "too many empty",
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
            )
        )
        assertTrue(
            CrashLogRepository.isAbnormalExit(
                ApplicationExitInfo.REASON_OTHER,
                0,
                "killed while service active",
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE
            )
        )
    }

    @Test
    fun `saves process exit info including trace`() {
        val file = CrashLogRepository.saveProcessExit(
            context = context,
            timestamp = 1_700_000_010_000L,
            reason = ApplicationExitInfo.REASON_ANR,
            status = 0,
            importance = 100,
            processName = context.packageName,
            pssKb = 42_000L,
            rssKb = 68_000L,
            description = "Input dispatching timed out",
            trace = "main tid=1 Blocked"
        )

        assertTrue(file.exists())
        val content = file.readText()
        assertTrue(content.contains("PROCESS EXIT (ANR)"))
        assertTrue(content.contains("Input dispatching timed out"))
        assertTrue(content.contains("main tid=1 Blocked"))
        assertEquals(1, CrashLogRepository.getCrashLogCount(context))
    }

    @Test
    fun `records service events capped at max lines and includes them in export report`() {
        val total = CrashLogRepository.MAX_EVENT_LINES + 15
        for (i in 1..total) {
            CrashLogRepository.recordServiceEvent(context, "event_$i", nowMillis = 1_700_000_000_000L + i)
        }

        assertEquals(0, CrashLogRepository.getCrashLogCount(context))
        assertTrue(CrashLogRepository.hasAnyLogs(context))

        val report = CrashLogRepository.buildExportReport(context, includeLogcat = false)
        assertTrue(report.contains("ACCESSIBILITY SERVICE EVENTS"))
        assertTrue(report.contains("event_$total"))
        assertFalse(report.contains("event_1\n"))
    }

    @Test
    fun `writeExportFileToCache creates readable report and clearAllLogs removes everything`() {
        CrashLogRepository.saveUncaughtException(
            context = context,
            thread = Thread.currentThread(),
            throwable = NullPointerException("test npe"),
            nowMillis = 1_700_000_050_000L
        )
        CrashLogRepository.recordServiceEvent(context, "onServiceConnected", nowMillis = 1_700_000_049_000L)

        val exportFile = CrashLogRepository.writeExportFileToCache(context, nowMillis = 1_700_000_060_000L)
        assertTrue(exportFile.exists())
        val text = exportFile.readText()
        assertTrue(text.contains("Dechainer Diagnostic & Crash Report"))
        assertTrue(text.contains("NullPointerException: test npe"))
        assertTrue(text.contains("onServiceConnected"))

        CrashLogRepository.clearAllLogs(context)
        assertEquals(0, CrashLogRepository.getCrashLogCount(context))
        assertFalse(CrashLogRepository.hasAnyLogs(context))
        assertFalse(exportFile.exists())
    }
}
