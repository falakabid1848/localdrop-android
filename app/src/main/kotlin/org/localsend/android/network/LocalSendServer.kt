package org.localsend.android.network

import android.content.Context
import android.net.Uri
import android.os.Build
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.localsend.android.crypto.TlsCertManager
import org.localsend.android.data.FileStorageHelper
import org.localsend.android.data.SettingsRepository
import org.localsend.android.protocol.DeviceType
import org.localsend.android.protocol.FileDto
import org.localsend.android.protocol.IncomingTransferRequest
import org.localsend.android.protocol.InfoDto
import org.localsend.android.protocol.OutgoingItem
import org.localsend.android.protocol.PeerDevice
import org.localsend.android.protocol.PrepareUploadRequestDto
import org.localsend.android.protocol.PrepareUploadResponseDto
import org.localsend.android.protocol.RegisterDto
import org.localsend.android.protocol.TransferDirection
import org.localsend.android.protocol.TransferHistoryItem
import org.localsend.android.protocol.TransferProgress
import org.localsend.android.protocol.TransferStatus
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class LocalSendServer(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val tlsCertManager: TlsCertManager,
    private val onPeerDiscovered: (PeerDevice) -> Unit,
    private val onIncomingPrompt: (IncomingTransferRequest, CompletableDeferred<Boolean>) -> Unit,
    private val onTransferProgress: (TransferProgress) -> Unit,
    private val getWebSharedItems: () -> List<OutgoingItem>,
    port: Int,
    useHttps: Boolean
) : NanoHTTPD(port) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private data class ActiveSession(
        val sessionId: String,
        val senderAlias: String,
        val files: Map<String, FileDto>,
        val tokens: Map<String, String>,
        val totalBytes: Long,
        var bytesReceived: Long = 0L,
        var completedCount: Int = 0,
        val receivedTexts: MutableList<String> = mutableListOf(),
        val savedUris: MutableList<Pair<String, Uri?>> = mutableListOf(),
        val startedAtMs: Long = System.currentTimeMillis(),
        @Volatile var cancelled: Boolean = false
    )

    private val activeSessions = ConcurrentHashMap<String, ActiveSession>()

    init {
        setTempFileManagerFactory(object : TempFileManagerFactory {
            override fun create(): TempFileManager = DefaultTempFileManager()
        })
        if (useHttps) {
            makeSecure(tlsCertManager.serverSocketFactory, null)
        }
    }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri.orEmpty()
        val method = session.method

        return try {
            when {
                method == Method.GET && uri == "/" -> handleRootPage(session)
                method == Method.GET && uri == "/api/web-share/status" -> handleWebStatus()
                method == Method.GET && uri == "/api/web-share/download" -> handleWebDownload(session, inline = false)
                method == Method.GET && uri == "/api/web-share/preview" -> handleWebDownload(session, inline = true)
                method == Method.POST && uri == "/api/web-share/upload" -> handleWebUpload(session)
                method == Method.POST && uri == "/api/web-share/text" -> handleWebTextUpload(session)
                method == Method.GET && uri == "/api/localsend/v2/info" -> handleInfo()
                method == Method.POST && uri == "/api/localsend/v2/register" -> handleRegister(session)
                method == Method.POST && uri == "/api/localsend/v2/prepare-upload" -> handlePrepareUpload(session)
                method == Method.POST && uri == "/api/localsend/v2/upload" -> handleUpload(session)
                method == Method.POST && uri == "/api/localsend/v2/cancel" -> handleCancel(session)
                else -> jsonResponse(Response.Status.NOT_FOUND, """{"error":"Not found"}""")
            }
        } catch (e: Exception) {
            jsonResponse(Response.Status.INTERNAL_ERROR, """{"error":"${e.message?.replace("\"", "'") ?: "Server error"}"}""")
        }
    }

    private fun handleRootPage(session: IHTTPSession): Response {
        val settings = settingsRepository.settings.value
        val ip = NetworkUtils.getLocalIpAddress() ?: "localhost"
        val items = getWebSharedItems()
        val uploaded = session.parms["uploaded"] == "1"
        val textSent = session.parms["textSent"] == "1"

        val itemsHtml = if (items.isEmpty()) {
            """
            <div class="empty">
              <div class="empty-icon">&#128228;</div>
              <div>No files or text shared yet.<br>On your phone, select files or clipboard text on the <b>Send</b> tab and tap <b>Start Browser Share</b>.</div>
            </div>
            """.trimIndent()
        } else {
            items.joinToString("\n") { item ->
                val safeName = escapeHtml(item.fileName)
                val sizeStr = FileStorageHelper.formatBytes(item.sizeBytes)
                val mime = item.mimeType.lowercase()
                val previewBlock = when {
                    item is OutgoingItem.TextItem -> {
                        val safeText = escapeHtml(item.text)
                        """
                        <div class="text-preview" id="txt-${item.id}">$safeText</div>
                        """.trimIndent()
                    }
                    mime.startsWith("image/") -> {
                        """<div class="media-wrap"><img class="preview-img" src="/api/web-share/preview?id=${item.id}" alt="$safeName" loading="lazy" /></div>"""
                    }
                    mime.startsWith("video/") -> {
                        """<div class="media-wrap"><video class="preview-video" controls preload="metadata" src="/api/web-share/preview?id=${item.id}"></video></div>"""
                    }
                    mime.startsWith("audio/") -> {
                        """<div class="media-wrap"><audio class="preview-audio" controls src="/api/web-share/preview?id=${item.id}"></audio></div>"""
                    }
                    else -> ""
                }
                val actionButtons = if (item is OutgoingItem.TextItem) {
                    """
                    <div class="actions">
                      <button class="btn btn-secondary" type="button" onclick="copyText('txt-${item.id}', this)">Copy</button>
                      <a class="btn" href="/api/web-share/download?id=${item.id}">Download</a>
                    </div>
                    """.trimIndent()
                } else {
                    """
                    <div class="actions">
                      <a class="btn btn-secondary" href="/api/web-share/preview?id=${item.id}" target="_blank">Preview</a>
                      <a class="btn" href="/api/web-share/download?id=${item.id}">Download</a>
                    </div>
                    """.trimIndent()
                }
                """
                <div class="item">
                  <div class="item-head">
                    <div class="item-info">
                      <div class="item-name">$safeName</div>
                      <div class="item-meta">$sizeStr &bull; ${escapeHtml(item.mimeType)}</div>
                    </div>
                    $actionButtons
                  </div>
                  $previewBlock
                </div>
                """.trimIndent()
            }
        }

        val bannerHtml = when {
            uploaded -> """<div class="banner">&#10003; File saved to phone's Downloads/LocalSend!</div>"""
            textSent -> """<div class="banner">&#10003; Text sent to phone!</div>"""
            else -> ""
        }

        val html = """
            <!doctype html>
            <html lang="en">
            <head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>LocalDrop &bull; ${escapeHtml(settings.alias)}</title>
            <style>
            :root{--bg:#090d16;--card:rgba(22,30,46,.88);--border:rgba(148,163,184,.14);--teal:#14b8a6;--teal2:#0d9488;--text:#f1f5f9;--muted:#94a3b8}
            *{box-sizing:border-box}
            body{font-family:Inter,system-ui,-apple-system,sans-serif;background:radial-gradient(circle at top,#132a33 0%,var(--bg) 55%);color:var(--text);margin:0;padding:28px 16px 48px;min-height:100vh;display:flex;justify-content:center}
            .wrap{width:100%;max-width:640px}
            .header{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px;margin-bottom:18px}
            .brand{display:flex;align-items:center;gap:12px}
            .logo{width:44px;height:44px;border-radius:14px;background:linear-gradient(135deg,var(--teal),#0284c7);display:flex;align-items:center;justify-content:center;font-weight:800;font-size:20px;color:#fff;box-shadow:0 8px 24px rgba(20,184,166,.35)}
            h1{margin:0;font-size:22px;letter-spacing:-.02em}
            .sub{color:var(--muted);font-size:13px;margin-top:2px}
            .pill{background:rgba(20,184,166,.15);border:1px solid rgba(20,184,166,.35);color:#5eead4;padding:6px 12px;border-radius:999px;font-size:12px;font-weight:600}
            .card{background:var(--card);backdrop-filter:blur(16px);border:1px solid var(--border);border-radius:22px;padding:22px;box-shadow:0 20px 50px rgba(0,0,0,.35);margin-bottom:16px}
            h2{margin:0 0 14px;font-size:16px;font-weight:700;color:#e2e8f0}
            .item{background:rgba(15,23,42,.75);border:1px solid var(--border);padding:14px;border-radius:16px;margin-bottom:12px}
            .item:last-child{margin-bottom:0}
            .item-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
            .item-info{min-width:0;flex:1}
            .item-name{font-weight:600;font-size:15px;word-break:break-word}
            .item-meta{color:var(--muted);font-size:12px;margin-top:3px}
            .actions{display:flex;gap:8px;flex-shrink:0}
            .media-wrap{margin-top:12px;border-radius:12px;overflow:hidden;background:#020617;border:1px solid var(--border)}
            .preview-img{display:block;width:100%;max-height:360px;object-fit:contain}
            .preview-video{display:block;width:100%;max-height:360px}
            .preview-audio{display:block;width:100%;padding:8px}
            .text-preview{margin-top:12px;padding:12px;background:#020617;border:1px solid var(--border);border-radius:12px;font-size:13.5px;line-height:1.5;white-space:pre-wrap;word-break:break-word;max-height:220px;overflow:auto}
            .btn{display:inline-flex;align-items:center;justify-content:center;background:var(--teal2);color:#fff;text-decoration:none;border:none;padding:9px 15px;border-radius:11px;font-weight:600;font-size:13.5px;cursor:pointer;transition:background .15s}
            .btn:hover{background:var(--teal)}
            .btn-secondary{background:rgba(148,163,184,.14);color:var(--text)}
            .btn-secondary:hover{background:rgba(148,163,184,.24)}
            .empty{text-align:center;color:var(--muted);font-size:14px;line-height:1.6;padding:18px 8px}
            .empty-icon{font-size:32px;margin-bottom:6px}
            .banner{background:rgba(16,185,129,.16);border:1px solid rgba(16,185,129,.4);color:#6ee7b7;padding:12px 16px;border-radius:14px;margin-bottom:16px;font-size:14px;font-weight:600}
            .dropzone{border:1.5px dashed rgba(20,184,166,.45);border-radius:14px;padding:16px;text-align:center;background:rgba(15,23,42,.5);margin-bottom:12px}
            input[type=file]{width:100%;color:#cbd5e1;font-size:13px}
            textarea{width:100%;min-height:84px;background:#020617;color:var(--text);border:1px solid var(--border);border-radius:12px;padding:12px;font-family:inherit;font-size:14px;resize:vertical;margin-bottom:10px}
            .grid{display:grid;grid-template-columns:1fr;gap:16px}
            @media(min-width:600px){.grid{grid-template-columns:1fr 1fr}}
            </style></head>
            <body><div class="wrap">
              <div class="header">
                <div class="brand">
                  <div class="logo">L</div>
                  <div>
                    <h1>${escapeHtml(settings.alias)}</h1>
                    <div class="sub">${escapeHtml(Build.MODEL)} &bull; $ip:${settings.port}</div>
                  </div>
                </div>
                <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap">
                  <button class="btn btn-secondary" type="button" onclick="window.location.href='/'">Force Refresh</button>
                  <span class="pill">LocalDrop Web Share</span>
                </div>
              </div>
              $bannerHtml
              <div class="card">
                <h2>Shared from Phone (${items.size})</h2>
                $itemsHtml
              </div>
              <div class="grid">
                <div class="card">
                  <h2>Send File to Phone</h2>
                  <form method="post" action="/api/web-share/upload" enctype="multipart/form-data">
                    <div class="dropzone"><input type="file" name="file" required /></div>
                    <button class="btn" type="submit" style="width:100%">Upload File</button>
                  </form>
                </div>
                <div class="card">
                  <h2>Send Text / Clipboard</h2>
                  <form method="post" action="/api/web-share/text">
                    <textarea name="text" placeholder="Paste text or link here..." required></textarea>
                    <button class="btn" type="submit" style="width:100%">Send to Phone</button>
                  </form>
                </div>
              </div>
            </div>
            <script>
            var lastSig = "${items.joinToString(",") { it.id }}";
            setInterval(function(){
              fetch('/api/web-share/status').then(function(r){ return r.json(); }).then(function(d){
                if(d && d.signature !== undefined && d.signature !== lastSig){
                  window.location.href='/';
                }
              }).catch(function(){});
            }, 4000);
            function copyText(id, btn){
              var el=document.getElementById(id);
              if(!el)return;
              navigator.clipboard.writeText(el.innerText).then(function(){
                var old=btn.innerText; btn.innerText='Copied!';
                setTimeout(function(){btn.innerText=old;},1500);
              });
            }
            </script>
            </body></html>
        """.trimIndent()
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
    }

    private fun handleWebStatus(): Response {
        val sig = getWebSharedItems().joinToString(",") { it.id }
        val escapedSig = sig.replace("\"", "\\\"")
        return jsonResponse(Response.Status.OK, """{"signature":"$escapedSig"}""")
    }

    private fun handleWebDownload(session: IHTTPSession, inline: Boolean): Response {
        val id = session.parms["id"]
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Missing id")
        val item = getWebSharedItems().firstOrNull { it.id == id }
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Item no longer shared")

        val safeFileName = item.fileName.replace("\"", "_")
        val disposition = if (inline) "inline" else "attachment"
        return when (item) {
            is OutgoingItem.TextItem -> {
                val bytes = item.text.toByteArray(Charsets.UTF_8)
                newFixedLengthResponse(
                    Response.Status.OK,
                    "text/plain; charset=utf-8",
                    bytes.inputStream(),
                    bytes.size.toLong()
                ).apply {
                    addHeader("Content-Disposition", "$disposition; filename=\"$safeFileName\"")
                }
            }
            is OutgoingItem.FileItem -> {
                val stream = context.contentResolver.openInputStream(item.uri)
                    ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Cannot open file")
                newFixedLengthResponse(
                    Response.Status.OK,
                    item.mimeType.ifBlank { "application/octet-stream" },
                    stream,
                    item.sizeBytes
                ).apply {
                    addHeader("Content-Disposition", "$disposition; filename=\"$safeFileName\"")
                }
            }
        }
    }

    private fun handleWebUpload(session: IHTTPSession): Response {
        val files = HashMap<String, String>()
        session.parseBody(files)
        val tempPath = files["file"]
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "No file uploaded")
        val fileName = session.parms["file"]?.takeIf { it.isNotBlank() } ?: "browser_upload_${System.currentTimeMillis()}"
        val tempFile = java.io.File(tempPath)
        val fileSize = tempFile.length()
        val mimeType = FileStorageHelper.guessMimeType(fileName) ?: "application/octet-stream"
        val settings = settingsRepository.settings.value
        val target = FileStorageHelper.openDestinationStream(
            context = context,
            fileName = fileName,
            mimeType = mimeType,
            saveToDownloads = settings.saveToDownloads,
            saveMediaToGallery = settings.saveMediaToGallery,
            customFolderUri = settings.customSaveFolderUri
        )
        tempFile.inputStream().use { input ->
            target.outputStream.use { output ->
                input.copyTo(output)
            }
        }
        FileStorageHelper.finalizeMediaStoreItem(context, target)
        val sessionId = UUID.randomUUID().toString()
        settingsRepository.addHistoryItem(
            TransferHistoryItem(
                id = sessionId,
                timestampMs = System.currentTimeMillis(),
                isIncoming = true,
                peerAlias = "Web Browser",
                fileNames = listOf(fileName),
                totalBytes = fileSize,
                success = true
            )
        )
        onTransferProgress(
            TransferProgress(
                sessionId = sessionId,
                direction = TransferDirection.RECEIVING,
                peerAlias = "Web Browser",
                currentFileName = fileName,
                completedFiles = 1,
                totalFiles = 1,
                bytesTransferred = fileSize,
                totalBytes = fileSize,
                speedBytesPerSec = fileSize,
                status = TransferStatus.COMPLETED,
                savedFileUris = listOf(fileName to target.uri)
            )
        )
        return newFixedLengthResponse(Response.Status.REDIRECT_SEE_OTHER, "text/html", "").apply {
            addHeader("Location", "/?uploaded=1")
        }
    }

    private fun handleWebTextUpload(session: IHTTPSession): Response {
        val files = HashMap<String, String>()
        session.parseBody(files)
        val text = session.parms["text"]?.trim().orEmpty()
        if (text.isNotEmpty()) {
            val sessionId = UUID.randomUUID().toString()
            val bytesSize = text.toByteArray(Charsets.UTF_8).size.toLong()
            settingsRepository.addHistoryItem(
                TransferHistoryItem(
                    id = sessionId,
                    timestampMs = System.currentTimeMillis(),
                    isIncoming = true,
                    peerAlias = "Web Browser",
                    fileNames = listOf("message.txt"),
                    totalBytes = bytesSize,
                    textPreview = text,
                    success = true
                )
            )
            onTransferProgress(
                TransferProgress(
                    sessionId = sessionId,
                    direction = TransferDirection.RECEIVING,
                    peerAlias = "Web Browser",
                    currentFileName = "message.txt",
                    completedFiles = 1,
                    totalFiles = 1,
                    bytesTransferred = bytesSize,
                    totalBytes = bytesSize,
                    speedBytesPerSec = bytesSize,
                    status = TransferStatus.COMPLETED,
                    receivedTexts = listOf(text)
                )
            )
        }
        return newFixedLengthResponse(Response.Status.REDIRECT_SEE_OTHER, "text/html", "").apply {
            addHeader("Location", "/?textSent=1")
        }
    }

    private fun escapeHtml(text: String): String {
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private fun handleInfo(): Response {
        val s = settingsRepository.settings.value
        val info = InfoDto(
            alias = s.alias,
            version = "2.0",
            deviceModel = Build.MODEL,
            deviceType = DeviceType.mobile,
            fingerprint = s.fingerprint,
            download = false
        )
        return jsonResponse(Response.Status.OK, json.encodeToString(info))
    }

    private fun handleRegister(session: IHTTPSession): Response {
        val body = readBodyString(session)
        val peer = json.decodeFromString<RegisterDto>(body)
        val self = settingsRepository.settings.value

        if (peer.fingerprint != self.fingerprint) {
            val remoteIp = session.remoteIpAddress ?: ""
            if (remoteIp.isNotBlank()) {
                onPeerDiscovered(
                    PeerDevice(
                        ip = remoteIp,
                        port = peer.port,
                        protocol = peer.protocol,
                        alias = peer.alias,
                        deviceModel = peer.deviceModel,
                        deviceType = peer.deviceType,
                        fingerprint = peer.fingerprint,
                        version = peer.version
                    )
                )
            }
        }

        val responseInfo = InfoDto(
            alias = self.alias,
            version = "2.0",
            deviceModel = Build.MODEL,
            deviceType = DeviceType.mobile,
            fingerprint = self.fingerprint,
            download = false
        )
        return jsonResponse(Response.Status.OK, json.encodeToString(responseInfo))
    }

    private fun handlePrepareUpload(session: IHTTPSession): Response {
        val settings = settingsRepository.settings.value
        val requiredPin = settings.pin.trim()
        if (requiredPin.isNotEmpty()) {
            val providedPin = session.parms["pin"]?.trim().orEmpty()
            if (providedPin != requiredPin) {
                return jsonResponse(Response.Status.UNAUTHORIZED, """{"error":"Invalid PIN"}""")
            }
        }

        val rawBody = readBodyString(session)
        val req = json.decodeFromString<PrepareUploadRequestDto>(rawBody)
        if (req.files.isEmpty()) {
            return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"No files"}""")
        }

        val sessionId = UUID.randomUUID().toString()
        val remoteIp = session.remoteIpAddress ?: "Unknown"

        val accepted = if (settings.quickSave) {
            true
        } else {
            val deferred = CompletableDeferred<Boolean>()
            onIncomingPrompt(
                IncomingTransferRequest(
                    sessionId = sessionId,
                    senderInfo = req.info,
                    senderIp = remoteIp,
                    files = req.files.values.toList()
                ),
                deferred
            )
            runBlocking {
                withTimeoutOrNull(60_000L) { deferred.await() } ?: false
            }
        }

        if (!accepted) {
            return jsonResponse(Response.Status.FORBIDDEN, """{"error":"Rejected by user"}""")
        }

        val tokens = req.files.keys.associateWith { UUID.randomUUID().toString() }
        val totalBytes = req.files.values.sumOf { it.size }
        val active = ActiveSession(
            sessionId = sessionId,
            senderAlias = req.info.alias,
            files = req.files,
            tokens = tokens,
            totalBytes = totalBytes
        )
        activeSessions[sessionId] = active

        onTransferProgress(
            TransferProgress(
                sessionId = sessionId,
                direction = TransferDirection.RECEIVING,
                peerAlias = req.info.alias,
                currentFileName = req.files.values.firstOrNull()?.fileName ?: "",
                completedFiles = 0,
                totalFiles = req.files.size,
                bytesTransferred = 0L,
                totalBytes = totalBytes,
                speedBytesPerSec = 0L,
                status = TransferStatus.IN_PROGRESS
            )
        )

        val response = PrepareUploadResponseDto(sessionId = sessionId, files = tokens)
        return jsonResponse(Response.Status.OK, json.encodeToString(response))
    }

    private fun handleUpload(session: IHTTPSession): Response {
        val sessionId = session.parms["sessionId"] ?: return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"Missing sessionId"}""")
        val fileId = session.parms["fileId"] ?: return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"Missing fileId"}""")
        val token = session.parms["token"] ?: return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"Missing token"}""")

        val active = activeSessions[sessionId]
            ?: return jsonResponse(Response.Status.FORBIDDEN, """{"error":"Invalid session"}""")

        if (active.cancelled) {
            return jsonResponse(Response.Status.FORBIDDEN, """{"error":"Session cancelled"}""")
        }

        if (active.tokens[fileId] != token) {
            return jsonResponse(Response.Status.FORBIDDEN, """{"error":"Invalid token"}""")
        }

        val fileDto = active.files[fileId]
            ?: return jsonResponse(Response.Status.BAD_REQUEST, """{"error":"Unknown fileId"}""")

        val contentLength = session.headers["content-length"]?.toLongOrNull() ?: fileDto.size
        val isText = fileDto.fileType == "text/plain"
        val settings = settingsRepository.settings.value

        var savedUri: Uri? = null
        val textBuffer = if (isText && contentLength <= 256 * 1024) ByteArrayOutputStream() else null
        val target = if (textBuffer == null) {
            FileStorageHelper.openDestinationStream(
                context = context,
                fileName = fileDto.fileName,
                mimeType = fileDto.fileType,
                saveToDownloads = settings.saveToDownloads,
                saveMediaToGallery = settings.saveMediaToGallery,
                customFolderUri = settings.customSaveFolderUri
            ).also { savedUri = it.uri }
        } else {
            null
        }

        val input = session.inputStream
        val buffer = ByteArray(64 * 1024)
        var remaining = contentLength
        var lastEmitMs = System.currentTimeMillis()

        try {
            val out = target?.outputStream ?: textBuffer!!
            out.use { stream ->
                while (remaining > 0 && !active.cancelled) {
                    val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = input.read(buffer, 0, toRead)
                    if (read <= 0) break
                    stream.write(buffer, 0, read)
                    remaining -= read
                    active.bytesReceived += read

                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= 150) {
                        lastEmitMs = now
                        val elapsedSec = ((now - active.startedAtMs).coerceAtLeast(1L)) / 1000.0
                        val speed = (active.bytesReceived / elapsedSec).toLong()
                        onTransferProgress(
                            TransferProgress(
                                sessionId = sessionId,
                                direction = TransferDirection.RECEIVING,
                                peerAlias = active.senderAlias,
                                currentFileName = fileDto.fileName,
                                completedFiles = active.completedCount,
                                totalFiles = active.files.size,
                                bytesTransferred = active.bytesReceived,
                                totalBytes = active.totalBytes,
                                speedBytesPerSec = speed,
                                status = TransferStatus.IN_PROGRESS
                            )
                        )
                    }
                }
            }

            if (active.cancelled) {
                return jsonResponse(Response.Status.FORBIDDEN, """{"error":"Cancelled"}""")
            }

            if (textBuffer != null) {
                val text = textBuffer.toString(Charsets.UTF_8.name()).ifBlank { fileDto.preview.orEmpty() }
                if (text.isNotBlank()) active.receivedTexts += text
            } else {
                target?.let { FileStorageHelper.finalizeMediaStoreItem(context, it) }
                active.savedUris += (fileDto.fileName to savedUri)
            }

            active.completedCount += 1
            val allDone = active.completedCount >= active.files.size
            val elapsedSec = ((System.currentTimeMillis() - active.startedAtMs).coerceAtLeast(1L)) / 1000.0
            val speed = (active.bytesReceived / elapsedSec).toLong()

            onTransferProgress(
                TransferProgress(
                    sessionId = sessionId,
                    direction = TransferDirection.RECEIVING,
                    peerAlias = active.senderAlias,
                    currentFileName = fileDto.fileName,
                    completedFiles = active.completedCount,
                    totalFiles = active.files.size,
                    bytesTransferred = active.bytesReceived,
                    totalBytes = active.totalBytes,
                    speedBytesPerSec = speed,
                    status = if (allDone) TransferStatus.COMPLETED else TransferStatus.IN_PROGRESS,
                    receivedTexts = active.receivedTexts.toList(),
                    savedFileUris = active.savedUris.toList()
                )
            )

            if (allDone) {
                settingsRepository.addHistoryItem(
                    TransferHistoryItem(
                        id = sessionId,
                        timestampMs = System.currentTimeMillis(),
                        isIncoming = true,
                        peerAlias = active.senderAlias,
                        fileNames = active.files.values.map { it.fileName },
                        totalBytes = active.totalBytes,
                        textPreview = active.receivedTexts.firstOrNull(),
                        success = true
                    )
                )
                activeSessions.remove(sessionId)
            }

            return jsonResponse(Response.Status.OK, """{"ok":true}""")
        } catch (e: Exception) {
            onTransferProgress(
                TransferProgress(
                    sessionId = sessionId,
                    direction = TransferDirection.RECEIVING,
                    peerAlias = active.senderAlias,
                    currentFileName = fileDto.fileName,
                    completedFiles = active.completedCount,
                    totalFiles = active.files.size,
                    bytesTransferred = active.bytesReceived,
                    totalBytes = active.totalBytes,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.FAILED,
                    errorMessage = e.message ?: "Receive failed"
                )
            )
            activeSessions.remove(sessionId)
            return jsonResponse(Response.Status.INTERNAL_ERROR, """{"error":"Receive failed"}""")
        }
    }

    private fun handleCancel(session: IHTTPSession): Response {
        val sessionId = session.parms["sessionId"] ?: return jsonResponse(Response.Status.OK, """{"ok":true}""")
        val active = activeSessions.remove(sessionId)
        if (active != null) {
            active.cancelled = true
            onTransferProgress(
                TransferProgress(
                    sessionId = sessionId,
                    direction = TransferDirection.RECEIVING,
                    peerAlias = active.senderAlias,
                    currentFileName = "",
                    completedFiles = active.completedCount,
                    totalFiles = active.files.size,
                    bytesTransferred = active.bytesReceived,
                    totalBytes = active.totalBytes,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.CANCELLED
                )
            )
        }
        return jsonResponse(Response.Status.OK, """{"ok":true}""")
    }

    private fun readBodyString(session: IHTTPSession): String {
        val length = session.headers["content-length"]?.toIntOrNull() ?: 0
        if (length <= 0) return ""
        val buffer = ByteArray(length)
        var readTotal = 0
        val input = session.inputStream
        while (readTotal < length) {
            val read = input.read(buffer, readTotal, length - readTotal)
            if (read <= 0) break
            readTotal += read
        }
        return String(buffer, 0, readTotal, Charsets.UTF_8)
    }

    private fun jsonResponse(status: Response.Status, body: String): Response {
        return newFixedLengthResponse(status, "application/json; charset=utf-8", body)
    }
}
