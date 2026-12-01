package org.localsend.android.data

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.OutputStream
import java.util.Locale

data class UriFileMetadata(
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String
)

data class SavedFileTarget(
    val uri: Uri?,
    val outputStream: OutputStream,
    val filePathForScanner: String? = null
)

object FileStorageHelper {

    fun inspectUri(context: Context, uri: Uri): UriFileMetadata {
        val resolver = context.contentResolver
        var name = "file_${System.currentTimeMillis()}"
        var size = 0L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }

        if (size <= 0L) {
            runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0) size = afd.length
                }
            }
        }

        val mime = resolver.getType(uri)
            ?: guessMimeType(name)
            ?: "application/octet-stream"

        return UriFileMetadata(fileName = name, sizeBytes = size, mimeType = mime)
    }

    fun openDestinationStream(
        context: Context,
        fileName: String,
        mimeType: String,
        saveToDownloads: Boolean,
        saveMediaToGallery: Boolean = true,
        customFolderUri: String? = null
    ): SavedFileTarget {
        val sanitizedName = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "received_file" }
        val resolvedMime = mimeType.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: guessMimeType(sanitizedName)
            ?: "application/octet-stream"

        val isImage = resolvedMime.startsWith("image/")
        val isVideo = resolvedMime.startsWith("video/")

        // 1. Save photos & videos to Gallery (Pictures/LocalSend or Movies/LocalSend) if enabled
        if (saveMediaToGallery && (isImage || isVideo)) {
            openMediaGalleryTarget(context, sanitizedName, resolvedMime, isImage)?.let { return it }
        }

        // 2. Save files to user-selected SAF folder if configured
        if (!customFolderUri.isNullOrBlank()) {
            openCustomFolderTarget(context, customFolderUri, sanitizedName, resolvedMime)?.let { return it }
        }

        // 3. Default: Downloads/LocalSend (or app-private Downloads if saveToDownloads == false)
        if (saveToDownloads && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, sanitizedName)
                put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/LocalSend")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                val stream = resolver.openOutputStream(uri)
                if (stream != null) {
                    return SavedFileTarget(uri = uri, outputStream = stream)
                }
            }
        }

        val baseDir = if (saveToDownloads) {
            @Suppress("DEPRECATION")
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            File(downloads, "LocalSend").also { it.mkdirs() }
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "LocalSend").also { it.mkdirs() }
        }

        val destFile = resolveUniqueFile(baseDir, sanitizedName)
        return SavedFileTarget(
            uri = Uri.fromFile(destFile),
            outputStream = destFile.outputStream(),
            filePathForScanner = destFile.absolutePath
        )
    }

    private fun openMediaGalleryTarget(
        context: Context,
        fileName: String,
        mimeType: String,
        isImage: Boolean
    ): SavedFileTarget? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = if (isImage) {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val relativeDir = if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$relativeDir/LocalSend")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return null
            val stream = runCatching { resolver.openOutputStream(uri) }.getOrNull() ?: return null
            return SavedFileTarget(uri = uri, outputStream = stream)
        }

        @Suppress("DEPRECATION")
        val pubDir = Environment.getExternalStoragePublicDirectory(
            if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES
        )
        val dir = File(pubDir, "LocalSend").also { it.mkdirs() }
        val destFile = resolveUniqueFile(dir, fileName)
        return runCatching {
            SavedFileTarget(
                uri = Uri.fromFile(destFile),
                outputStream = destFile.outputStream(),
                filePathForScanner = destFile.absolutePath
            )
        }.getOrNull()
    }

    private fun openCustomFolderTarget(
        context: Context,
        treeUriString: String,
        fileName: String,
        mimeType: String
    ): SavedFileTarget? {
        return runCatching {
            val treeUri = Uri.parse(treeUriString)
            val resolver = context.contentResolver
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val createdUri = DocumentsContract.createDocument(resolver, parentDocUri, mimeType, fileName)
                ?: return null
            val stream = resolver.openOutputStream(createdUri) ?: return null
            SavedFileTarget(uri = createdUri, outputStream = stream)
        }.getOrNull()
    }

    fun finalizeMediaStoreItem(context: Context, target: SavedFileTarget) {
        val uri = target.uri
        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(uri, values, null, null)
            }
        }
        target.filePathForScanner?.let { path ->
            runCatching {
                MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
            }
        }
    }

    fun finalizeMediaStoreItem(context: Context, uri: Uri?) {
        if (uri == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (uri.scheme == "content") {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(uri, values, null, null)
            }
        }
    }

    fun extractFolderLabel(treeUri: Uri): String {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            docId.substringAfter(':', docId).ifBlank { "Selected Folder" }
        }.getOrDefault("Selected Folder")
    }

    fun openFileUri(context: Context, uri: Uri, mimeType: String? = null, fileName: String? = null) {
        val resolvedMime = mimeType
            ?: fileName?.let { guessMimeType(it) }
            ?: context.contentResolver.getType(uri)
            ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, resolvedMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, "Open with")) }
    }

    fun openDownloadsFolder(context: Context) {
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun resolveUniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($index)$ext")
            index++
        }
        return candidate
    }

    fun guessMimeType(fileName: String): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }
}
