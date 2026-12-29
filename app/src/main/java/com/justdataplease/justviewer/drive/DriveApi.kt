package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.DriveUser
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Media
import com.justdataplease.justviewer.music.MusicFile
import com.justdataplease.justviewer.music.MusicIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Google Drive REST API v3, read-only. The OkHttp client adds the access token (see AuthInterceptor). */
class DriveApi(private val http: OkHttpClient, private val retryWait: Long = 1_000) : DriveSource {

    override suspend fun user(): DriveUser {
        val user = get("/about", mapOf("fields" to "user(displayName,emailAddress,photoLink)")).optJSONObject("user")
            ?: throw DriveException(500, "Google Drive didn't return the account.")
        return DriveUser(user.optString("displayName"), user.optString("emailAddress"), user.optString("photoLink").ifEmpty { null })
    }

    override suspend fun myDrive(): FolderRef {
        val root = get("/files/root", mapOf("fields" to "id"))
        return FolderRef(root.getString("id"), "My Drive")
    }

    /** A folder by its ID, for links. A shared drive's folder is listed like any shared folder, without the drive. */
    suspend fun folderRef(id: String): FolderRef {
        val f = get("/files/$id", mapOf("fields" to "id,name,mimeType", "supportsAllDrives" to "true"))
        if (f.optString("mimeType") != DriveJson.FOLDER_MIME) throw DriveException(400, "This link opens a file, not a folder.")
        return FolderRef(f.getString("id"), f.optString("name").ifEmpty { "Shared folder" })
    }

    override suspend fun folders(location: FolderLocation): List<FolderRef> {
        val found = ArrayList<FolderRef>()
        fun collect(files: JSONArray) {
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                found += FolderRef(f.getString("id"), f.optString("name"), f.optString("driveId").ifEmpty { null })
            }
        }
        val folder = "mimeType = '${DriveJson.FOLDER_MIME}' and trashed = false"
        when (location) {
            is FolderLocation.Children ->
                list("${DriveJson.quote(location.folder.id)} in parents and $folder", "id,name,driveId", location.folder.driveId, onPage = ::collect)
            FolderLocation.SharedWithMe ->
                list("sharedWithMe and $folder", "id,name,driveId", null, onPage = ::collect)
            is FolderLocation.Search ->
                list("name contains ${DriveJson.quote(location.text)} and $folder", "id,name,driveId", null, allDrives = true, limit = 200, onPage = ::collect)
            FolderLocation.SharedDrives -> {
                var token: String? = null
                do {
                    val page = get("/drives", buildMap {
                        put("pageSize", "100")
                        put("fields", "nextPageToken,drives(id,name)")
                        token?.let { put("pageToken", it) }
                    })
                    val drives = page.optJSONArray("drives") ?: JSONArray()
                    for (i in 0 until drives.length()) {
                        val d = drives.getJSONObject(i)
                        found += FolderRef(d.getString("id"), d.optString("name"), d.getString("id"))
                    }
                    token = page.optString("nextPageToken").ifEmpty { null }
                } while (token != null)
            }
            FolderLocation.Projects, is FolderLocation.Buckets -> Unit // Cloud Storage, see GcsApi.
        }
        return found.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    override suspend fun preview(folder: FolderRef, limit: Int): FolderPreview {
        val items = ArrayList<Media>()
        var more = false
        list(
            DriveJson.childrenQuery(listOf(folder.id), withFolders = false), DriveJson.MEDIA_FIELDS, folder.driveId,
            limit = limit, onMore = { more = true },
        ) { files ->
            for (i in 0 until files.length()) DriveJson.parseMedia(files.getJSONObject(i), folder.id)?.let(items::add)
        }
        return FolderPreview(items.sortedByDescending { it.takenAt }, more)
    }

    override suspend fun scan(root: FolderRef, includeSubfolders: Boolean, onProgress: (soFar: LibraryIndex) -> Unit): LibraryIndex {
        val items = ArrayList<Media>()
        val folders = scanTree(root, includeSubfolders, DriveJson.MEDIA_FIELDS, DriveJson.MEDIA_TYPES,
            onFile = { f, parent -> DriveJson.parseMedia(f, parent)?.let(items::add) },
            onPage = { onProgress(LibraryIndex(root, includeSubfolders, ArrayList(items), LinkedHashMap(it), 0)) },
        )
        return LibraryIndex(root, includeSubfolders, items, folders, System.currentTimeMillis())
    }

    suspend fun scanMusic(root: FolderRef, progress: (Int) -> Unit): MusicIndex {
        val files = ArrayList<MusicFile>()
        var count = 0
        // Drive often lists FLAC and sidecars as application/octet-stream. Filter by name after listing.
        val folders = scanTree(root, true, "id,name,parents,mimeType,modifiedTime,size,version", null,
            onFile = { f, parent ->
                val revision = f.optString("version").ifEmpty { f.optString("modifiedTime") + ":" + f.optString("size") }
                MusicFile.from(f.getString("id"), f.optString("name"), parent, revision, f.optString("mimeType"), f.optLong("size"))?.let {
                    files += it
                    if (it.kind == MusicFile.Kind.Audio) count++
                }
            },
            onPage = { progress(count) },
        )
        return MusicIndex(root, folders, files)
    }

    /**
     * Reads the tree a level at a time, several requests at once; a page Google is slow or busy with is asked again.
     * Drive answers some big requests with "Internal Error" or not in time, again and again, so a request that keeps
     * failing is split into fewer folders and smaller pages, and the rest of the read stays that small. A folder that
     * fails even alone, in pages of 100, is left out; the read goes on and ends with [PartlyRead].
     */
    private suspend fun scanTree(
        root: FolderRef, includeSubfolders: Boolean, fields: String, types: String?,
        onFile: (JSONObject, String) -> Unit, onPage: (Map<String, DriveFolder>) -> Unit,
    ): Map<String, DriveFolder> = coroutineScope {
        val folders = LinkedHashMap<String, DriveFolder>()
        folders[root.id] = DriveFolder(root.id, root.name, null)
        val seen = HashSet<String>()
        val lock = Any()
        val gate = Semaphore(SCAN_PARALLEL)
        val batchSize = AtomicInteger(SCAN_BATCH)
        val pageSize = AtomicInteger(SCAN_PAGE)
        val skipped = ArrayList<DriveException>()
        var level = listOf(root.id)

        suspend fun read(batch: List<String>, page: Int, next: MutableList<String>) {
            val smallest = batch.size == 1 && page <= SCAN_PAGE_MIN
            val batchSet = batch.toSet()
            try {
                list(
                    DriveJson.childrenQuery(batch, includeSubfolders, types), fields, root.driveId,
                    pageSize = page, tries = if (smallest) SCAN_TRIES else SPLIT_TRIES,
                ) { files ->
                    synchronized(lock) {
                        for (i in 0 until files.length()) {
                            val f = files.getJSONObject(i)
                            val id = f.optString("id")
                            if (!seen.add(id)) continue
                            val parents = f.optJSONArray("parents")
                            val parent = (0 until (parents?.length() ?: 0)).map { parents!!.getString(it) }.firstOrNull { it in batchSet }
                                ?: batch.singleOrNull() ?: continue
                            if (f.optString("mimeType") == DriveJson.FOLDER_MIME) {
                                folders[id] = DriveFolder(id, f.optString("name"), parent)
                                next += id
                            } else {
                                onFile(f, parent)
                            }
                        }
                        onPage(folders)
                    }
                }
            } catch (e: IOException) {
                val failed = (e is DriveException && e.busy) || e is InterruptedIOException
                if (!failed) throw e
                if (smallest) {
                    // Drive's own error on one folder: read the rest. No answer in time is the network, which stops the read.
                    if (e is DriveException && e.code >= 500) synchronized(lock) { skipped += e } else throw e
                    return
                }
                // A quarter of the folders and of the page. Pages already read come again; files seen before are skipped.
                val smallerPage = pageSize.updateAndGet { minOf(it, maxOf(SCAN_PAGE_MIN, page / 4)) }
                val smallerBatch = if (batch.size == 1) 1 else batchSize.updateAndGet { minOf(it, (batch.size + 3) / 4) }
                batch.chunked(smallerBatch).forEach { read(it, smallerPage, next) }
            }
        }

        while (level.isNotEmpty()) {
            val next = ArrayList<String>()
            // One request covers several folders; Drive rejects queries with too many "in parents" terms.
            level.chunked(batchSize.get()).map { batch ->
                launch { gate.withPermit { read(batch, pageSize.get(), next) } }
            }.joinAll()
            level = next
        }
        if (skipped.isNotEmpty()) {
            if (seen.isEmpty() && folders.size == 1) throw skipped.first()
            throw PartlyRead(skipped.size, skipped.first())
        }
        folders
    }

    override suspend fun contentSearch(text: String, root: FolderRef): Set<String> {
        val ids = HashSet<String>()
        list(
            "fullText contains ${DriveJson.quote(text)} and trashed = false and ${DriveJson.MEDIA_TYPES}", "id", root.driveId,
            allDrives = root.driveId == null, limit = 2000,
        ) { files -> for (i in 0 until files.length()) ids += files.getJSONObject(i).getString("id") }
        return ids
    }

    override suspend fun download(item: Media, out: OutputStream, onBytes: (Long) -> Unit) {
        val response = http.newCall(Request.Builder().url(mediaUrl(item)).build()).await()
        response.use {
            if (!it.isSuccessful) throw DriveException(it.code, DriveJson.errorMessage(it.code, it.body?.string()))
            withContext(Dispatchers.IO) {
                val input = it.body!!.byteStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    total += read
                    onBytes(total)
                }
            }
        }
    }

    override fun mediaUrl(item: Media): String = mediaUrl(item.id)
    fun mediaUrl(id: String): String = "$BASE/files/$id?alt=media&supportsAllDrives=true"

    private suspend fun list(
        q: String,
        fields: String,
        driveId: String?,
        allDrives: Boolean = false,
        limit: Int = Int.MAX_VALUE,
        onMore: () -> Unit = {},
        pageSize: Int = 1000,
        tries: Int = TRIES,
        onPage: (JSONArray) -> Unit,
    ) {
        var token: String? = null
        var count = 0
        do {
            val page = get("/files", tries = tries, params = buildMap {
                put("q", q)
                put("fields", "nextPageToken,files($fields)")
                put("pageSize", minOf(pageSize, limit - count).toString())
                put("supportsAllDrives", "true")
                put("includeItemsFromAllDrives", "true")
                when {
                    driveId != null -> { put("corpora", "drive"); put("driveId", driveId) }
                    allDrives -> put("corpora", "allDrives")
                }
                token?.let { put("pageToken", it) }
            })
            val files = page.optJSONArray("files") ?: JSONArray()
            count += files.length()
            onPage(files)
            token = page.optString("nextPageToken").ifEmpty { null }
            if (token != null && count >= limit) onMore()
        } while (token != null && count < limit)
    }

    private suspend fun get(path: String, params: Map<String, String>, tries: Int = TRIES): JSONObject {
        val url = "$BASE$path".toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        return retrying(tries, retryWait) {
            http.newCall(Request.Builder().url(url).build()).await().use {
                val body = withContext(Dispatchers.IO) { it.body?.string() }
                if (!it.isSuccessful) throw DriveException(it.code, DriveJson.errorMessage(it.code, body), DriveJson.busy(it.code, body))
                JSONObject(body ?: "{}")
            }
        }
    }

    private companion object {
        const val BASE = "https://www.googleapis.com/drive/v3"
        const val SCAN_BATCH = 25
        const val SCAN_PARALLEL = 4
        const val SCAN_PAGE = 1000
        const val SCAN_PAGE_MIN = 100

        /**
         * Screens wait a few seconds at most; a folder read asks twice before making the request smaller, and waits out
         * about half a minute of trouble on its smallest one.
         */
        const val TRIES = 3
        const val SPLIT_TRIES = 2
        const val SCAN_TRIES = 6
    }
}

/** Runs the call on OkHttp's dispatcher and cancels it with the coroutine. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }

        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { cancel() }
}
