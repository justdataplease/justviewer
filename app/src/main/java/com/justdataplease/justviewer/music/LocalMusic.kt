package com.justdataplease.justviewer.music

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.FolderRef
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

/** Android's folder picker grants read access to just this tree, including removable storage. */
suspend fun scanLocal(resolver: ContentResolver, tree: Uri, progress: (Int) -> Unit): MusicIndex {
    val rootId = DocumentsContract.getTreeDocumentId(tree)
    val rootUri = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
    val name = resolver.query(rootUri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    val root = FolderRef(tree.toString(), name ?: "Music")
    val folders = linkedMapOf(root.id to DriveFolder(root.id, root.name, null))
    val queue = ArrayDeque<String>().apply { add(rootId) }
    val seen = hashSetOf(rootId)
    val files = ArrayList<MusicFile>()
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
    var count = 0
    while (queue.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val parent = queue.removeFirst()
        val folder = if (parent == rootId) root.id else parent
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val cursor = resolver.query(children, columns, null, null, null) ?: throw IOException("Couldn't read this folder.")
        cursor.use {
            while (it.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val id = it.getString(0) ?: continue
                if (!seen.add(id)) continue
                val fileName = it.getString(1) ?: continue
                // Android makes this one itself, for its own covers.
                if (fileName == ".thumbnails") continue
                val mime = it.getString(2).orEmpty()
                if (mime == Document.MIME_TYPE_DIR) {
                    folders[id] = DriveFolder(id, fileName, folder)
                    queue.add(id)
                } else {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    val version = "${it.getLong(3)}:${it.getLong(4)}"
                    val file = MusicFile.from(uri.toString(), fileName, folder, version, mime, it.getLong(4)) ?: continue
                    files += file
                    if (file.kind == MusicFile.Kind.Audio) count++
                }
            }
        }
        progress(count)
    }
    return MusicIndex(root, folders, files)
}
