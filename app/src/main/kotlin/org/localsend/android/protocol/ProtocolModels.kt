package org.localsend.android.protocol

import android.net.Uri
import kotlinx.serialization.Serializable

@Serializable
enum class DeviceType {
    mobile,
    desktop,
    web,
    headless,
    server
}

@Serializable
data class MulticastDto(
    val alias: String,
    val version: String = "2.0",
    val deviceModel: String? = null,
    val deviceType: DeviceType = DeviceType.mobile,
    val fingerprint: String,
    val port: Int = 53317,
    val protocol: String = "https",
    val download: Boolean = false,
    val announce: Boolean = true
)

@Serializable
data class RegisterDto(
    val alias: String,
    val version: String = "2.0",
    val deviceModel: String? = null,
    val deviceType: DeviceType = DeviceType.mobile,
    val fingerprint: String,
    val port: Int = 53317,
    val protocol: String = "https",
    val download: Boolean = false
)

@Serializable
data class InfoDto(
    val alias: String,
    val version: String = "2.0",
    val deviceModel: String? = null,
    val deviceType: DeviceType = DeviceType.mobile,
    val fingerprint: String,
    val download: Boolean = false
)

@Serializable
data class FileDto(
    val id: String,
    val fileName: String,
    val size: Long,
    val fileType: String,
    val sha256: String? = null,
    val preview: String? = null
)

@Serializable
data class PrepareUploadRequestDto(
    val info: RegisterDto,
    val files: Map<String, FileDto>
)

@Serializable
data class PrepareUploadResponseDto(
    val sessionId: String,
    val files: Map<String, String>
)

// Domain models

data class PeerDevice(
    val ip: String,
    val port: Int,
    val protocol: String,
    val alias: String,
    val deviceModel: String?,
    val deviceType: DeviceType,
    val fingerprint: String,
    val version: String = "2.0",
    val lastSeenMs: Long = System.currentTimeMillis()
) {
    val shortId: String
        get() = ip.substringAfterLast('.').let { "#$it" }
}

sealed interface OutgoingItem {
    val id: String
    val fileName: String
    val sizeBytes: Long
    val mimeType: String

    data class FileItem(
        override val id: String,
        val uri: Uri,
        override val fileName: String,
        override val sizeBytes: Long,
        override val mimeType: String
    ) : OutgoingItem

    data class TextItem(
        override val id: String,
        val text: String,
        override val fileName: String = "message.txt",
        override val sizeBytes: Long = text.toByteArray(Charsets.UTF_8).size.toLong(),
        override val mimeType: String = "text/plain"
    ) : OutgoingItem
}

enum class TransferDirection {
    SENDING,
    RECEIVING
}

enum class TransferStatus {
    PREPARING,
    WAITING_ACCEPTANCE,
    IN_PROGRESS,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class TransferProgress(
    val sessionId: String,
    val direction: TransferDirection,
    val peerAlias: String,
    val currentFileName: String,
    val completedFiles: Int,
    val totalFiles: Int,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val status: TransferStatus,
    val errorMessage: String? = null,
    val receivedTexts: List<String> = emptyList(),
    val savedFileUris: List<Pair<String, Uri?>> = emptyList()
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class IncomingTransferRequest(
    val sessionId: String,
    val senderInfo: RegisterDto,
    val senderIp: String,
    val files: List<FileDto>
) {
    val totalBytes: Long get() = files.sumOf { it.size }
    val isTextOnly: Boolean get() = files.isNotEmpty() && files.all { it.fileType == "text/plain" && !it.preview.isNullOrEmpty() }
}

@Serializable
data class TransferHistoryItem(
    val id: String,
    val timestampMs: Long,
    val isIncoming: Boolean,
    val peerAlias: String,
    val fileNames: List<String>,
    val totalBytes: Long,
    val textPreview: String? = null,
    val success: Boolean = true
)

data class DeviceSettings(
    val alias: String,
    val fingerprint: String,
    val port: Int = 53317,
    val useHttps: Boolean = false,
    val quickSave: Boolean = false,
    val pin: String = "",
    val saveToDownloads: Boolean = true,
    val saveMediaToGallery: Boolean = true,
    val customSaveFolderUri: String? = null,
    val customSaveFolderLabel: String? = null,
    val adFreeUntilMs: Long = 0L
) {
    val protocol: String get() = if (useHttps) "https" else "http"
    val isAdFree: Boolean get() = System.currentTimeMillis() < adFreeUntilMs
}
