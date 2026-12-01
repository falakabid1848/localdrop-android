package org.localsend.android.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.localsend.android.LocalSendApp
import org.localsend.android.data.FileStorageHelper
import org.localsend.android.protocol.OutgoingItem
import org.localsend.android.protocol.PeerDevice
import java.util.UUID

enum class AppTab {
    RECEIVE,
    SEND,
    SETTINGS
}

class LocalSendViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LocalSendApp
    private val coordinator = app.coordinator
    private val settingsRepo = app.settingsRepository
    private val discovery = app.discoveryEngine

    val settings = settingsRepo.settings
    val history = settingsRepo.history
    val peers = discovery.peers
    val isScanning = discovery.isScanning
    val serverRunning = coordinator.serverRunning
    val localIp = coordinator.localIp
    val incomingPrompt = coordinator.incomingPrompt
    val transferProgress = coordinator.transferProgress
    val pinChallenge = coordinator.pinChallenge
    val webSharedItems = coordinator.webSharedItems
    val canRequestAds = app.consentManager.canRequestAds
    val isPrivacyOptionsRequired = app.consentManager.isPrivacyOptionsRequired
    val isRewardedAdReady = app.rewardedAdManager.isAdReady

    private val _selectedTab = MutableStateFlow(AppTab.RECEIVE)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _selectedItems = MutableStateFlow<List<OutgoingItem>>(emptyList())
    val selectedItems: StateFlow<List<OutgoingItem>> = _selectedItems.asStateFlow()

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
        coordinator.refreshLocalIp()
    }

    fun addFileUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val newItems = uris.map { uri ->
            val meta = FileStorageHelper.inspectUri(app, uri)
            OutgoingItem.FileItem(
                id = UUID.randomUUID().toString(),
                uri = uri,
                fileName = meta.fileName,
                sizeBytes = meta.sizeBytes,
                mimeType = meta.mimeType
            )
        }
        _selectedItems.value = _selectedItems.value + newItems
    }

    fun addTextItem(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val item = OutgoingItem.TextItem(
            id = UUID.randomUUID().toString(),
            text = trimmed
        )
        _selectedItems.value = _selectedItems.value + item
    }

    fun removeOutgoingItem(id: String) {
        _selectedItems.value = _selectedItems.value.filterNot { it.id == id }
    }

    fun clearOutgoingItems() {
        _selectedItems.value = emptyList()
        coordinator.clearWebSharedItems()
    }

    fun startWebShare() {
        coordinator.refreshLocalIp()
        coordinator.setWebSharedItems(_selectedItems.value)
    }

    fun stopWebShare() {
        coordinator.clearWebSharedItems()
    }

    fun sendToPeer(peer: PeerDevice, pin: String? = null) {
        val items = _selectedItems.value
        if (items.isEmpty()) return
        coordinator.sendItems(peer, items, pin)
    }

    fun submitPin(pin: String) {
        val challenge = pinChallenge.value ?: return
        coordinator.sendItems(challenge.peer, challenge.items, pin)
    }

    fun dismissPinChallenge() = coordinator.dismissPinChallenge()

    fun respondToIncoming(accept: Boolean) = coordinator.respondToIncoming(accept)

    fun dismissTransferProgress() = coordinator.dismissTransferProgress()

    fun cancelActiveSend() = coordinator.cancelActiveSend()

    fun refreshDiscovery() {
        coordinator.refreshLocalIp()
        discovery.refreshNow()
    }

    fun scanSubnet() {
        coordinator.refreshLocalIp()
        discovery.scanSubnet()
    }

    fun connectByIp(ip: String, port: Int, onResult: (PeerDevice?) -> Unit) {
        viewModelScope.launch {
            val peer = discovery.connectByIp(ip, port)
            onResult(peer)
        }
    }

    fun updateAlias(alias: String) {
        val trimmed = alias.trim()
        if (trimmed.isEmpty()) return
        settingsRepo.updateSettings { it.copy(alias = trimmed) }
        discovery.refreshNow()
    }

    fun toggleQuickSave(enabled: Boolean) {
        settingsRepo.updateSettings { it.copy(quickSave = enabled) }
    }

    fun toggleHttps(enabled: Boolean) {
        settingsRepo.updateSettings { it.copy(useHttps = enabled) }
        coordinator.restartServer()
    }

    fun updatePort(port: Int) {
        if (port !in 1024..65535) return
        settingsRepo.updateSettings { it.copy(port = port) }
        coordinator.restartServer()
    }

    fun updatePin(pin: String) {
        settingsRepo.updateSettings { it.copy(pin = pin.trim()) }
    }

    fun toggleSaveToDownloads(enabled: Boolean) {
        settingsRepo.updateSettings { it.copy(saveToDownloads = enabled) }
    }

    fun toggleSaveMediaToGallery(enabled: Boolean) {
        settingsRepo.updateSettings { it.copy(saveMediaToGallery = enabled) }
    }

    fun setCustomSaveFolder(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { app.contentResolver.takePersistableUriPermission(treeUri, flags) }
        val label = FileStorageHelper.extractFolderLabel(treeUri)
        settingsRepo.updateSettings {
            it.copy(
                customSaveFolderUri = treeUri.toString(),
                customSaveFolderLabel = label
            )
        }
    }

    fun clearCustomSaveFolder() {
        settingsRepo.updateSettings {
            it.copy(
                customSaveFolderUri = null,
                customSaveFolderLabel = null
            )
        }
    }

    fun clearHistory() {
        settingsRepo.clearHistory()
    }

    fun grantAdFree24Hours() {
        val until = System.currentTimeMillis() + 24L * 60 * 60 * 1000
        settingsRepo.updateSettings { it.copy(adFreeUntilMs = until) }
    }

    fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (streamUri != null) {
                    addFileUris(listOf(streamUri))
                    _selectedTab.value = AppTab.SEND
                } else if (!sharedText.isNullOrBlank()) {
                    addTextItem(sharedText)
                    _selectedTab.value = AppTab.SEND
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) {
                    addFileUris(uris)
                    _selectedTab.value = AppTab.SEND
                }
            }
        }
    }
}
