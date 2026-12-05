package io.github.warleysr.dechainer.screens.setup

import android.content.Intent
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.data.ProfileChoices
import io.github.warleysr.dechainer.utils.labelOrPackage
import kotlin.system.exitProcess

@Composable
fun SetupStepCard(
    text: String,
    buttonText: String,
    buttonIcon: ImageVector,
    onClick: () -> Unit,
    loading: Boolean = false
) {
    ElevatedCard(Modifier.padding(8.dp)) {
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
    val appName = remember(ownerPackage) { context.packageManager.labelOrPackage(ownerPackage) }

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

/**
 * Lists the profiles that may stay alongside Déchaîner, says what still reaches them and what doesn't, and
 * asks once for all of them: keep them (after confirming), or remove some in Android's Settings first.
 * Nothing is pre-selected and the app never removes a profile; the list refreshes on return.
 */
@Composable
fun ProfileChoiceCard(profiles: List<ProfileChoices.Profile>, onKeepAll: () -> Unit) {
    var understood by remember { mutableStateOf(false) }

    ElevatedCard(Modifier.padding(8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.profiles_choice_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.profiles_choice_desc), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            CoverageLine(Icons.Outlined.CheckCircle, MaterialTheme.colorScheme.primary, R.string.profiles_choice_applies)
            CoverageLine(Icons.Outlined.Cancel, MaterialTheme.colorScheme.error, R.string.profiles_choice_not_applies)

            profiles.forEach { profile ->
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text(profileTitle(profile), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    profileDescription(profile),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text(
                stringResource(R.string.profiles_choice_no_return),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    DechainerApplication.getInstance().startActivity(
                        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.profiles_remove_in_settings)) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { understood = !understood }
            ) {
                Checkbox(checked = understood, onCheckedChange = { understood = it })
                Text(stringResource(R.string.profiles_keep_understood))
            }
            OutlinedButton(enabled = understood, onClick = onKeepAll, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.profiles_keep_all))
            }
        }
    }
}

@Composable
private fun CoverageLine(icon: ImageVector, tint: Color, @StringRes textRes: Int) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(textRes), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun profileTitle(profile: ProfileChoices.Profile): String = when (profile.kind) {
    ProfileChoices.Kind.MANAGED -> stringResource(R.string.profiles_kind_managed, profile.name)
    ProfileChoices.Kind.CLONE -> stringResource(R.string.profiles_kind_clone, profile.name)
}

/**
 * Label of the app running a managed profile: its package name if the label can't be read, "an unknown
 * app" if it isn't known.
 */
@Composable
private fun adminLabel(profile: ProfileChoices.Profile): String {
    val pkg = profile.adminPackage ?: return stringResource(R.string.profiles_admin_unknown)
    return remember(pkg) { DechainerApplication.getInstance().packageManager.labelOrPackage(pkg) }
}

@Composable
private fun profileDescription(profile: ProfileChoices.Profile): String = when (profile.kind) {
    ProfileChoices.Kind.MANAGED -> stringResource(R.string.profiles_run_by, adminLabel(profile))
    ProfileChoices.Kind.CLONE -> stringResource(R.string.profiles_recommend_clone)
}
