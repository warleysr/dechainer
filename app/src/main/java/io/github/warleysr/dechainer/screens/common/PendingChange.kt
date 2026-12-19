package io.github.warleysr.dechainer.screens.common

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
import java.time.DayOfWeek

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

fun isLooserRestrictions(current: android.os.Bundle, new: android.os.Bundle): Boolean {
    for (key in current.keySet()) {
        val oldVal = current.get(key)
        val newVal = if (new.containsKey(key)) new.get(key) else null
        when (oldVal) {
            is Boolean -> {
                if (oldVal && newVal != true) return true
            }
            is String -> {
                if (oldVal.isNotEmpty() && (newVal as? String).isNullOrEmpty()) return true
            }
            is Number -> {
                if (oldVal.toLong() != 0L && (newVal == null || (newVal as? Number)?.toLong() == 0L)) return true
            }
            is Array<*> -> {
                val newSet = (newVal as? Array<*>)?.toSet() ?: emptySet()
                if (!newSet.containsAll(oldVal.toSet())) return true
            }
            is android.os.Bundle -> {
                if (newVal !is android.os.Bundle || isLooserRestrictions(oldVal, newVal)) return true
            }
        }
    }
    return false
}

fun isLooserSet(old: Set<String>, new: Set<String>) = !new.containsAll(old)
