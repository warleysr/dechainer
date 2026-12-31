package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.viewmodels.BlockedWordsViewModel
import io.github.warleysr.dechainer.viewmodels.VisualBlockingViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QuarantineManagerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        context.getSharedPreferences(QuarantineManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun makeRatingInfo(
        packageName: String = "com.example.chat",
        contentRating: String? = "Rated 14+",
        descriptors: List<String> = listOf("Users Interact"),
        applicationCategory: String? = "COMMUNICATION"
    ): AppRatingInfo = AppRatingInfo(
        packageName = packageName,
        title = "Example Chat",
        contentRating = contentRating,
        descriptorLines = descriptors,
        descriptorsAvailable = descriptors.isNotEmpty(),
        hasExplicitContent = false,
        hasUnrestrictedInternet = false,
        applicationCategory = applicationCategory,
        hasQuarantineDescriptor = PlayStoreRatingFetcher.matchesQuarantineDescriptors(descriptors)
    )

    @Test
    fun `quarantine mode is disabled by default`() {
        assertFalse(QuarantineManager.isEnabled(context))
        val info = makeRatingInfo()
        assertFalse(QuarantineManager.quarantineIfEligible(context, info.packageName, info))
    }

    @Test
    fun `isEligible enforces non-game, rated 14+, and required descriptors`() {
        // Eligible cases
        assertTrue(QuarantineManager.isEligible(makeRatingInfo(descriptors = listOf("Users Interact")), isLocalGame = false))
        assertTrue(QuarantineManager.isEligible(makeRatingInfo(descriptors = listOf("Impacting Content")), isLocalGame = false))
        assertTrue(QuarantineManager.isEligible(makeRatingInfo(descriptors = listOf("Inappropriate Language")), isLocalGame = false))
        assertTrue(QuarantineManager.isEligible(makeRatingInfo(contentRating = "Rated 16+"), isLocalGame = false))

        // Games excluded (both Play Store category and local ApplicationInfo)
        assertFalse(QuarantineManager.isEligible(makeRatingInfo(applicationCategory = "GAME_ACTION"), isLocalGame = false))
        assertFalse(QuarantineManager.isEligible(makeRatingInfo(applicationCategory = "COMMUNICATION"), isLocalGame = true))

        // Under 14+ excluded
        assertFalse(QuarantineManager.isEligible(makeRatingInfo(contentRating = "Rated 12+"), isLocalGame = false))
        assertFalse(QuarantineManager.isEligible(makeRatingInfo(contentRating = "Rated for 3+"), isLocalGame = false))
        assertFalse(QuarantineManager.isEligible(makeRatingInfo(contentRating = null), isLocalGame = false))

        // Without any quarantine descriptor excluded
        assertFalse(QuarantineManager.isEligible(makeRatingInfo(descriptors = listOf("Mild Violence")), isLocalGame = false))
        assertFalse(QuarantineManager.isEligible(makeRatingInfo(descriptors = emptyList()), isLocalGame = false))
    }

    @Test
    fun `isGameAppInfo detects CATEGORY_GAME and FLAG_IS_GAME`() {
        val gameByCategory = ApplicationInfo().apply {
            category = ApplicationInfo.CATEGORY_GAME
        }
        assertTrue(QuarantineManager.isGameAppInfo(gameByCategory))

        @Suppress("DEPRECATION")
        val gameByFlag = ApplicationInfo().apply {
            flags = ApplicationInfo.FLAG_IS_GAME
        }
        assertTrue(QuarantineManager.isGameAppInfo(gameByFlag))

        val normalApp = ApplicationInfo().apply {
            category = ApplicationInfo.CATEGORY_SOCIAL
        }
        assertFalse(QuarantineManager.isGameAppInfo(normalApp))
    }

    @Test
    fun `quarantined app with no blocks for 48h exits quarantine and is removed from features`() {
        QuarantineManager.setEnabled(context, true)
        val pkg = "com.example.chat"
        val startMs = 1_000_000L

        assertTrue(
            QuarantineManager.quarantineIfEligible(
                context, pkg, makeRatingInfo(pkg), nowMs = startMs, nowElapsedMs = 1_000L
            )
        )
        assertTrue(QuarantineManager.isQuarantined(context, pkg))

        val visualPrefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val wordsPrefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(pkg in (visualPrefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
        assertTrue(pkg in (wordsPrefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))

        // Before 48h -> still quarantined
        val earlyExpired = QuarantineManager.expireDueQuarantines(
            context,
            nowMs = startMs + QuarantineManager.QUARANTINE_DURATION_MS - 1_000L,
            nowElapsedMs = 1_000L + QuarantineManager.QUARANTINE_DURATION_MS - 1_000L
        )
        assertTrue(earlyExpired.isEmpty())
        assertTrue(QuarantineManager.isQuarantined(context, pkg))

        // At 48h -> exits quarantine and is removed from both features
        val expired = QuarantineManager.expireDueQuarantines(
            context,
            nowMs = startMs + QuarantineManager.QUARANTINE_DURATION_MS,
            nowElapsedMs = 1_000L + QuarantineManager.QUARANTINE_DURATION_MS
        )
        assertEquals(listOf(pkg), expired)
        assertFalse(QuarantineManager.isQuarantined(context, pkg))
        assertFalse(pkg in (visualPrefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
        assertFalse(pkg in (wordsPrefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
    }

    @Test
    fun `quarantined app that triggers a block leaves quarantine and stays in features`() {
        QuarantineManager.setEnabled(context, true)
        val pkg = "com.example.unsafe"
        val startMs = 2_000_000L

        assertTrue(QuarantineManager.quarantineIfEligible(context, pkg, makeRatingInfo(pkg), nowMs = startMs))
        assertTrue(QuarantineManager.isQuarantined(context, pkg))

        // Block happens during quarantine
        assertTrue(QuarantineManager.onBlockTriggered(context, pkg))
        assertFalse(QuarantineManager.isQuarantined(context, pkg))

        // Even after 48h pass, app remains in both Visual Blocking and Active Word Blocking
        QuarantineManager.expireDueQuarantines(
            context,
            nowMs = startMs + QuarantineManager.QUARANTINE_DURATION_MS + 10_000L
        )
        val visualPrefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val wordsPrefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(pkg in (visualPrefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
        assertTrue(pkg in (wordsPrefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
    }

    @Test
    fun `expiring quarantine preserves pre-existing feature membership`() {
        QuarantineManager.setEnabled(context, true)
        val pkg = "com.example.existing"
        val visualPrefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        visualPrefs.edit().putStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, setOf(pkg)).commit()

        val startMs = 3_000_000L
        assertTrue(
            QuarantineManager.quarantineIfEligible(
                context, pkg, makeRatingInfo(pkg), nowMs = startMs, nowElapsedMs = 2_000L
            )
        )

        QuarantineManager.expireDueQuarantines(
            context,
            nowMs = startMs + QuarantineManager.QUARANTINE_DURATION_MS,
            nowElapsedMs = 2_000L + QuarantineManager.QUARANTINE_DURATION_MS
        )

        val wordsPrefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        // Was already in Visual Blocking before quarantine -> stays
        assertTrue(pkg in (visualPrefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
        // Was added to Blocked Words by quarantine -> removed
        assertFalse(pkg in (wordsPrefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
    }

    @Test
    fun `confirmQuarantine adds app permanently to visual and word blocking only when enabled`() {
        val pkg = "com.example.suspended"
        assertFalse(QuarantineManager.confirmQuarantine(context, pkg))

        QuarantineManager.setEnabled(context, true)
        assertTrue(QuarantineManager.confirmQuarantine(context, pkg))
        assertFalse(QuarantineManager.isQuarantined(context, pkg))

        val visualPrefs = context.getSharedPreferences(VisualBlockingSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val wordsPrefs = context.getSharedPreferences(BlockedWordsSettings.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(pkg in (visualPrefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
        assertTrue(pkg in (wordsPrefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))

        // Even after 48h pass, confirmed app stays in both features
        QuarantineManager.expireDueQuarantines(
            context,
            nowMs = System.currentTimeMillis() + QuarantineManager.QUARANTINE_DURATION_MS + 10_000L
        )
        assertTrue(pkg in (visualPrefs.getStringSet(VisualBlockingSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
        assertTrue(pkg in (wordsPrefs.getStringSet(BlockedWordsSettings.KEY_TARGET_PACKAGES, emptySet()) ?: emptySet()))
    }

    @Test
    fun `quarantine history tracks pending, confirmed, and released states`() {
        QuarantineManager.setEnabled(context, true)
        val pendingPkg = "com.example.pending"
        val confirmedByBlockPkg = "com.example.blocked"
        val confirmedAutoPkg = "com.example.autosuspended"

        QuarantineManager.quarantineIfEligible(
            context, pendingPkg, makeRatingInfo(pendingPkg), nowMs = 1_000L, nowElapsedMs = 5_000L
        )
        QuarantineManager.quarantineIfEligible(context, confirmedByBlockPkg, makeRatingInfo(confirmedByBlockPkg), nowMs = 2_000L)
        QuarantineManager.onBlockTriggered(context, confirmedByBlockPkg, nowMs = 3_000L)
        QuarantineManager.confirmQuarantine(context, confirmedAutoPkg, nowMs = 4_000L)

        var history = QuarantineManager.getHistory(context)
        assertEquals(3, history.size)
        assertEquals(QuarantineManager.QuarantineStatus.CONFIRMED, history.first { it.packageName == confirmedAutoPkg }.status)
        assertEquals(QuarantineManager.QuarantineStatus.CONFIRMED, history.first { it.packageName == confirmedByBlockPkg }.status)
        assertEquals(QuarantineManager.QuarantineStatus.PENDING, history.first { it.packageName == pendingPkg }.status)

        // Expire pendingPkg after 48h -> status transitions to RELEASED
        QuarantineManager.expireDueQuarantines(
            context,
            nowMs = 1_000L + QuarantineManager.QUARANTINE_DURATION_MS,
            nowElapsedMs = 5_000L + QuarantineManager.QUARANTINE_DURATION_MS
        )
        history = QuarantineManager.getHistory(context)
        assertEquals(QuarantineManager.QuarantineStatus.RELEASED, history.first { it.packageName == pendingPkg }.status)

        QuarantineManager.clearHistory(context)
        assertTrue(QuarantineManager.getHistory(context).isEmpty())
    }

    @Test
    fun `confirmQuarantine updates already-created VisualBlocking and BlockedWords ViewModels`() {
        QuarantineManager.setEnabled(context, true)
        val visualViewModel = VisualBlockingViewModel()
        val wordsViewModel = BlockedWordsViewModel()

        val pkg = "org.thunderdog.challegram"
        assertFalse(pkg in visualViewModel.targetPackages)
        assertFalse(pkg in wordsViewModel.targetPackages)

        assertTrue(QuarantineManager.confirmQuarantine(context, pkg))
        assertTrue(pkg in visualViewModel.targetPackages)
        assertTrue(pkg in wordsViewModel.targetPackages)
    }

    @Test
    fun `explicit sexual content only suspends at 18+ and quarantines at 14+ or 16+`() {
        val sexualDescriptors = listOf("Sexual Content")

        // 18+ with sexual descriptor -> suspended (hasExplicitContent = true)
        assertTrue(PlayStoreRatingFetcher.hasExplicitSexualContent("Rated 18+", sexualDescriptors))
        assertTrue(PlayStoreRatingFetcher.hasExplicitSexualContent("Rated 18+", listOf("Nudity")))
        assertTrue(PlayStoreRatingFetcher.hasExplicitSexualContent("Rated 18+", listOf("Explicit Sex")))
        assertFalse(PlayStoreRatingFetcher.hasExplicitSexualContent("Rated 18+", listOf("Users Interact")))

        // 14+ or 16+ with sexual descriptor -> not suspended, eligible for quarantine
        for (rating in listOf("Rated 14+", "Rated 16+")) {
            assertFalse(PlayStoreRatingFetcher.hasExplicitSexualContent(rating, sexualDescriptors))
            val info = makeRatingInfo(contentRating = rating, descriptors = sexualDescriptors)
            assertTrue(info.hasQuarantineDescriptor)
            assertTrue(QuarantineManager.isEligible(info, isLocalGame = false))
        }

        // Under 14+ with sexual descriptor -> neither suspended nor quarantined
        assertFalse(PlayStoreRatingFetcher.hasExplicitSexualContent("Rated 12+", sexualDescriptors))
        val info12 = makeRatingInfo(contentRating = "Rated 12+", descriptors = sexualDescriptors)
        assertFalse(QuarantineManager.isEligible(info12, isLocalGame = false))
    }

    @Test
    fun `advancing wall clock by 48h does not release quarantined app early`() {
        QuarantineManager.setEnabled(context, true)
        val pkg = "com.example.clockcheat"
        val startWall = 10_000_000L
        val startElapsed = 50_000L

        assertTrue(
            QuarantineManager.quarantineIfEligible(
                context, pkg, makeRatingInfo(pkg), nowMs = startWall, nowElapsedMs = startElapsed
            )
        )

        // Move wall clock forward by 72 hours while only 10 minutes of monotonic time passed
        val released = QuarantineManager.expireDueQuarantines(
            context,
            nowMs = startWall + 72L * 60L * 60L * 1000L,
            nowElapsedMs = startElapsed + 10L * 60L * 1000L
        )
        assertTrue(released.isEmpty())
        assertTrue(QuarantineManager.isQuarantined(context, pkg))
    }
}
