package io.github.warleysr.dechainer.screens.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.warleysr.dechainer.utils.westernDigits

/**
 * Label + numeric text field row used by "suspend app" escalation settings. Commits changes on
 * focus loss or keyboard 'Done'.
 */
@Composable
fun NumberSettingField(
    label: String,
    supportingText: String,
    value: Int,
    onValueCommit: (newValue: Int, onCancel: () -> Unit) -> Unit
) {
    var textFieldValue by remember(value) { mutableStateOf(value.toString()) }
    val focusManager = LocalFocusManager.current

    val commit = {
        val parsed = textFieldValue.toIntOrNull() ?: 0
        if (parsed >= 1 && parsed != value) {
            onValueCommit(parsed) {
                textFieldValue = value.toString()
            }
        } else {
            textFieldValue = value.toString()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(supportingText, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
            value = textFieldValue,
            onValueChange = { typed ->
                val newValue = typed.westernDigits()
                if (newValue.all { it.isDigit() } && newValue.length <= 4) {
                    textFieldValue = newValue
                }
            },
            modifier = Modifier
                .width(96.dp)
                .padding(start = 8.dp)
                .onFocusChanged { focusState ->
                    if (!focusState.isFocused && textFieldValue != value.toString()) {
                        commit()
                    }
                },
            textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    commit()
                    focusManager.clearFocus()
                }
            ),
            singleLine = true
        )
    }
}
