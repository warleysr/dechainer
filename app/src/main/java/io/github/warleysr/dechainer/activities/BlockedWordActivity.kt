package io.github.warleysr.dechainer.activities

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NoAdultContent
import androidx.compose.material.icons.outlined.RemoveRedEye
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.ui.theme.DechainerBackdrop
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import io.github.warleysr.dechainer.ui.theme.DechainerTheme

class BlockedWordActivity : ComponentActivity() {

    companion object {
        /** How long the app was suspended for, in minutes; 0 when it wasn't suspended. */
        const val EXTRA_SUSPENDED_MINUTES = "suspendedMinutes"
    }

    private var forbiddenWord by mutableStateOf("")
    private var suspendedMinutes by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyIntent(intent)

        setContent {
            DechainerTheme {
                BlockedWordActivity(
                    forbiddenWord = forbiddenWord,
                    suspendedMinutes = suspendedMinutes,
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
        forbiddenWord = intent.getStringExtra("word").orEmpty()
        suspendedMinutes = intent.getIntExtra(EXTRA_SUSPENDED_MINUTES, 0)
    }
}

@Composable
fun BlockedWordActivity(
    forbiddenWord: String,
    suspendedMinutes: Int = 0,
    onClose: () -> Unit
) {
    var showWordBlurred by remember { mutableStateOf(true) }
    DechainerBackdrop {
        Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            DechainerCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.NoAdultContent,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(64.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(stringResource(R.string.blocked_word), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        if (suspendedMinutes > 0) {
                            stringResource(R.string.blocked_word_suspended, suspendedMinutes)
                        } else {
                            stringResource(R.string.blocked_word_description)
                        },
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            forbiddenWord,
                            Modifier.blur(if (showWordBlurred) 8.dp else 0.dp),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        IconButton(onClick = { showWordBlurred = !showWordBlurred }) {
                            Icon(Icons.Outlined.RemoveRedEye, null)
                        }
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(onClick = onClose) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        }
    }
}