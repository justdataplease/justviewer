package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.DriveUser
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Media
import java.io.OutputStream

/** Where the folder picker is looking. */
sealed interface FolderLocation {
    /** Subfolders of a Drive folder, or the "folders" (prefixes) under a Cloud Storage prefix. */
    data class Children(val folder: FolderRef) : FolderLocation
    data object SharedWithMe : FolderLocation
    data object SharedDrives : FolderLocation
    data class Search(val text: String) : FolderLocation

    /** The Google Cloud projects the account can see. */
    data object Projects : FolderLocation

    /** The Cloud Storage buckets of a Google Cloud project. */
    data class Buckets(val project: String) : FolderLocation
}

data class FolderPreview(val items: List<Media>, val hasMore: Boolean)

/** Somewhere photos live, read-only: Google Drive ([DriveApi], [DemoDrive]) or Cloud Storage ([GcsApi]). */
interface MediaSource {
    suspend fun folders(location: FolderLocation): List<FolderRef>
    suspend fun preview(folder: FolderRef, limit: Int = 12): FolderPreview
    suspend fun scan(root: FolderRef, includeSubfolders: Boolean, onProgress: (found: Int) -> Unit): LibraryIndex

    /** The source's own full-text search, limited to photos and videos; returns file ids. */
    suspend fun contentSearch(text: String, root: FolderRef): Set<String>

    /** Streams the original file. [onBytes] receives the running total. */
    suspend fun download(item: Media, out: OutputStream, onBytes: (Long) -> Unit)

    /** URL of the original file, for video playback and full-resolution zoom. */
    fun mediaUrl(item: Media): String
}

/** Google Drive, which also knows the signed-in account and the My Drive root. */
interface DriveSource : MediaSource {
    suspend fun user(): DriveUser
    suspend fun myDrive(): FolderRef
}

class DriveException(val code: Int, message: String) : java.io.IOException(message)

/** A message for people, not Java's: network failures read as such, the rest keep their own words or [fallback]. */
fun Throwable.readable(fallback: String): String = when (this) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException ->
        "No internet connection. Check it and try again."
    is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "Google didn't answer in time. Try again."
    is javax.net.ssl.SSLException -> "Couldn't connect securely to Google. Check the network and try again."
    else -> message?.takeIf { it.isNotBlank() } ?: fallback
}
