package com.example.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.cloud.CloudProviderId

internal data class CloudChatConsent(
    val provider: CloudProviderId,
    val model: String,
    val endpoint: String
)

@Composable
internal fun CloudChatConsentDialog(
    selection: CloudChatConsent,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Use cloud chat?") },
        text = {
            Text(
                "Better Intelligence chat will send your messages, recent conversation history, and " +
                    "attachments you submit to ${selection.provider.displayName} at ${selection.endpoint}. " +
                    "If you enable web search, the provider may also use its search partners. " +
                    "The provider's privacy and billing terms apply. Saved memory notes and connected-app " +
                    "requests stay on this device. Cloud chat stays active until you switch back to local."
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm_cloud_chat")) {
                Text("Enable cloud chat")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
