package org.localsend.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.localsend.android.data.AppUpdateChecker
import org.localsend.android.data.AppUpdatePrompt
import org.localsend.android.service.LocalSendService
import org.localsend.android.ui.AppTab
import org.localsend.android.ui.LocalSendViewModel
import org.localsend.android.ui.components.IncomingTransferDialog
import org.localsend.android.ui.components.PinChallengeDialog
import org.localsend.android.ui.components.TransferProgressDialog
import org.localsend.android.ui.screens.HistorySettingsScreen
import org.localsend.android.ui.screens.ReceiveScreen
import org.localsend.android.ui.screens.SendScreen
import org.localsend.android.ui.theme.LocalSendTheme

class MainActivity : ComponentActivity() {

    private val viewModel: LocalSendViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        LocalSendService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        startDiscoveryService()
        viewModel.handleShareIntent(intent)

        val app = application as LocalSendApp
        app.consentManager.gatherConsent(this) {
            app.rewardedAdManager.loadAd()
            app.interstitialAdManager.loadAd()
        }

        setContent {
            LocalSendTheme {
                LocalSendRootScreen(
                    viewModel = viewModel,
                    onWatchRewardedAd = {
                        app.rewardedAdManager.show(
                            activity = this,
                            onRewardEarned = { viewModel.grantAdFree24Hours() }
                        )
                    },
                    onShowInterstitialThen = { isAdFree, canRequestAds, onProceed ->
                        app.interstitialAdManager.showIfAvailable(
                            activity = this,
                            isAdFree = isAdFree,
                            canRequestAds = canRequestAds,
                            onProceed = onProceed
                        )
                    },
                    onShowPrivacyOptions = {
                        app.consentManager.showPrivacyOptionsForm(this)
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        viewModel.handleShareIntent(intent)
    }

    private fun startDiscoveryService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        LocalSendService.start(this)
    }
}

@Composable
private fun LocalSendRootScreen(
    viewModel: LocalSendViewModel,
    onWatchRewardedAd: () -> Unit,
    onShowInterstitialThen: (Boolean, Boolean, () -> Unit) -> Unit,
    onShowPrivacyOptions: () -> Unit
) {
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val serverRunning by viewModel.serverRunning.collectAsStateWithLifecycle()
    val localIp by viewModel.localIp.collectAsStateWithLifecycle()
    val selectedItems by viewModel.selectedItems.collectAsStateWithLifecycle()
    val incomingPrompt by viewModel.incomingPrompt.collectAsStateWithLifecycle()
    val transferProgress by viewModel.transferProgress.collectAsStateWithLifecycle()
    val pinChallenge by viewModel.pinChallenge.collectAsStateWithLifecycle()
    val webSharedItems by viewModel.webSharedItems.collectAsStateWithLifecycle()
    val canRequestAds by viewModel.canRequestAds.collectAsStateWithLifecycle()
    val isPrivacyOptionsRequired by viewModel.isPrivacyOptionsRequired.collectAsStateWithLifecycle()
    val isRewardedAdReady by viewModel.isRewardedAdReady.collectAsStateWithLifecycle()

    val context = LocalContext.current
    var updatePrompt by remember { mutableStateOf<AppUpdatePrompt?>(null) }

    LaunchedEffect(Unit) {
        updatePrompt = AppUpdateChecker.checkForUpdate(context)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        viewModel.addFileUris(uris)
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        viewModel.addFileUris(uris)
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.setCustomSaveFolder(uri)
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == AppTab.RECEIVE,
                    onClick = { viewModel.selectTab(AppTab.RECEIVE) },
                    icon = { Icon(Icons.Rounded.WifiTethering, contentDescription = "Receive") },
                    label = { Text("Receive") }
                )
                NavigationBarItem(
                    selected = selectedTab == AppTab.SEND,
                    onClick = { viewModel.selectTab(AppTab.SEND) },
                    icon = { Icon(Icons.Rounded.Send, contentDescription = "Send") },
                    label = { Text("Send") }
                )
                NavigationBarItem(
                    selected = selectedTab == AppTab.SETTINGS,
                    onClick = { viewModel.selectTab(AppTab.SETTINGS) },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") }
                )
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            AppTab.RECEIVE -> ReceiveScreen(
                settings = settings,
                localIp = localIp,
                serverRunning = serverRunning,
                recentHistory = history,
                canRequestAds = canRequestAds,
                isRewardedAdReady = isRewardedAdReady,
                onNavigateToSend = { viewModel.selectTab(AppTab.SEND) },
                onWatchRewardedAd = onWatchRewardedAd,
                onToggleQuickSave = viewModel::toggleQuickSave,
                onRefreshNetwork = viewModel::refreshDiscovery,
                modifier = Modifier.padding(innerPadding)
            )
            AppTab.SEND -> SendScreen(
                selectedItems = selectedItems,
                peers = peers,
                isScanning = isScanning,
                shareUrl = localIp?.let { "${settings.protocol}://$it:${settings.port}" },
                webSharingActive = webSharedItems.isNotEmpty(),
                onPickFiles = { filePicker.launch(arrayOf("*/*")) },
                onPickMedia = {
                    mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                onAddText = viewModel::addTextItem,
                onRemoveItem = viewModel::removeOutgoingItem,
                onClearItems = viewModel::clearOutgoingItems,
                onStartWebShare = {
                    onShowInterstitialThen(settings.isAdFree, canRequestAds) {
                        viewModel.startWebShare()
                    }
                },
                onStopWebShare = viewModel::stopWebShare,
                onSendToPeer = { peer ->
                    onShowInterstitialThen(settings.isAdFree, canRequestAds) {
                        viewModel.sendToPeer(peer)
                    }
                },
                onRefresh = viewModel::refreshDiscovery,
                onScanSubnet = viewModel::scanSubnet,
                onConnectByIp = viewModel::connectByIp,
                modifier = Modifier.padding(innerPadding)
            )
            AppTab.SETTINGS -> HistorySettingsScreen(
                settings = settings,
                history = history,
                canRequestAds = canRequestAds,
                isPrivacyOptionsRequired = isPrivacyOptionsRequired,
                isRewardedAdReady = isRewardedAdReady,
                onUpdateAlias = viewModel::updateAlias,
                onToggleQuickSave = viewModel::toggleQuickSave,
                onToggleHttps = viewModel::toggleHttps,
                onUpdatePort = viewModel::updatePort,
                onUpdatePin = viewModel::updatePin,
                onToggleSaveToDownloads = viewModel::toggleSaveToDownloads,
                onToggleSaveMediaToGallery = viewModel::toggleSaveMediaToGallery,
                onPickSaveFolder = { folderPicker.launch(null) },
                onClearSaveFolder = viewModel::clearCustomSaveFolder,
                onWatchRewardedAd = onWatchRewardedAd,
                onShowPrivacyOptions = onShowPrivacyOptions,
                onClearHistory = viewModel::clearHistory,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }

    incomingPrompt?.let { prompt ->
        IncomingTransferDialog(
            prompt = prompt,
            onAccept = { viewModel.respondToIncoming(true) },
            onDecline = { viewModel.respondToIncoming(false) }
        )
    }

    transferProgress?.let { progress ->
        TransferProgressDialog(
            progress = progress,
            onCancelSend = viewModel::cancelActiveSend,
            onDismiss = viewModel::dismissTransferProgress
        )
    }

    pinChallenge?.let { challenge ->
        PinChallengeDialog(
            challenge = challenge,
            onSubmit = viewModel::submitPin,
            onDismiss = viewModel::dismissPinChallenge
        )
    }

    updatePrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { if (!prompt.isForced) updatePrompt = null },
            title = { Text(prompt.title) },
            text = { Text(prompt.message) },
            confirmButton = {
                Button(onClick = { AppUpdateChecker.openStoreForUpdate(context, prompt.storeUrl) }) {
                    Text("Update Now")
                }
            },
            dismissButton = if (!prompt.isForced) {
                {
                    TextButton(onClick = { updatePrompt = null }) {
                        Text("Later")
                    }
                }
            } else {
                null
            }
        )
    }
}
