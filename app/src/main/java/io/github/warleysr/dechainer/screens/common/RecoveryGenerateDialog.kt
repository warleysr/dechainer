package io.github.warleysr.dechainer.screens.common

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.warleysr.dechainer.ui.theme.DechainerBackdrop

@Composable
fun RecoveryGenerateDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        DechainerBackdrop {
            RecoveryCodeWizard(
                onFinish = onConfirm,
                onCancel = onDismiss,
                replacing = true,
                modifier = Modifier.safeDrawingPadding()
            )
        }
    }
}
