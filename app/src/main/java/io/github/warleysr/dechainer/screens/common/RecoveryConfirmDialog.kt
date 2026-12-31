package io.github.warleysr.dechainer.screens.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.warleysr.dechainer.R
import io.github.warleysr.dechainer.security.SecurityManager

@Composable
fun RecoveryConfirmDialog(
    onConfirm: (String) -> Boolean,
    onDismiss: () -> Unit
) {
    var code by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    if (SecurityManager.isSessionActive()) {
        onConfirm(code)
        return
    }

    val context = LocalContext.current
    val shuffleKeyboard = remember { SecurityManager.isShuffleKeyboardEnabled(context) }

    if (shuffleKeyboard) {
        ShuffleKeyboardRecoveryDialog(
            onConfirm = onConfirm,
            onDismiss = onDismiss
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.enter_recovery_code)) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { input ->
                            val clean = input.uppercase().filter { it in 'A'..'Z' }.take(16)
                            code = clean
                            isError = false
                        },
                        label = { Text(stringResource(R.string.recovery_code_hint)) },
                        isError = isError,
                        supportingText = {
                            if (isError) {
                                Text(
                                    stringResource(R.string.invalid_recovery_code),
                                    color = MaterialTheme.colorScheme.error
                                )
                            } else {
                                Text("${code.length}/16")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = code.length == 16,
                    onClick = {
                        if (!onConfirm(code)) {
                            isError = true
                        }
                    }
                ) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

/** All uppercase letters that can appear in the recovery passphrase. */
private val ALPHABET = ('A'..'Z').toList()

/**
 * Builds a shuffled list of all 26 uppercase letters without consulting the stored recovery code,
 * ensuring the keypad layout cannot leak any information about the expected characters.
 */
private fun buildShuffledAlphabet(): List<Char> = ALPHABET.shuffled()

/**
 * Recovery dialog that presents a full 26-letter shuffled keyboard.
 * The entire keyboard reshuffles after every tap without depending on the recovery code.
 */
@Composable
private fun ShuffleKeyboardRecoveryDialog(
    onConfirm: (String) -> Boolean,
    onDismiss: () -> Unit
) {
    var code by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    var keys by remember { mutableStateOf(buildShuffledAlphabet()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.enter_recovery_code)) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Progress indicator
                Text(
                    text = "${code.length}/16",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isError)
                        MaterialTheme.colorScheme.error
                    else
                        MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (isError) {
                    Text(
                        text = stringResource(R.string.invalid_recovery_code),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                // Full 26-letter shuffled grid (4 rows of 6 + 1 centered row of 2)
                val rows = remember(keys) { keys.chunked(6) }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (rowLetters in rows) {
                        val missing = 6 - rowLetters.size
                        val leadingSpacers = missing / 2
                        val trailingSpacers = missing - leadingSpacers
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            repeat(leadingSpacers) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                            for (letter in rowLetters) {
                                OutlinedButton(
                                    onClick = {
                                        if (code.length < 16) {
                                            code += letter
                                            isError = false
                                            keys = buildShuffledAlphabet()
                                        }
                                    },
                                    modifier = Modifier.weight(1f).aspectRatio(1f),
                                    contentPadding = PaddingValues(0.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline
                                    )
                                ) {
                                    Text(
                                        text = letter.toString(),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                            repeat(trailingSpacers) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Backspace button
                if (code.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            code = code.dropLast(1)
                            isError = false
                            keys = buildShuffledAlphabet()
                        }
                    ) {
                        Text(stringResource(R.string.shuffle_keyboard_backspace))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = code.length == 16,
                onClick = {
                    if (!onConfirm(code))
                        isError = true
                }
            ) { Text(stringResource(R.string.confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
