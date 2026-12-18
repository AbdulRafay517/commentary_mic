package com.commentarymic.app.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.data.db.SessionEntity
import com.commentarymic.app.data.db.sessionToJson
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

fun folderName(context: Context, treeUri: Uri): String? =
    documentName(context, DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri)))

fun validRecordingName(name: String): String {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "Name can't be empty" }
    require('/' !in trimmed) { "Name can't contain /" }
    return trimmed
}

private fun localFile(r: RecordingEntity): File? = r.fileUri.toUri().takeIf { it.scheme == "file" }?.path?.let(::File)

/** Renames in place; the provider may adjust the name, so the row keeps what it actually assigned. */
suspend fun renameRecording(context: Context, r: RecordingEntity, newName: String): RecordingEntity =
    withContext(Dispatchers.IO) {
        val name = validRecordingName(newName)
        val file = localFile(r)
        if (file != null) {
            // App-storage takes are named by id on disk; the display name lives in the row only.
            r.copy(displayName = name)
        } else {
            val renamed = DocumentsContract.renameDocument(context.contentResolver, r.fileUri.toUri(), "$name.m4a")
                ?: throw IOException("The folder refused the new name")
            val assigned = documentName(context, renamed)?.removeSuffix(".m4a") ?: name
            r.copy(displayName = assigned, fileUri = renamed.toString())
        }
    }

suspend fun deleteRecording(context: Context, r: RecordingEntity) = withContext(Dispatchers.IO) {
    val file = localFile(r)
    when {
        r.fileUri.isEmpty() -> Unit
        file != null -> if (!file.delete() && file.exists()) throw IOException("Could not delete ${file.name}")
        !DocumentsContract.deleteDocument(context.contentResolver, r.fileUri.toUri()) -> throw IOException("The folder refused the delete")
    }
}

fun shareIntent(context: Context, r: RecordingEntity): Intent {
    val uri = localFile(r)?.let { FileProvider.getUriForFile(context, "${context.packageName}.files", it) } ?: r.fileUri.toUri()
    return Intent(Intent.ACTION_SEND)
        .setType("audio/mp4")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TITLE, r.displayName)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private fun documentName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull()

/** NFR-08: the report stays on the phone until the user picks where to send it. */
suspend fun shareSessionReport(context: Context, sessions: List<SessionEntity>): Intent = withContext(Dispatchers.IO) {
    val file = File(context.cacheDir, "session-report.jsonl")
    file.writeText(sessions.joinToString("\n", postfix = "\n") { sessionToJson(it).toString() })
    Intent(Intent.ACTION_SEND)
        .setType("application/jsonl")
        .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "${context.packageName}.files", file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
