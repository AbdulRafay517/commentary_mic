package com.commentarymic.app.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Copies a finished take somewhere the user can reach. Throws IOException or SecurityException on failure. */
typealias Exporter = suspend (file: File, displayName: String) -> Uri

fun safExporter(context: Context, treeUri: Uri): Exporter = { file, displayName ->
    withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        val created = DocumentsContract.createDocument(resolver, parent, "audio/mp4", displayName)
            ?: throw IOException("Folder refused a new file")
        try {
            val out = resolver.openOutputStream(created) ?: throw IOException("Cannot write to the folder")
            out.use { stream -> file.inputStream().use { it.copyTo(stream) } }
            val copied = documentSize(context, created)
            if (copied != file.length()) throw IOException("Copied $copied of ${file.length()} bytes")
            created
        } catch (e: IOException) {
            runCatching { DocumentsContract.deleteDocument(resolver, created) }
            throw e
        }
    }
}

private fun documentSize(context: Context, uri: Uri): Long =
    context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)
        ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L } ?: -1L

/** Keeps folder access across reboots; without it the grant dies with the process. */
fun persistFolder(context: Context, treeUri: Uri) {
    context.contentResolver.takePersistableUriPermission(
        treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
    )
}

fun folderName(context: Context, treeUri: Uri): String? {
    val doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
    return runCatching {
        context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
}
