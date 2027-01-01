package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.DriveUser
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Media
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException
import java.io.OutputStream
import kotlin.random.Random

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

    /** Reads every photo and video under [root]. [onProgress] gets the library found so far, undated, after each page. */
    suspend fun scan(root: FolderRef, includeSubfolders: Boolean, onProgress: (soFar: LibraryIndex) -> Unit): LibraryIndex

    /** [known] with only the changes since it was read, or null when the folder has to be listed again with [scan]. */
    suspend fun update(known: LibraryIndex): LibraryIndex? = null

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

/** [busy]: Google is overloaded or rate-limiting, so the same request may work in a moment. */
class DriveException(val code: Int, message: String, val busy: Boolean = code == 429 || code >= 500) : IOException(message)

/** A read that went through, but Google failed on [folders] of the folders every time; the rest came with the progress. */
class PartlyRead(val folders: Int, cause: DriveException) : IOException(
    "Google Drive couldn't read ${if (folders == 1) "1 folder" else "$folders folders"} (error ${cause.code}). Retry later.", cause,
)

/**
 * Runs [call] up to [tries] times while Google is busy or the network drops or times out, waiting about 1, 2, 4…
 * seconds in between, so a long folder read doesn't end over one slow answer.
 */
suspend fun <T> retrying(tries: Int, firstWait: Long = 1_000, call: suspend () -> T): T {
    var wait = firstWait
    repeat(tries - 1) {
        try {
            return call()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (e is DriveException && !e.busy) throw e
        }
        delay(wait + Random.nextLong(wait / 2 + 1))
        wait *= 2
    }
    return call()
}

/** A message for people, not Java's: network failures read as such, the rest keep their own words or [fallback]. */
fun Throwable.readable(fallback: String): String = when (this) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException ->
        "No internet connection. Check it and try again."
    is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "Google didn't answer in time. Try again."
    is javax.net.ssl.SSLException -> "Couldn't connect securely to Google. Check the network and try again."
    else -> message?.takeIf { it.isNotBlank() } ?: fallback
}
