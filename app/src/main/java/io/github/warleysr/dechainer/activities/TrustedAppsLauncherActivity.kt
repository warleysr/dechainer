package io.github.warleysr.dechainer.activities

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.lifecycleScope
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.TrustedApps
import io.github.warleysr.dechainer.data.TrustedAppsPause
import io.github.warleysr.dechainer.ui.theme.DechainerBackdrop
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import io.github.warleysr.dechainer.ui.theme.DechainerTheme
import io.github.warleysr.dechainer.ui.theme.glassBarColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.graphics.Color
import io.github.warleysr.dechainer.utils.labelOrPackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "Trusted apps" home-screen entry: lists the trusted apps and opens the chosen one with the
 * Accessibility Service paused before launch. Needs no code: it can only open apps already on the list.
 * Its icon and label don't identify Déchaîner, so it stays visible while the calendar disguise is on.
 */
@OptIn(ExperimentalMaterial3Api::class)
class TrustedAppsLauncherActivity : ComponentActivity() {

    private class TrustedApp(val packageName: String, val label: String, val icon: Bitmap)

    private fun loadApps(): List<TrustedApp> = TrustedApps.getPackages(this).mapNotNull { pkg ->
        val icon = runCatching { packageManager.getApplicationIcon(pkg).toBitmap() }.getOrNull() ?: return@mapNotNull null
        TrustedApp(pkg, packageManager.labelOrPackage(pkg), icon)
    }.sortedBy { it.label.lowercase() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // Icons and labels come from the package manager, so they load off the main thread.
            val apps by produceState<List<TrustedApp>?>(initialValue = null) {
                value = withContext(Dispatchers.IO) { loadApps() }
            }
            DechainerTheme {
                DechainerBackdrop {
                Scaffold(
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    topBar = {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = glassBarColor(),
                                scrolledContainerColor = glassBarColor()
                            ),
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        painterResource(R.drawable.ic_notification_trusted_apps),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(stringResource(R.string.trusted_apps_launcher_label))
                                }
                            }
                        )
                    }
                ) { padding ->
                    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                        Text(
                            stringResource(R.string.trusted_apps_launcher_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                        if (apps?.isEmpty() == true) {
                            Text(stringResource(R.string.trusted_apps_empty), modifier = Modifier.padding(16.dp))
                        }
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(apps.orEmpty(), key = { it.packageName }) { app ->
                                val bitmap = remember(app.packageName) { app.icon.asImageBitmap() }
                                DechainerCard(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { open(app.packageName) }
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Image(bitmap, contentDescription = null, modifier = Modifier.size(40.dp))
                                        Spacer(Modifier.width(14.dp))
                                        Text(app.label, style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }

    private fun open(packageName: String) {
        lifecycleScope.launch {
            when (TrustedAppsPause.pauseAndLaunch(applicationContext, packageName)) {
                TrustedAppsPause.Result.STARTED -> finish()
                TrustedAppsPause.Result.COOLDOWN -> {
                    val seconds = (TrustedAppsPause.cooldownRemainingMillis(applicationContext) + 999) / 1000
                    toast(getString(R.string.trusted_apps_cooldown_active, seconds))
                }
                TrustedAppsPause.Result.NOT_ALLOWED -> toast(getString(R.string.trusted_apps_failed))
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
