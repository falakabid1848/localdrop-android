package org.localsend.android.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.localsend.android.crypto.TlsCertManager
import org.localsend.android.protocol.DeviceType
import org.localsend.android.protocol.FileDto
import org.localsend.android.protocol.InfoDto
import org.localsend.android.protocol.OutgoingItem
import org.localsend.android.protocol.PeerDevice
import org.localsend.android.protocol.PrepareUploadRequestDto
import org.localsend.android.protocol.PrepareUploadResponseDto
import org.localsend.android.protocol.RegisterDto
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

sealed class PrepareUploadResult {
    data class Accepted(val response: PrepareUploadResponseDto) : PrepareUploadResult()
    data class PinRequired(val invalidPin: Boolean) : PrepareUploadResult()
    data object Rejected : PrepareUploadResult()
    data object Busy : PrepareUploadResult()
    data class Error(val message: String) : PrepareUploadResult()
}

class LocalSendClient(
    private val context: Context,
    tlsCertManager: TlsCertManager
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val binaryMediaType = "application/octet-stream".toMediaType()

    private val shortClient: OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(tlsCertManager.clientSocketFactory, tlsCertManager.trustAllManager)
        .hostnameVerifier { _, _ -> true }
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val transferClient: OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(tlsCertManager.clientSocketFactory, tlsCertManager.trustAllManager)
        .hostnameVerifier { _, _ -> true }
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(0, TimeUnit.SECONDS)
        .build()

    suspend fun register(
        targetIp: String,
        targetPort: Int,
        targetProtocol: String,
        selfRegister: RegisterDto
    ): PeerDevice? = withContext(Dispatchers.IO) {
        val url = "$targetProtocol://$targetIp:$targetPort/api/localsend/v2/register"
        val body = json.encodeToString(selfRegister).toRequestBody(jsonMediaType)
        val request = Request.Builder().url(url).post(body).build()
        runCatching {
            shortClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string() ?: return@use null
                val info = json.decodeFromString<InfoDto>(raw)
                PeerDevice(
                    ip = targetIp,
                    port = targetPort,
                    protocol = targetProtocol,
                    alias = info.alias,
                    deviceModel = info.deviceModel,
                    deviceType = info.deviceType,
                    fingerprint = info.fingerprint,
                    version = info.version
                )
            }
        }.getOrNull()
    }

    suspend fun probeIp(
        targetIp: String,
        targetPort: Int,
        selfRegister: RegisterDto
    ): PeerDevice? = withContext(Dispatchers.IO) {
        val portOpen = runCatching {
            java.net.Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress(targetIp, targetPort), 350)
                true
            }
        }.getOrDefault(false)
        if (!portOpen) return@withContext null

        register(targetIp, targetPort, "https", selfRegister)
            ?: register(targetIp, targetPort, "http", selfRegister)
    }

    suspend fun prepareUpload(
        peer: PeerDevice,
        selfRegister: RegisterDto,
        items: List<OutgoingItem>,
        pin: String? = null
    ): PrepareUploadResult = withContext(Dispatchers.IO) {
        val filesMap = items.associate { item ->
            val preview = (item as? OutgoingItem.TextItem)?.text
            item.id to FileDto(
                id = item.id,
                fileName = item.fileName,
                size = item.sizeBytes,
                fileType = item.mimeType,
                preview = preview
            )
        }
        val payload = PrepareUploadRequestDto(info = selfRegister, files = filesMap)
        val pinSuffix = if (!pin.isNullOrBlank()) {
            "?pin=${URLEncoder.encode(pin, "UTF-8")}"
        } else {
            ""
        }
        val url = "${peer.protocol}://${peer.ip}:${peer.port}/api/localsend/v2/prepare-upload$pinSuffix"
        val request = Request.Builder()
            .url(url)
            .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
            .build()

        // Use a longer read timeout because the peer user may take up to 60s to tap Accept
        val promptClient = transferClient.newBuilder()
            .readTimeout(70, TimeUnit.SECONDS)
            .build()

        try {
            promptClient.newCall(request).execute().use { resp ->
                when (resp.code) {
                    200 -> {
                        val raw = resp.body?.string()
                            ?: return@withContext PrepareUploadResult.Error("Empty response")
                        val parsed = json.decodeFromString<PrepareUploadResponseDto>(raw)
                        PrepareUploadResult.Accepted(parsed)
                    }
                    401 -> PrepareUploadResult.PinRequired(invalidPin = !pin.isNullOrBlank())
                    403 -> PrepareUploadResult.Rejected
                    409 -> PrepareUploadResult.Busy
                    else -> PrepareUploadResult.Error("Peer returned HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            PrepareUploadResult.Error(e.message ?: "Connection failed")
        }
    }

    suspend fun uploadItem(
        peer: PeerDevice,
        sessionId: String,
        token: String,
        item: OutgoingItem,
        onChunkSent: (bytesJustSent: Long) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val encodedSession = URLEncoder.encode(sessionId, "UTF-8")
        val encodedFileId = URLEncoder.encode(item.id, "UTF-8")
        val encodedToken = URLEncoder.encode(token, "UTF-8")
        val url = "${peer.protocol}://${peer.ip}:${peer.port}/api/localsend/v2/upload" +
            "?sessionId=$encodedSession&fileId=$encodedFileId&token=$encodedToken"

        val requestBody = object : RequestBody() {
            override fun contentType() = binaryMediaType
            override fun contentLength(): Long = item.sizeBytes

            override fun writeTo(sink: BufferedSink) {
                when (item) {
                    is OutgoingItem.TextItem -> {
                        val bytes = item.text.toByteArray(Charsets.UTF_8)
                        sink.write(bytes)
                        onChunkSent(bytes.size.toLong())
                    }
                    is OutgoingItem.FileItem -> {
                        val stream = context.contentResolver.openInputStream(item.uri)
                            ?: throw IOException("Cannot open file: ${item.fileName}")
                        stream.use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                sink.write(buffer, 0, read)
                                onChunkSent(read.toLong())
                            }
                        }
                    }
                }
            }
        }

        val request = Request.Builder()
            .url(url)
            .post(requestBody)
            .build()

        runCatching {
            transferClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Upload failed with HTTP ${resp.code}")
                }
            }
        }
    }

    suspend fun cancelSession(peer: PeerDevice, sessionId: String) = withContext(Dispatchers.IO) {
        val encodedSession = URLEncoder.encode(sessionId, "UTF-8")
        val url = "${peer.protocol}://${peer.ip}:${peer.port}/api/localsend/v2/cancel?sessionId=$encodedSession"
        val request = Request.Builder()
            .url(url)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        runCatching { shortClient.newCall(request).execute().close() }
    }
}
