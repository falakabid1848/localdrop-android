package org.localsend.android.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.localsend.android.ads.AdConfig
import org.localsend.android.ads.AdMobNativeAdCard
import org.localsend.android.data.FileStorageHelper
import org.localsend.android.protocol.DeviceSettings
import org.localsend.android.protocol.TransferHistoryItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistorySettingsScreen(
    settings: DeviceSettings,
    history: List<TransferHistoryItem>,
    canRequestAds: Boolean,
    isPrivacyOptionsRequired: Boolean,
    isRewardedAdReady: Boolean,
    onUpdateAlias: (String) -> Unit,
    onToggleQuickSave: (Boolean) -> Unit,
    onToggleHttps: (Boolean) -> Unit,
    onUpdatePort: (Int) -> Unit,
    onUpdatePin: (String) -> Unit,
    onToggleSaveToDownloads: (Boolean) -> Unit,
    onToggleSaveMediaToGallery: (Boolean) -> Unit,
    onPickSaveFolder: () -> Unit,
    onClearSaveFolder: () -> Unit,
    onWatchRewardedAd: () -> Unit,
    onShowPrivacyOptions: () -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var showAliasDialog by remember { mutableStateOf(false) }
    var showPortDialog by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "Settings & History",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
        }

        // Settings Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    SettingRowItem(
                        title = "Device Name (Alias)",
                        subtitle = settings.alias,
                        onClick = { showAliasDialog = true },
                        trailing = {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit alias", modifier = Modifier.size(18.dp))
                        }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SettingSwitchItem(
                        title = "Quick Save",
                        subtitle = "Auto-accept incoming files without prompt",
                        checked = settings.quickSave,
                        onCheckedChange = onToggleQuickSave
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SettingSwitchItem(
                        title = "Encryption (HTTPS)",
                        subtitle = "TLS self-signed certificate (recommended)",
                        checked = settings.useHttps,
                        onCheckedChange = onToggleHttps
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SettingRowItem(
                        title = "Transfer PIN",
                        subtitle = if (settings.pin.isEmpty()) "None" else "••••",
                        onClick = { showPinDialog = true },
                        trailing = {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit PIN", modifier = Modifier.size(18.dp))
                        }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SettingRowItem(
                        title = "Port",
                        subtitle = "${settings.port} (Default: 53317)",
                        onClick = { showPortDialog = true },
                        trailing = {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit port", modifier = Modifier.size(18.dp))
                        }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SettingSwitchItem(
                        title = "Save Photos & Videos to Gallery",
                        subtitle = "Save received images/videos to Pictures & Movies (Photos app)",
                        checked = settings.saveMediaToGallery,
                        onCheckedChange = onToggleSaveMediaToGallery
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SettingRowItem(
                        title = "Files Save Folder",
                        subtitle = settings.customSaveFolderLabel ?: if (settings.saveToDownloads) {
                            "Downloads/LocalSend (Default)"
                        } else {
                            "App Storage"
                        },
                        onClick = onPickSaveFolder,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (settings.customSaveFolderUri != null) {
                                    TextButton(onClick = onClearSaveFolder) {
                                        Text("Reset")
                                    }
                                }
                                Icon(Icons.Rounded.FolderOpen, contentDescription = "Choose folder", modifier = Modifier.size(18.dp))
                            }
                        }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SettingSwitchItem(
                        title = "Save to Downloads/LocalSend",
                        subtitle = "Fallback when no custom folder is selected",
                        checked = settings.saveToDownloads,
                        onCheckedChange = onToggleSaveToDownloads
                    )
                }
            }
        }

        // History Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Transfer History",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (history.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }
        }

        if (history.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No transfers yet. Files and texts you send or receive will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            items(history, key = { it.id }) { item ->
                HistoryRowCard(
                    item = item,
                    onCopyText = { text -> clipboard.setText(AnnotatedString(text)) }
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (settings.isAdFree) "Ad-Free Mode Active" else "Remove Ads for 24 Hours",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (settings.isAdFree) {
                                    "Thank you for supporting LocalDrop!"
                                } else {
                                    "Watch an optional short rewarded video to hide ads for 24 hours."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (!settings.isAdFree) {
                        Button(
                            onClick = onWatchRewardedAd,
                            enabled = isRewardedAdReady,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (isRewardedAdReady) "Watch Rewarded Video" else "Loading Rewarded Video...")
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    if (isPrivacyOptionsRequired) {
                        SettingRowItem(
                            title = "Ad Privacy Options",
                            subtitle = "Manage your GDPR / consent preferences",
                            onClick = onShowPrivacyOptions,
                            trailing = {
                                Icon(Icons.Rounded.PrivacyTip, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    SettingRowItem(
                        title = "Privacy Policy & Data Safety",
                        subtitle = "Offline Wi-Fi transfers • No cloud uploads",
                        onClick = { showPrivacyDialog = true },
                        trailing = {
                            Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    )
                }
            }
        }

        item {
            AdMobNativeAdCard(
                canRequestAds = canRequestAds,
                isAdFree = settings.isAdFree
            )
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "LocalSend Protocol v2.0 • Free & Open-Source Compatible",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy & Data Safety") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "• File & Text Transfers: 100% offline over your local Wi-Fi network. LocalSend never uploads your files or messages to any external server.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "• Advertising (AdMob): Google Mobile Ads may use your device Advertising ID to show native and rewarded ads, subject to your consent preferences.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "• Permissions: Wi-Fi/Multicast for peer discovery, Storage/Media for saving received files, and Notifications for background transfer status.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    showPrivacyDialog = false
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AdConfig.PRIVACY_POLICY_URL)))
                    }
                }) {
                    Text("View Policy")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPrivacyDialog = false }) { Text("Close") }
            }
        )
    }

    if (showAliasDialog) {
        SingleValueDialog(
            title = "Device Name",
            initialValue = settings.alias,
            label = "Alias",
            onDismiss = { showAliasDialog = false },
            onConfirm = {
                onUpdateAlias(it)
                showAliasDialog = false
            }
        )
    }

    if (showPortDialog) {
        SingleValueDialog(
            title = "Server Port",
            initialValue = settings.port.toString(),
            label = "Port (1024–65535)",
            keyboardType = KeyboardType.Number,
            onDismiss = { showPortDialog = false },
            onConfirm = {
                it.toIntOrNull()?.let(onUpdatePort)
                showPortDialog = false
            }
        )
    }

    if (showPinDialog) {
        SingleValueDialog(
            title = "Transfer PIN",
            initialValue = settings.pin,
            label = "Leave blank to disable PIN",
            allowEmpty = true,
            onDismiss = { showPinDialog = false },
            onConfirm = {
                onUpdatePin(it)
                showPinDialog = false
            }
        )
    }
}

@Composable
private fun SettingRowItem(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
private fun SettingSwitchItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun HistoryRowCard(
    item: TransferHistoryItem,
    onCopyText: (String) -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (item.isIncoming) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                contentDescription = null,
                tint = if (item.isIncoming) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.textPreview ?: item.fileNames.joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${if (item.isIncoming) "From" else "To"} ${item.peerAlias} • ${FileStorageHelper.formatBytes(item.totalBytes)} • ${formatter.format(Date(item.timestampMs))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.textPreview != null) {
                IconButton(onClick = { onCopyText(item.textPreview) }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy text")
                }
            }
        }
    }
}

@Composable
private fun SingleValueDialog(
    title: String,
    initialValue: String,
    label: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    allowEmpty: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = allowEmpty || value.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
