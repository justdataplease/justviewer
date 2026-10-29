package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.DriveUser
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Media
import java.io.OutputStream

/** Where the folder picker is looking. */
sealed interface FolderLocation {
    data class Children(val folder: FolderRef) : FolderLocation
    data object SharedWithMe : FolderLocation
    data object SharedDrives : FolderLocation
    data class Search(val text: String) : FolderLocation
}

data class FolderPreview(val items: List<Media>, val hasMore: Boolean)

/** Read-only view of Google Drive. [DriveApi] talks to Drive; [DemoDrive] serves generated sample photos. */
interface DriveSource {
    suspend fun user(): DriveUser
    suspend fun myDrive(): FolderRef
    suspend fun folders(location: FolderLocation): List<FolderRef>
    suspend fun preview(folder: FolderRef, limit: Int = 12): FolderPreview
    suspend fun scan(root: FolderRef, includeSubfolders: Boolean, onProgress: (found: Int) -> Unit): LibraryIndex

    /** Drive's own full-text search, limited to photos and videos; returns file ids. */
    suspend fun contentSearch(text: String, root: FolderRef): Set<String>

    /** Streams the original file. [onBytes] receives the running total. */
    suspend fun download(item: Media, out: OutputStream, onBytes: (Long) -> Unit)

    /** URL of the original file, for video playback and full-resolution zoom. */
    fun mediaUrl(item: Media): String
}

class DriveException(val code: Int, message: String) : java.io.IOException(message)
