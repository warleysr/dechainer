package io.github.warleysr.dechainer.activities

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.ui.theme.DechainerBackdrop
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import io.github.warleysr.dechainer.ui.theme.DechainerTheme
import io.github.warleysr.dechainer.ui.theme.LocalDechainerThemeStyle
import kotlinx.coroutines.delay

class SessionLimitActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: ""
        val sessionMinutes = intent.getIntExtra(EXTRA_SESSION_MINUTES, 0)
        val cooldownUntilMs = intent.getLongExtra(EXTRA_COOLDOWN_UNTIL_MS, 0L)

        setContent {
            DechainerTheme {
                SessionLimitScreen(
                    appName = appName,
                    sessionMinutes = sessionMinutes,
                    cooldownUntilMs = cooldownUntilMs,
                    onClose = { finishAfterTransition() }
                )
            }
        }
    }

    companion object {
        const val EXTRA_APP_NAME = "appName"
        const val EXTRA_SESSION_MINUTES = "sessionMinutes"
        const val EXTRA_COOLDOWN_UNTIL_MS = "cooldownUntilMs"
    }
}

private fun formatCooldown(remainingMs: Long): String {
    val totalSeconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

@Composable
fun SessionLimitScreen(
    appName: String,
    sessionMinutes: Int,
    cooldownUntilMs: Long,
    onClose: () -> Unit
) {
    var remainingMs by remember(cooldownUntilMs) {
        mutableLongStateOf((cooldownUntilMs - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    LaunchedEffect(cooldownUntilMs) {
        if (cooldownUntilMs <= 0L) return@LaunchedEffect
        while (true) {
            val left = (cooldownUntilMs - System.currentTimeMillis()).coerceAtLeast(0L)
            remainingMs = left
            if (left <= 0L) {
                onClose()
                break
            }
            delay(500L)
        }
    }

    val description = if (cooldownUntilMs > 0L && remainingMs > 0L) {
        stringResource(R.string.session_limit_cooldown_description, sessionMinutes, appName, formatCooldown(remainingMs))
    } else {
        stringResource(R.string.session_limit_reached_description, sessionMinutes, appName)
    }

    val countdownText = if (cooldownUntilMs > 0L && remainingMs > 0L) formatCooldown(remainingMs) else null

    val style = LocalDechainerThemeStyle.current
    if (style.isLiquidGlass) {
        DechainerBackdrop {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                DechainerCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.HourglassTop,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            stringResource(R.string.session_limit_reached_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            description,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        if (countdownText != null) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                countdownText,
                                style = MaterialTheme.typography.displayMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(onClick = onClose) {
                            Text(stringResource(R.string.close))
                        }
                    }
                }
            }
        }
        return
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Default.HourglassTop, contentDescription = null, modifier = Modifier.size(64.dp))
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                stringResource(R.string.session_limit_reached_title),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                description,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge
            )
            if (countdownText != null) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    countdownText,
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(32.dp))
            Button(onClick = onClose) {
                Text(stringResource(R.string.close))
            }
        }
    }
}
