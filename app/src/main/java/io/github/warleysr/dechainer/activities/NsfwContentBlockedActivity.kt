package io.github.warleysr.dechainer.activities

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NoAdultContent
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.VisualBlockingTrigger
import io.github.warleysr.dechainer.screens.common.TriggerReveal
import io.github.warleysr.dechainer.ui.theme.DechainerBackdrop
import io.github.warleysr.dechainer.ui.theme.DechainerTheme
import io.github.warleysr.dechainer.ui.theme.LocalDechainerThemeStyle

class NsfwContentBlockedActivity : ComponentActivity() {

    companion object {
        /** How long the app was suspended for, in minutes; 0 when it wasn't suspended at all. */
        const val EXTRA_SUSPENDED_MINUTES = "suspendedMinutes"
    }

    private var suspendedMinutes by mutableIntStateOf(0)
    private var trigger by mutableStateOf<VisualBlockingTrigger?>(null)
    private var eventVersion by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyIntent(intent)

        setContent {
            DechainerTheme {
                NsfwContentBlockedScreen(
                    suspendedMinutes = suspendedMinutes,
                    trigger = trigger,
                    eventVersion = eventVersion,
                    onClose = { finishAfterTransition() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
    }

    private fun applyIntent(intent: Intent) {
        suspendedMinutes = intent.getIntExtra(EXTRA_SUSPENDED_MINUTES, 0)
        trigger = VisualBlockingTrigger.from(intent)
        eventVersion++
    }
}

/**
 * The visual-blocking block screen: what happened, optionally what triggered it (tap to show),
 * and Close pinned at the bottom so it's always last.
 */
@Composable
fun NsfwContentBlockedScreen(
    suspendedMinutes: Int = 0,
    trigger: VisualBlockingTrigger? = null,
    eventVersion: Int = 0,
    onClose: () -> Unit
) {
    var revealed by rememberSaveable(eventVersion) { mutableStateOf(false) }
    val style = LocalDechainerThemeStyle.current
    DechainerBackdrop {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = if (style.isLiquidGlass) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.errorContainer
        }
    ) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp)) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val visibleHeight = maxHeight
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = visibleHeight).padding(vertical = 24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.NoAdultContent, contentDescription = null, modifier = Modifier.size(64.dp))
                        Spacer(Modifier.height(16.dp))
                        Text(
                            stringResource(R.string.nsfw_content_blocked),
                            style = MaterialTheme.typography.headlineMedium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            if (suspendedMinutes > 0) stringResource(R.string.nsfw_content_blocked_suspended, suspendedMinutes)
                            else stringResource(R.string.nsfw_content_blocked_description),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        if (trigger != null) {
                            Spacer(Modifier.height(24.dp))
                            TriggerReveal(trigger, revealed, onToggle = { revealed = !revealed })
                        }
                    }
                }
            }
            Button(onClick = onClose, modifier = Modifier.padding(bottom = 16.dp).fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.close))
            }
        }
    }
    }
}
