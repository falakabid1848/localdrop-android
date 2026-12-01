package org.localsend.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.localsend.android.data.FileStorageHelper
import org.localsend.android.network.PendingIncomingPrompt
import org.localsend.android.network.PinChallenge
import org.localsend.android.protocol.TransferDirection
import org.localsend.android.protocol.TransferProgress
import org.localsend.android.protocol.TransferStatus

@Composable
fun IncomingTransferDialog(
    prompt: PendingIncomingPrompt,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    val req = prompt.request
    AlertDialog(
        onDismissRequest = onDecline,
        title = {
            Column {
                Text(
                    text = "${req.senderInfo.alias} wants to share",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${req.senderInfo.deviceModel ?: req.senderInfo.deviceType.name} • ${req.senderIp}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${req.files.size} item(s) • ${FileStorageHelper.formatBytes(req.totalBytes)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                req.files.take(4).forEach { file ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.Description,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.preview ?: file.fileName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = FileStorageHelper.formatBytes(file.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                if (req.files.size > 4) {
                    Text(
                        text = "+ ${req.files.size - 4} more file(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onAccept) { Text("Accept") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDecline) { Text("Decline") }
        }
    )
}

@Composable
fun TransferProgressDialog(
    progress: TransferProgress,
    onCancelSend: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val isFinished = progress.status == TransferStatus.COMPLETED ||
        progress.status == TransferStatus.FAILED ||
        progress.status == TransferStatus.CANCELLED

    AlertDialog(
        onDismissRequest = { if (isFinished) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (progress.status) {
                    TransferStatus.COMPLETED -> Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    TransferStatus.FAILED -> Icon(
                        Icons.Rounded.Error,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    else -> Unit
                }
                if (progress.status == TransferStatus.COMPLETED || progress.status == TransferStatus.FAILED) {
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = when (progress.status) {
                        TransferStatus.WAITING_ACCEPTANCE -> "Waiting for ${progress.peerAlias}..."
                        TransferStatus.COMPLETED -> if (progress.direction == TransferDirection.SENDING) "Sent!" else "Received!"
                        TransferStatus.FAILED -> "Transfer Failed"
                        TransferStatus.CANCELLED -> "Cancelled"
                        else -> if (progress.direction == TransferDirection.SENDING) {
                            "Sending to ${progress.peerAlias}"
                        } else {
                            "Receiving from ${progress.peerAlias}"
                        }
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (progress.currentFileName.isNotBlank() && progress.status != TransferStatus.COMPLETED) {
                    Text(
                        text = progress.currentFileName,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (progress.status == TransferStatus.WAITING_ACCEPTANCE) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${progress.completedFiles}/${progress.totalFiles} • ${FileStorageHelper.formatBytes(progress.bytesTransferred)} / ${FileStorageHelper.formatBytes(progress.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (progress.speedBytesPerSec > 0 && progress.status == TransferStatus.IN_PROGRESS) {
                        Text(
                            text = "${FileStorageHelper.formatBytes(progress.speedBytesPerSec)}/s",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (progress.errorMessage != null) {
                    Text(
                        text = progress.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (progress.status == TransferStatus.COMPLETED && progress.receivedTexts.isNotEmpty()) {
                    val combinedText = progress.receivedTexts.joinToString("\n\n")
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = combinedText,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            TextButton(onClick = { clipboard.setText(AnnotatedString(combinedText)) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copy Text")
                            }
                        }
                    }
                }

                if (progress.status == TransferStatus.COMPLETED && progress.savedFileUris.isNotEmpty()) {
                    Text(
                        text = "Saved to Downloads/LocalSend",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (progress.savedFileUris.size == 1) {
                        val (fileName, uri) = progress.savedFileUris.first()
                        if (uri != null) {
                            OutlinedButton(
                                onClick = { FileStorageHelper.openFileUri(context, uri, fileName = fileName) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open File")
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { FileStorageHelper.openDownloadsFolder(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("View in Downloads")
                    }
                }
            }
        },
        confirmButton = {
            if (isFinished) {
                Button(onClick = onDismiss) { Text("Done") }
            } else if (progress.direction == TransferDirection.SENDING) {
                OutlinedButton(onClick = onCancelSend) { Text("Cancel") }
            }
        }
    )
}

@Composable
fun PinChallengeDialog(
    challenge: PinChallenge,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("PIN Required") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter the transfer PIN for ${challenge.peer.alias}.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("PIN") },
                    singleLine = true,
                    isError = challenge.invalidAttempt,
                    modifier = Modifier.fillMaxWidth()
                )
                if (challenge.invalidAttempt) {
                    Text(
                        text = "Incorrect PIN. Please try again.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(pin) },
                enabled = pin.isNotBlank()
            ) {
                Text("Send")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
