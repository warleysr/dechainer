package io.github.warleysr.dechainer.screens.common

import android.os.Bundle
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.warleysr.dechainer.models.SessionLimit
import io.github.warleysr.dechainer.models.TimeLimit
import io.github.warleysr.dechainer.models.TimeWindow
import io.github.warleysr.dechainer.models.TimeWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.time.DayOfWeek
import java.util.Locale

/** A new restriction only takes effect after a few seconds in which the user can still undo it. */
object PendingChange {
    const val UNDO_WINDOW_SECONDS = 5
    const val UNDO_WINDOW_MS = UNDO_WINDOW_SECONDS * 1000L

    /** Hosted by the main Scaffold. */
    val snackbarHost = SnackbarHostState()

    var remainingSeconds by mutableIntStateOf(UNDO_WINDOW_SECONDS)
        private set

    private var messageFormatter by mutableStateOf<(Int) -> String>({ "" })

    val currentMessage: String
        get() = messageFormatter(remainingSeconds)

    // App-wide scope: the screen that started the change may be gone before the delay ends.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var countdownJob: Job? = null

    fun schedule(
        messageForSeconds: (Int) -> String,
        undoLabel: String,
        onUndo: (() -> Unit)? = null,
        action: () -> Unit
    ) {
        // Dismissing a showing snackbar commits its change right away, so changes never overlap.
        countdownJob?.cancel()
        snackbarHost.currentSnackbarData?.dismiss()
        messageFormatter = messageForSeconds
        remainingSeconds = UNDO_WINDOW_SECONDS
        val initialMessage = messageForSeconds(UNDO_WINDOW_SECONDS)

        scope.launch {
            val ticker = launch {
                for (sec in UNDO_WINDOW_SECONDS downTo 1) {
                    remainingSeconds = sec
                    delay(1000L)
                }
            }
            countdownJob = ticker
            val result = try {
                withTimeoutOrNull(UNDO_WINDOW_MS) {
                    snackbarHost.showSnackbar(initialMessage, undoLabel, duration = SnackbarDuration.Indefinite)
                }
            } finally {
                ticker.cancel()
            }
            if (result == SnackbarResult.ActionPerformed) onUndo?.invoke() else action()
        }
    }
}

// 0 means "no limit".
private fun cap(minutes: Int) = if (minutes == 0) Int.MAX_VALUE else minutes

fun isLooserLimit(old: TimeLimit, new: TimeLimit) =
    DayOfWeek.entries.any { cap(new.minutesFor(it)) > cap(old.minutesFor(it)) }

/**
 * Loosening a session limit means: disabling an active limit, increasing max session duration,
 * or decreasing the mandatory cooldown duration on any day of the week.
 */
fun isLooserSessionLimit(old: SessionLimit, new: SessionLimit): Boolean =
    DayOfWeek.entries.any { day ->
        val oldCfg = old.forDay(day)
        val newCfg = new.forDay(day)
        if (!oldCfg.isSet) return@any false
        if (!newCfg.isSet) return@any true
        newCfg.maxMinutes > oldCfg.maxMinutes || newCfg.cooldownMinutes < oldCfg.cooldownMinutes
    }

/** Windows are the *allowed* periods and an empty list means always allowed: loosening is allowing a minute that wasn't. */
fun isLooserWindows(old: List<TimeWindow>, new: List<TimeWindow>): Boolean {
    fun allowed(windows: List<TimeWindow>, minute: Int) = windows.isEmpty() || windows.any { it.contains(minute) }
    return (0 until 1440).any { allowed(new, it) && !allowed(old, it) }
}

fun isLooserWindows(old: TimeWindows, new: TimeWindows): Boolean =
    DayOfWeek.entries.any { day ->
        isLooserWindows(old.windowsFor(day), new.windowsFor(day))
    }

private sealed interface PolicyRule {
    /**
     * Returns true only when transitioning from [oldVal] to [newVal] is a known
     * tightening (or an equivalent representation of the same setting).
     * Any other transition fails closed and is treated as loosening.
     */
    fun isKnownNonLoosening(oldVal: Any?, newVal: Any?): Boolean

    data class BooleanStrict(val strictValue: Boolean) : PolicyRule {
        override fun isKnownNonLoosening(oldVal: Any?, newVal: Any?): Boolean =
            newVal is Boolean && newVal == strictValue
    }

    /**
     * Policy whose valid values have a strictness ranking (higher rank = stricter).
     * Values are normalized from Int/Long/String (case-insensitive) so Int `1` and String `"1"`
     * compare identically.
     */
    data class Ordered(
        val ranks: Map<String, Int>,
        val defaultRank: Int = 0
    ) : PolicyRule {
        override fun isKnownNonLoosening(oldVal: Any?, newVal: Any?): Boolean {
            val oldNorm = if (oldVal == null) null else normalizeScalar(oldVal) ?: return false
            val newNorm = if (newVal == null) null else normalizeScalar(newVal) ?: return false
            if (oldNorm != null && oldNorm !in ranks) return false
            if (newNorm != null && newNorm !in ranks) return false
            if (oldNorm != null && newNorm != null && oldNorm == newNorm) return true
            val oldRank = if (oldNorm == null) defaultRank else ranks.getValue(oldNorm)
            val newRank = if (newNorm == null) defaultRank else ranks.getValue(newNorm)
            return newRank > oldRank
        }
    }

    /** Adding entries tightens; removing any entry loosens. */
    data object Blocklist : PolicyRule {
        override fun isKnownNonLoosening(oldVal: Any?, newVal: Any?): Boolean {
            val oldSet = parseStringList(oldVal) ?: return false
            val newSet = parseStringList(newVal) ?: return false
            return newSet.containsAll(oldSet)
        }
    }

    /** Removing entries tightens; adding any entry loosens. */
    data object Allowlist : PolicyRule {
        override fun isKnownNonLoosening(oldVal: Any?, newVal: Any?): Boolean {
            val oldSet = parseStringList(oldVal) ?: return false
            val newSet = parseStringList(newVal) ?: return false
            return oldSet.containsAll(newSet)
        }
    }
}

private val KNOWN_POLICY_RULES: Map<String, PolicyRule> = buildMap {
    fun register(key: String, rule: PolicyRule) {
        put(key.lowercase(Locale.ROOT), rule)
    }

    // Boolean policies where true is the stricter side
    register("ForceGoogleSafeSearch", PolicyRule.BooleanStrict(strictValue = true))
    register("ForceSafeSearch", PolicyRule.BooleanStrict(strictValue = true))
    register("ForceYouTubeSafetyMode", PolicyRule.BooleanStrict(strictValue = true))
    register("SafeBrowsingEnabled", PolicyRule.BooleanStrict(strictValue = true))
    register("DisableSafeBrowsingProceedAnyway", PolicyRule.BooleanStrict(strictValue = true))
    register("DeveloperToolsDisabled", PolicyRule.BooleanStrict(strictValue = true))
    register("BlockThirdPartyCookies", PolicyRule.BooleanStrict(strictValue = true))
    register("DisableScreenshots", PolicyRule.BooleanStrict(strictValue = true))

    // Boolean policies where false is the stricter side
    register("AllowDeletingBrowserHistory", PolicyRule.BooleanStrict(strictValue = false))
    register("IncognitoEnabled", PolicyRule.BooleanStrict(strictValue = false))
    register("BrowserGuestModeEnabled", PolicyRule.BooleanStrict(strictValue = false))
    register("BrowserAddPersonEnabled", PolicyRule.BooleanStrict(strictValue = false))
    register("AllowDinosaurEasterEgg", PolicyRule.BooleanStrict(strictValue = false))
    register("EditBookmarksEnabled", PolicyRule.BooleanStrict(strictValue = false))
    register("AllowFileSelectionDialogs", PolicyRule.BooleanStrict(strictValue = false))

    // Choice / numeric policies with known strictness ordering
    // IncognitoModeAvailability: 0 = available (default), 1 = disabled (strictest), 2 = forced
    register(
        "IncognitoModeAvailability",
        PolicyRule.Ordered(ranks = mapOf("0" to 0, "1" to 1, "2" to 0), defaultRank = 0)
    )
    // ForceYouTubeRestrict: 0 = off (default), 1 = moderate, 2 = strict
    register(
        "ForceYouTubeRestrict",
        PolicyRule.Ordered(ranks = mapOf("0" to 0, "1" to 1, "2" to 2), defaultRank = 0)
    )
    // SafeSitesFilterBehavior: 0 = do not filter (default), 1 = filter adult sites
    register(
        "SafeSitesFilterBehavior",
        PolicyRule.Ordered(ranks = mapOf("0" to 0, "1" to 1), defaultRank = 0)
    )
    // SafeBrowsingProtectionLevel: 0 = off, unset = standard (unlocked), 1 = standard (locked), 2 = enhanced
    register(
        "SafeBrowsingProtectionLevel",
        PolicyRule.Ordered(ranks = mapOf("0" to 0, "1" to 2, "2" to 3), defaultRank = 1)
    )
    // DnsOverHttpsMode: "off" prevents bypassing Android Private DNS
    register(
        "DnsOverHttpsMode",
        PolicyRule.Ordered(ranks = mapOf("off" to 1, "automatic" to 0, "secure" to 0), defaultRank = 0)
    )
    // DeveloperToolsAvailability: 0 = disallow on policy extensions, 1 = allow (default), 2 = never allow
    register(
        "DeveloperToolsAvailability",
        PolicyRule.Ordered(ranks = mapOf("0" to 0, "1" to 0, "2" to 1), defaultRank = 0)
    )
    // DownloadRestrictions: 0 = none, 4 = malicious, 1 = dangerous, 2 = potentially dangerous, 3 = all
    register(
        "DownloadRestrictions",
        PolicyRule.Ordered(ranks = mapOf("0" to 0, "4" to 1, "1" to 2, "2" to 3, "3" to 4), defaultRank = 0)
    )
    // DefaultPopupsSetting: 1 = allow, 2 = block all
    register(
        "DefaultPopupsSetting",
        PolicyRule.Ordered(ranks = mapOf("1" to 0, "2" to 1), defaultRank = 0)
    )

    // Blocklist policies
    register("URLBlocklist", PolicyRule.Blocklist)
    register("URLBlacklist", PolicyRule.Blocklist)
    register("ExtensionInstallBlocklist", PolicyRule.Blocklist)
    register("ExtensionInstallBlacklist", PolicyRule.Blocklist)
    register("JavaScriptBlockedForUrls", PolicyRule.Blocklist)
    register("PopupsBlockedForUrls", PolicyRule.Blocklist)
    register("NotificationsBlockedForUrls", PolicyRule.Blocklist)

    // Allowlist policies
    register("URLAllowlist", PolicyRule.Allowlist)
    register("URLWhitelist", PolicyRule.Allowlist)
    register("ExtensionInstallAllowlist", PolicyRule.Allowlist)
    register("ExtensionInstallWhitelist", PolicyRule.Allowlist)
    register("SafeBrowsingAllowlistDomains", PolicyRule.Allowlist)
    register("SafeBrowsingWhitelistDomains", PolicyRule.Allowlist)
    register("JavaScriptAllowedForUrls", PolicyRule.Allowlist)
    register("PopupsAllowedForUrls", PolicyRule.Allowlist)
    register("NotificationsAllowedForUrls", PolicyRule.Allowlist)
}

private fun normalizeScalar(value: Any): String? = when (value) {
    is String -> value.trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
    is Byte, is Short, is Int, is Long -> value.toString()
    else -> null
}

private fun parseStringList(value: Any?): Set<String>? = when (value) {
    null -> emptySet()
    is Array<*> -> if (value.all { it is String }) value.map { it as String }.toSet() else null
    is String -> {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) null
        else try {
            val arr = JSONArray(trimmed)
            val result = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.get(i)
                if (item !is String) return null
                result.add(item)
            }
            result
        } catch (_: Exception) {
            null
        }
    }
    else -> null
}

@Suppress("DEPRECATION")
private fun restrictionValuesEqual(a: Any?, b: Any?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    return when {
        a is Bundle && b is Bundle ->
            a.keySet() == b.keySet() && a.keySet().all { key ->
                restrictionValuesEqual(a.get(key), b.get(key))
            }
        a is Array<*> && b is Array<*> ->
            a.size == b.size && a.indices.all { i -> restrictionValuesEqual(a[i], b[i]) }
        a is BooleanArray && b is BooleanArray -> a.contentEquals(b)
        a is ByteArray && b is ByteArray -> a.contentEquals(b)
        a is ShortArray && b is ShortArray -> a.contentEquals(b)
        a is IntArray && b is IntArray -> a.contentEquals(b)
        a is LongArray && b is LongArray -> a.contentEquals(b)
        a is FloatArray && b is FloatArray -> a.contentEquals(b)
        a is DoubleArray && b is DoubleArray -> a.contentEquals(b)
        a is CharArray && b is CharArray -> a.contentEquals(b)
        else -> a == b
    }
}

/**
 * Fail-closed comparison of managed app restrictions.
 * Any added, modified, or removed policy is treated as loosening unless it matches a known
 * tightening (or equivalent representation) in [KNOWN_POLICY_RULES].
 */
@Suppress("DEPRECATION")
fun isLooserRestrictions(current: Bundle, new: Bundle): Boolean {
    val allKeys = current.keySet() + new.keySet()
    for (key in allKeys) {
        val oldVal = if (current.containsKey(key)) current.get(key) else null
        val newVal = if (new.containsKey(key)) new.get(key) else null
        if (restrictionValuesEqual(oldVal, newVal)) continue

        val rule = KNOWN_POLICY_RULES[key.lowercase(Locale.ROOT)]
        if (rule == null || !rule.isKnownNonLoosening(oldVal, newVal)) {
            return true
        }
    }
    return false
}

fun isLooserSet(old: Set<String>, new: Set<String>) = !new.containsAll(old)
