package com.jp.ytdownloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

data class SavedFile(val location: String, val uri: Uri?, val mime: String)

/** Copies a finished file from the app's private cache to where the user wants it. */
object MediaSaver {
    const val FOLDER = "YTDownloader"
    const val DEFAULT_LABEL = "Downloads/$FOLDER"

    fun mimeOf(file: File): String {
        val ext = file.extension.lowercase()
        return when (ext) {
            "opus" -> "audio/ogg"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    /** Saves into a folder the user picked (Storage Access Framework tree URI). */
    fun saveToFolder(context: Context, treeUri: Uri, source: File): SavedFile {
        val mime = mimeOf(source)
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri)
        )
        val doc = DocumentsContract.createDocument(resolver, parent, mime, source.name)
            ?: throw IllegalStateException("Could not create the file in the chosen folder. Try picking the folder again.")
        try {
            resolver.openOutputStream(doc)!!.use { out -> source.inputStream().use { it.copyTo(out) } }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, doc) }
            throw e
        }
        return SavedFile("${folderLabel(treeUri)}/${source.name}", doc, mime)
    }

    /** Saves into the phone's public Downloads/YTDownloader folder. */
    fun saveToDownloads(context: Context, source: File): SavedFile {
        val mime = mimeOf(source)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, source.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val collection: Uri = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Could not create the file in Downloads")
            try {
                resolver.openOutputStream(uri)!!.use { out -> source.inputStream().use { it.copyTo(out) } }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            SavedFile("$DEFAULT_LABEL/${source.name}", uri, mime)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
            dir.mkdirs()
            val target = uniqueFile(dir, source.name)
            source.copyTo(target, overwrite = false)
            android.media.MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
            // Android 7-9 can't share a plain file path with other apps, so no Open button there.
            SavedFile("$DEFAULT_LABEL/${target.name}", null, mime)
        }
    }

    /** Turns a tree URI like "primary:Movies/YouTube" into "Movies/YouTube". */
    fun folderLabel(treeUri: Uri): String {
        val id = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return "Chosen folder"
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':', "")
        val root = if (volume.equals("primary", ignoreCase = true)) "Phone" else "SD card"
        return if (path.isBlank()) root else path
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 1
        while (f.exists()) {
            f = File(dir, "${name.substringBeforeLast('.')} ($i).${name.substringAfterLast('.')}")
            i++
        }
        return f
    }
}
