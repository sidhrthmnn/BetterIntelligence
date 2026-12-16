package com.betterintelligence.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.betterintelligence.cloud.CloudProviderId

internal data class CloudChatConsent(
    val provider: CloudProviderId,
    val model: String,
    val endpoint: String
)

internal data class ClientCloudConsent(
    val appName: String,
    val packageName: String,
    val provider: CloudProviderId,
    val model: String,
    val endpoint: String,
    val backup: Boolean = false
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
                    "The provider's privacy and billing terms apply. Connected apps stay on this device " +
                    "unless you explicitly assign a cloud model to an app."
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

@Composable
internal fun ClientCloudConsentDialog(
    consent: ClientCloudConsent,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (consent.backup) "Allow cloud backup for ${consent.appName}?" else "Use cloud AI for ${consent.appName}?") },
        text = {
            Text(
                (if (consent.backup) "If the primary model fails before replying, " else "") +
                    "BI will send text requests from ${consent.appName} and any permitted app context to " +
                    "${consent.provider.displayName} (${consent.model}) at ${consent.endpoint}. " +
                    "BI won’t add saved memories. Provider privacy and billing terms apply."

            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm_client_cloud")) {
                Text("Enable for app")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
