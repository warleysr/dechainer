package io.github.warleysr.dechainer.screens.tabs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.models.SessionLimit
import io.github.warleysr.dechainer.models.SessionLimitConfig
import io.github.warleysr.dechainer.screens.common.DurationStyle
import io.github.warleysr.dechainer.screens.common.durationText
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

@Composable
fun sessionLimitSummary(limit: SessionLimit, compact: Boolean = false): String {
    if (!limit.isPerDay) {
        val maxText = durationText(limit.daily.maxMinutes.toLong(), if (compact) DurationStyle.COMPACT else DurationStyle.SHORT)
        return if (limit.daily.cooldownMinutes > 0) {
            val cdText = durationText(limit.daily.cooldownMinutes.toLong(), if (compact) DurationStyle.COMPACT else DurationStyle.SHORT)
            stringResource(R.string.session_limit_summary_with_cooldown, maxText, cdText)
        } else {
            maxText
        }
    }
    val today = limit.today()
    return when {
        compact && today.isSet -> {
            val maxText = durationText(today.maxMinutes.toLong(), DurationStyle.COMPACT)
            stringResource(R.string.time_limit_today, maxText)
        }
        compact -> stringResource(R.string.time_limit_none_today_short)
        today.isSet -> {
            val maxText = durationText(today.maxMinutes.toLong(), DurationStyle.SHORT)
            val summary = if (today.cooldownMinutes > 0) {
                val cdText = durationText(today.cooldownMinutes.toLong(), DurationStyle.SHORT)
                stringResource(R.string.session_limit_summary_with_cooldown, maxText, cdText)
            } else maxText
            stringResource(R.string.time_limit_varies_today, summary)
        }
        else -> stringResource(R.string.time_limit_none_today)
    }
}

class SessionLimitEditorState(initial: SessionLimit) {
    var perDay by mutableStateOf(initial.isPerDay)
    var dailyMaxMinutes by mutableIntStateOf(if (initial.isPerDay) initial.today().maxMinutes else initial.daily.maxMinutes)
    var dailyCooldownMinutes by mutableIntStateOf(if (initial.isPerDay) initial.today().cooldownMinutes else initial.daily.cooldownMinutes)
    var selectedDay by mutableStateOf(LocalDate.now().dayOfWeek)

    val weeklyConfigs = mutableStateListOf(*DayOfWeek.entries.map { initial.forDay(it) }.toTypedArray())

    val currentConfig: SessionLimitConfig
        get() = if (perDay) weeklyConfigs[selectedDay.ordinal] else SessionLimitConfig(dailyMaxMinutes, dailyCooldownMinutes)

    fun setCurrentMaxMinutes(minutes: Int) {
        val safe = minutes.coerceAtLeast(0)
        if (perDay) {
            val cur = weeklyConfigs[selectedDay.ordinal]
            weeklyConfigs[selectedDay.ordinal] = cur.copy(maxMinutes = safe)
        } else {
            dailyMaxMinutes = safe
        }
    }

    fun setCurrentCooldownMinutes(minutes: Int) {
        val safe = minutes.coerceAtLeast(0)
        if (perDay) {
            val cur = weeklyConfigs[selectedDay.ordinal]
            weeklyConfigs[selectedDay.ordinal] = cur.copy(cooldownMinutes = safe)
        } else {
            dailyCooldownMinutes = safe
        }
    }

    fun changePerDay(enabled: Boolean) {
        if (enabled && weeklyConfigs.distinct().size <= 1) {
            val base = SessionLimitConfig(dailyMaxMinutes, dailyCooldownMinutes)
            weeklyConfigs.indices.forEach { weeklyConfigs[it] = base }
        }
        perDay = enabled
    }

    fun toSessionLimit(): SessionLimit =
        if (perDay) SessionLimit.perDay(weeklyConfigs.toList())
        else SessionLimit.daily(dailyMaxMinutes, dailyCooldownMinutes)
}

@Composable
fun rememberSessionLimitEditorState(initial: SessionLimit) = remember { SessionLimitEditorState(initial) }

@Composable
fun SessionLimitEditor(state: SessionLimitEditorState) {
    val locale = Locale.getDefault()
    val orderedDays = remember(locale) {
        val first = WeekFields.of(locale).firstDayOfWeek
        (0L until 7L).map { first.plus(it) }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.session_limit_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { state.changePerDay(!state.perDay) }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.time_limit_per_day),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(checked = state.perDay, onCheckedChange = { state.changePerDay(it) })
        }

        if (state.perDay) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                orderedDays.forEach { day ->
                    val cfg = state.weeklyConfigs[day.ordinal]
                    val sub = if (cfg.isSet) durationText(cfg.maxMinutes.toLong(), DurationStyle.COMPACT) else "—"
                    DayChip(
                        label = day.getDisplayName(TextStyle.SHORT, locale).trimEnd('.'),
                        subtext = sub,
                        selected = day == state.selectedDay,
                        onClick = { state.selectedDay = day },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.session_max_duration_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        key(state.perDay, state.selectedDay, "max") {
            DurationWheels(
                minutes = state.currentConfig.maxMinutes,
                onChange = { state.setCurrentMaxMinutes(it) },
                maxHours = 12
            )
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))

        Text(
            stringResource(R.string.session_cooldown_duration_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        key(state.perDay, state.selectedDay, "cd") {
            DurationWheels(
                minutes = state.currentConfig.cooldownMinutes,
                onChange = { state.setCurrentCooldownMinutes(it) },
                maxHours = 12
            )
        }

        Spacer(Modifier.height(12.dp))
        val cfg = state.currentConfig
        val dayPrefix = if (state.perDay) {
            state.selectedDay.getDisplayName(TextStyle.FULL, locale).replaceFirstChar { it.titlecase(locale) } + ": "
        } else ""
        if (!cfg.isSet) {
            Text(dayPrefix + stringResource(R.string.none), style = MaterialTheme.typography.labelSmall)
        } else {
            val maxText = formatLimitMinutes(cfg.maxMinutes)
            val summary = if (cfg.cooldownMinutes > 0) {
                stringResource(R.string.session_limit_summary_with_cooldown, maxText, formatLimitMinutes(cfg.cooldownMinutes))
            } else {
                maxText
            }
            Text(
                dayPrefix + summary,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
