package org.localsend.android.network

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.localsend.android.crypto.TlsCertManager
import org.localsend.android.data.SettingsRepository
import org.localsend.android.protocol.IncomingTransferRequest
import org.localsend.android.protocol.OutgoingItem
import org.localsend.android.protocol.PeerDevice
import org.localsend.android.protocol.TransferDirection
import org.localsend.android.protocol.TransferHistoryItem
import org.localsend.android.protocol.TransferProgress
import org.localsend.android.protocol.TransferStatus
import java.util.UUID

data class PendingIncomingPrompt(
    val request: IncomingTransferRequest,
    val decision: CompletableDeferred<Boolean>
)

data class PinChallenge(
    val peer: PeerDevice,
    val items: List<OutgoingItem>,
    val invalidAttempt: Boolean
)

class TransferCoordinator(
    private val context: Context,
    val settingsRepository: SettingsRepository,
    private val tlsCertManager: TlsCertManager,
    val client: LocalSendClient,
    val discoveryEngine: DiscoveryEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var server: LocalSendServer? = null
    private var activeSendJob: Job? = null
    private var activeSendPeer: PeerDevice? = null
    private var activeSendSessionId: String? = null

    private val _serverRunning = MutableStateFlow(false)
    val serverRunning: StateFlow<Boolean> = _serverRunning.asStateFlow()

    private val _localIp = MutableStateFlow(NetworkUtils.getLocalIpAddress())
    val localIp: StateFlow<String?> = _localIp.asStateFlow()

    private val _incomingPrompt = MutableStateFlow<PendingIncomingPrompt?>(null)
    val incomingPrompt: StateFlow<PendingIncomingPrompt?> = _incomingPrompt.asStateFlow()

    private val _transferProgress = MutableStateFlow<TransferProgress?>(null)
    val transferProgress: StateFlow<TransferProgress?> = _transferProgress.asStateFlow()

    private val _pinChallenge = MutableStateFlow<PinChallenge?>(null)
    val pinChallenge: StateFlow<PinChallenge?> = _pinChallenge.asStateFlow()

    private val _webSharedItems = MutableStateFlow<List<OutgoingItem>>(emptyList())
    val webSharedItems: StateFlow<List<OutgoingItem>> = _webSharedItems.asStateFlow()

    fun setWebSharedItems(items: List<OutgoingItem>) {
        _webSharedItems.value = items
    }

    fun clearWebSharedItems() {
        _webSharedItems.value = emptyList()
    }

    fun startServerAndDiscovery() {
        refreshLocalIp()
        val settings = settingsRepository.settings.value
        stopServerOnly()
        val newServer = LocalSendServer(
            context = context,
            settingsRepository = settingsRepository,
            tlsCertManager = tlsCertManager,
            onPeerDiscovered = { peer -> discoveryEngine.upsertPeer(peer) },
            onIncomingPrompt = { req, deferred ->
                _incomingPrompt.value = PendingIncomingPrompt(req, deferred)
            },
            onTransferProgress = { progress ->
                _transferProgress.value = progress
            },
            getWebSharedItems = { _webSharedItems.value },
            port = settings.port,
            useHttps = settings.useHttps
        )
        runCatching {
            newServer.start(10_000, false)
            server = newServer
            _serverRunning.value = true
        }.onFailure {
            _serverRunning.value = false
        }
        discoveryEngine.start()
    }

    fun restartServer() {
        startServerAndDiscovery()
    }

    fun stopAll() {
        stopServerOnly()
        discoveryEngine.stop()
    }

    private fun stopServerOnly() {
        runCatching { server?.stop() }
        server = null
        _serverRunning.value = false
    }

    fun refreshLocalIp() {
        _localIp.value = NetworkUtils.getLocalIpAddress()
    }

    fun respondToIncoming(accept: Boolean) {
        val current = _incomingPrompt.value ?: return
        current.decision.complete(accept)
        _incomingPrompt.value = null
    }

    fun dismissTransferProgress() {
        _transferProgress.value = null
    }

    fun dismissPinChallenge() {
        _pinChallenge.value = null
    }

    fun sendItems(peer: PeerDevice, items: List<OutgoingItem>, pin: String? = null) {
        if (items.isEmpty()) return
        _pinChallenge.value = null
        activeSendJob?.cancel()
        activeSendPeer = peer

        val totalBytes = items.sumOf { it.sizeBytes }
        val tempId = UUID.randomUUID().toString()

        activeSendJob = scope.launch {
            _transferProgress.value = TransferProgress(
                sessionId = tempId,
                direction = TransferDirection.SENDING,
                peerAlias = peer.alias,
                currentFileName = items.first().fileName,
                completedFiles = 0,
                totalFiles = items.size,
                bytesTransferred = 0L,
                totalBytes = totalBytes,
                speedBytesPerSec = 0L,
                status = TransferStatus.WAITING_ACCEPTANCE
            )

            val selfInfo = discoveryEngine.buildSelfRegisterDto()
            when (val prep = client.prepareUpload(peer, selfInfo, items, pin)) {
                is PrepareUploadResult.PinRequired -> {
                    _transferProgress.value = null
                    _pinChallenge.value = PinChallenge(peer, items, prep.invalidPin)
                    return@launch
                }
                is PrepareUploadResult.Rejected -> {
                    _transferProgress.value = _transferProgress.value?.copy(
                        status = TransferStatus.FAILED,
                        errorMessage = "${peer.alias} declined the transfer"
                    )
                    return@launch
                }
                is PrepareUploadResult.Busy -> {
                    _transferProgress.value = _transferProgress.value?.copy(
                        status = TransferStatus.FAILED,
                        errorMessage = "${peer.alias} is busy with another transfer"
                    )
                    return@launch
                }
                is PrepareUploadResult.Error -> {
                    _transferProgress.value = _transferProgress.value?.copy(
                        status = TransferStatus.FAILED,
                        errorMessage = prep.message
                    )
                    return@launch
                }
                is PrepareUploadResult.Accepted -> {
                    val sessionId = prep.response.sessionId
                    activeSendSessionId = sessionId
                    val startedAt = System.currentTimeMillis()
                    var bytesSent = 0L
                    var completed = 0
                    var lastEmit = startedAt

                    for (item in items) {
                        val token = prep.response.files[item.id]
                        if (token == null) {
                            _transferProgress.value = _transferProgress.value?.copy(
                                status = TransferStatus.FAILED,
                                errorMessage = "Missing upload token for ${item.fileName}"
                            )
                            return@launch
                        }

                        _transferProgress.value = TransferProgress(
                            sessionId = sessionId,
                            direction = TransferDirection.SENDING,
                            peerAlias = peer.alias,
                            currentFileName = item.fileName,
                            completedFiles = completed,
                            totalFiles = items.size,
                            bytesTransferred = bytesSent,
                            totalBytes = totalBytes,
                            speedBytesPerSec = 0L,
                            status = TransferStatus.IN_PROGRESS
                        )

                        val uploadResult = client.uploadItem(
                            peer = peer,
                            sessionId = sessionId,
                            token = token,
                            item = item,
                            onChunkSent = { chunkBytes ->
                                bytesSent += chunkBytes
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 150) {
                                    lastEmit = now
                                    val elapsedSec = ((now - startedAt).coerceAtLeast(1L)) / 1000.0
                                    val speed = (bytesSent / elapsedSec).toLong()
                                    _transferProgress.value = TransferProgress(
                                        sessionId = sessionId,
                                        direction = TransferDirection.SENDING,
                                        peerAlias = peer.alias,
                                        currentFileName = item.fileName,
                                        completedFiles = completed,
                                        totalFiles = items.size,
                                        bytesTransferred = bytesSent,
                                        totalBytes = totalBytes,
                                        speedBytesPerSec = speed,
                                        status = TransferStatus.IN_PROGRESS
                                    )
                                }
                            }
                        )

                        if (uploadResult.isFailure) {
                            _transferProgress.value = TransferProgress(
                                sessionId = sessionId,
                                direction = TransferDirection.SENDING,
                                peerAlias = peer.alias,
                                currentFileName = item.fileName,
                                completedFiles = completed,
                                totalFiles = items.size,
                                bytesTransferred = bytesSent,
                                totalBytes = totalBytes,
                                speedBytesPerSec = 0L,
                                status = TransferStatus.FAILED,
                                errorMessage = uploadResult.exceptionOrNull()?.message ?: "Upload failed"
                            )
                            return@launch
                        }

                        completed += 1
                    }

                    val elapsedSec = ((System.currentTimeMillis() - startedAt).coerceAtLeast(1L)) / 1000.0
                    val speed = (bytesSent / elapsedSec).toLong()
                    _transferProgress.value = TransferProgress(
                        sessionId = sessionId,
                        direction = TransferDirection.SENDING,
                        peerAlias = peer.alias,
                        currentFileName = items.last().fileName,
                        completedFiles = items.size,
                        totalFiles = items.size,
                        bytesTransferred = totalBytes,
                        totalBytes = totalBytes,
                        speedBytesPerSec = speed,
                        status = TransferStatus.COMPLETED
                    )

                    val firstText = (items.firstOrNull() as? OutgoingItem.TextItem)?.text
                    settingsRepository.addHistoryItem(
                        TransferHistoryItem(
                            id = sessionId,
                            timestampMs = System.currentTimeMillis(),
                            isIncoming = false,
                            peerAlias = peer.alias,
                            fileNames = items.map { it.fileName },
                            totalBytes = totalBytes,
                            textPreview = firstText,
                            success = true
                        )
                    )
                }
            }
        }
    }

    fun cancelActiveSend() {
        val peer = activeSendPeer
        val sessionId = activeSendSessionId
        activeSendJob?.cancel()
        activeSendJob = null
        if (peer != null && sessionId != null) {
            scope.launch { client.cancelSession(peer, sessionId) }
        }
        _transferProgress.value = _transferProgress.value?.copy(
            status = TransferStatus.CANCELLED
        )
    }
}
