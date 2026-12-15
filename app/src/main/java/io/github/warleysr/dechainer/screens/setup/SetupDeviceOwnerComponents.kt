package io.github.warleysr.dechainer.screens.setup

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.ui.theme.DechainerCard
import kotlin.system.exitProcess

@Composable
fun SetupStepCard(
    text: String,
    buttonText: String,
    buttonIcon: ImageVector,
    onClick: () -> Unit,
    loading: Boolean = false
) {
    DechainerCard(Modifier.padding(8.dp)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(bottom = 16.dp)
            )
            TextButton(
                onClick = onClick,
                enabled = !loading
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(buttonIcon, null)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(buttonText)
                }
            }
        }
    }
}

@Composable
fun CommandResultDialog(
    result: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
        title = {
            Text(stringResource(R.string.command_result))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                SelectionContainer {
                    Text(
                        text = result,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    )
}

@Composable
fun AccountWarningDialog(
    accounts: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    getAppName: (String) -> String
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val intent = Intent(Settings.ACTION_SYNC_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                DechainerApplication.getInstance().startActivity(intent)
            }) { Text(stringResource(R.string.remove_accounts)) }
        },
        text = {
            Column {
                Text(stringResource(R.string.no_account_allowed))
                Spacer(Modifier.height(8.dp))
                accounts.forEach {
                    Text(getAppName(it.first), fontWeight = FontWeight.Bold)
                }
            }
        }
    )
}

@Composable
fun UserWarningDialog(extraUsers: List<String>) {
    AlertDialog(
        onDismissRequest = { },
        confirmButton = {
            TextButton(onClick = {
                val intent = Intent("android.settings.USER_SETTINGS").apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                DechainerApplication.getInstance().startActivity(intent)
            }) { Text(stringResource(R.string.remove_users)) }
        },
        text = {
            Column {
                Text(stringResource(R.string.extra_users_description))
                Spacer(Modifier.height(8.dp))
                extraUsers.forEach {
                    Text(it, fontWeight = FontWeight.Bold)
                }
            }
        }
    )
}

@Composable
fun ExistingOwnerDialog(
    ownerPackage: String,
) {
    val context = DechainerApplication.getInstance()
    val appName = remember(ownerPackage) {
        try {
            val packageManager = context.packageManager
            val appInfo = packageManager.getApplicationInfo(ownerPackage, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            ownerPackage
        }
    }

    AlertDialog(
        onDismissRequest = { },
        confirmButton = {
            TextButton(
                onClick = { exitProcess(0) }
            ) { Text(stringResource(R.string.close)) }
        },
        text = {
            Column {
                Text(stringResource(R.string.already_owner))
                Spacer(Modifier.height(8.dp))
                Text(appName, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun AdbSetupDialog(
    adbCommand: String,
    adbBypassCommands: String,
    diagnostics: String,
    isHeadlessUnsupportedVersion: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    fun copyText(label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, context.getString(R.string.copied_to_clipboard), Toast.LENGTH_SHORT).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
        title = {
            Text(stringResource(R.string.setup_via_adb_title))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isHeadlessUnsupportedVersion) {
                    Text(
                        text = stringResource(R.string.setup_adb_hsum_unsupported_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Text(
                    text = stringResource(R.string.setup_via_adb_description),
                    style = MaterialTheme.typography.bodyMedium
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = adbCommand,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                TextButton(onClick = { copyText("ADB command", adbCommand) }) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.setup_adb_copy_command))
                }

                Text(
                    text = stringResource(R.string.setup_adb_bypass_description),
                    style = MaterialTheme.typography.bodySmall
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = adbBypassCommands,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                TextButton(onClick = { copyText("ADB bypass commands", adbBypassCommands) }) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.setup_adb_copy_bypass))
                }

                HorizontalDivider()

                Text(
                    text = stringResource(R.string.setup_diagnostics_title),
                    style = MaterialTheme.typography.labelLarge
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = diagnostics,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                TextButton(onClick = { copyText("Diagnostics", diagnostics) }) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.setup_diagnostics_copy))
                }
            }
        }
    )
}
