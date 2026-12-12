package io.github.warleysr.dechainer.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveUsageTrackerTest {

    private val groups = mapOf(
        "com.google.android.youtube" to "media",
        "com.instagram.android" to "media",
        "com.spotify.music" to "audio"
    )
    private val groupIdFor: (String) -> String? = { groups[it] }

    @Test
    fun foregroundAndBackgroundSameApp_doesNotDoubleCount() {
        val tracker = ActiveUsageTracker()
        val yt = "com.google.android.youtube"

        tracker.setForeground(yt, nowMs = 1_000L, groupIdFor = groupIdFor)
        val delta1 = tracker.setBackgroundMedia(setOf(yt), nowMs = 6_000L, groupIdFor = groupIdFor)
        assertEquals(5_000L, delta1.elapsedMs)
        assertEquals(setOf(yt), delta1.activePackages)
        assertEquals(setOf("media"), delta1.activeGroupIds)

        // While both foreground and background media are active for YouTube, live usage is 1x.
        assertEquals(4_000L, tracker.liveMillisForApp(yt, nowMs = 10_000L))
        assertEquals(4_000L, tracker.liveMillisForGroup(setOf(yt, "com.instagram.android"), nowMs = 10_000L))

        val delta2 = tracker.flush(nowMs = 16_000L, groupIdFor = groupIdFor)
        assertEquals(10_000L, delta2.elapsedMs)
        assertEquals(setOf(yt), delta2.activePackages)
        assertEquals(setOf("media"), delta2.activeGroupIds)
    }

    @Test
    fun twoAppsInSameGroupSimultaneously_countsGroupOnceAndEachAppOnce() {
        val tracker = ActiveUsageTracker()
        val yt = "com.google.android.youtube"
        val ig = "com.instagram.android"
        val appTotals = mutableMapOf<String, Long>()
        val groupTotals = mutableMapOf<String, Long>()

        fun apply(delta: ActiveUsageTracker.UsageDelta) {
            if (delta.isEmpty) return
            delta.activePackages.forEach { appTotals[it] = (appTotals[it] ?: 0L) + delta.elapsedMs }
            delta.activeGroupIds.forEach { groupTotals[it] = (groupTotals[it] ?: 0L) + delta.elapsedMs }
        }

        // t=0: YouTube starts playing in background
        apply(tracker.setBackgroundMedia(setOf(yt), nowMs = 0L, groupIdFor = groupIdFor))
        // t=10s: User opens Instagram in foreground while YouTube keeps playing
        apply(tracker.setForeground(ig, nowMs = 10_000L, groupIdFor = groupIdFor))
        // Check live group time at t=15s: should be 5s (not 10s!)
        assertEquals(5_000L, tracker.liveMillisForGroup(setOf(yt, ig), nowMs = 15_000L))
        // t=25s: User leaves Instagram
        apply(tracker.setForeground(null, nowMs = 25_000L, groupIdFor = groupIdFor))
        // t=40s: User pauses YouTube
        apply(tracker.setBackgroundMedia(emptySet(), nowMs = 40_000L, groupIdFor = groupIdFor))

        assertEquals(40_000L, appTotals[yt])
        assertEquals(15_000L, appTotals[ig])
        // Group total must equal total wall-clock time at least one member was active: 40s, NOT 55s.
        assertEquals(40_000L, groupTotals["media"])
    }

    @Test
    fun screenOffKeepsCountingBackgroundMediaWithoutGap() {
        val tracker = ActiveUsageTracker()
        val yt = "com.google.android.youtube"
        var totalYt = 0L

        tracker.setForeground(yt, nowMs = 1_000L, groupIdFor = groupIdFor)
        totalYt += tracker.setBackgroundMedia(setOf(yt), nowMs = 11_000L, groupIdFor = groupIdFor).elapsedMs
        // Screen turns off at t=21s: foreground becomes null, background media continues
        totalYt += tracker.setForeground(null, nowMs = 21_000L, groupIdFor = groupIdFor).elapsedMs
        assertEquals(setOf(yt), tracker.backgroundOnlyPackages())
        // User pauses from lock screen at t=51s
        totalYt += tracker.setBackgroundMedia(emptySet(), nowMs = 51_000L, groupIdFor = groupIdFor).elapsedMs

        assertEquals(50_000L, totalYt)
        assertEquals(0L, tracker.liveMillisForApp(yt, nowMs = 60_000L))
    }

    @Test
    fun pausedMediaDoesNotAccumulateTime() {
        val tracker = ActiveUsageTracker()
        val yt = "com.google.android.youtube"

        tracker.setBackgroundMedia(setOf(yt), nowMs = 1_000L, groupIdFor = groupIdFor)
        val deltaPlay = tracker.setBackgroundMedia(emptySet(), nowMs = 6_000L, groupIdFor = groupIdFor)
        assertEquals(5_000L, deltaPlay.elapsedMs)

        // Paused for 1 hour (3,600,000ms), then resumes
        val deltaWhilePaused = tracker.setBackgroundMedia(setOf(yt), nowMs = 3_606_000L, groupIdFor = groupIdFor)
        assertTrue(deltaWhilePaused.isEmpty)

        val deltaAfterResume = tracker.setBackgroundMedia(emptySet(), nowMs = 3_616_000L, groupIdFor = groupIdFor)
        assertEquals(10_000L, deltaAfterResume.elapsedMs)
    }

    @Test
    fun clearFlushesAndResetsAllState() {
        val tracker = ActiveUsageTracker()
        val yt = "com.google.android.youtube"
        val sp = "com.spotify.music"

        tracker.setForeground(yt, nowMs = 1_000L, groupIdFor = groupIdFor)
        tracker.setBackgroundMedia(setOf(sp), nowMs = 1_000L, groupIdFor = groupIdFor)
        val delta = tracker.clear(nowMs = 11_000L, groupIdFor = groupIdFor)

        assertEquals(10_000L, delta.elapsedMs)
        assertEquals(setOf(yt, sp), delta.activePackages)
        assertEquals(setOf("media", "audio"), delta.activeGroupIds)
        assertTrue(tracker.activePackages().isEmpty())
        assertEquals(ActiveUsageTracker.NO_CHECKPOINT, tracker.lastCheckpointMs)
    }
}
