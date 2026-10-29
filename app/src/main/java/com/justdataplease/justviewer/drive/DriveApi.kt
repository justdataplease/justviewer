package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.DriveUser
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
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
import java.io.OutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Google Drive REST API v3, read-only. The OkHttp client adds the access token (see AuthInterceptor). */
class DriveApi(private val http: OkHttpClient) : DriveSource {

    override suspend fun user(): DriveUser {
        val user = get("/about", mapOf("fields" to "user(displayName,emailAddress,photoLink)")).optJSONObject("user")
            ?: throw DriveException(500, "Google Drive didn't return the account.")
        return DriveUser(user.optString("displayName"), user.optString("emailAddress"), user.optString("photoLink").ifEmpty { null })
    }

    override suspend fun myDrive(): FolderRef {
        val root = get("/files/root", mapOf("fields" to "id"))
        return FolderRef(root.getString("id"), "My Drive")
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

    override suspend fun scan(root: FolderRef, includeSubfolders: Boolean, onProgress: (found: Int) -> Unit): LibraryIndex {
        val folders = LinkedHashMap<String, DriveFolder>()
        folders[root.id] = DriveFolder(root.id, root.name, null)
        val queue = ArrayDeque(listOf(root.id))
        val items = ArrayList<Media>()
        val seen = HashSet<String>()
        while (queue.isNotEmpty()) {
            // One request covers several folders; Drive rejects queries with too many "in parents" terms.
            val batch = buildList { while (size < SCAN_BATCH && queue.isNotEmpty()) add(queue.removeFirst()) }
            val batchSet = batch.toSet()
            list(DriveJson.childrenQuery(batch, includeSubfolders), DriveJson.MEDIA_FIELDS, root.driveId) { files ->
                for (i in 0 until files.length()) {
                    val f = files.getJSONObject(i)
                    val id = f.optString("id")
                    if (!seen.add(id)) continue
                    val parents = f.optJSONArray("parents")
                    val parent = (0 until (parents?.length() ?: 0)).map { parents!!.getString(it) }.firstOrNull { it in batchSet }
                    if (f.optString("mimeType") == DriveJson.FOLDER_MIME) {
                        folders[id] = DriveFolder(id, f.optString("name"), parent)
                        queue += id
                    } else {
                        DriveJson.parseMedia(f, parent)?.let(items::add)
                    }
                }
                onProgress(items.size)
            }
        }
        return LibraryIndex(root, includeSubfolders, items, folders, System.currentTimeMillis())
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

    override fun mediaUrl(item: Media): String = "$BASE/files/${item.id}?alt=media&supportsAllDrives=true"

    private suspend fun list(
        q: String,
        fields: String,
        driveId: String?,
        allDrives: Boolean = false,
        limit: Int = Int.MAX_VALUE,
        onMore: () -> Unit = {},
        onPage: (JSONArray) -> Unit,
    ) {
        var token: String? = null
        var count = 0
        do {
            val page = get("/files", buildMap {
                put("q", q)
                put("fields", "nextPageToken,files($fields)")
                put("pageSize", minOf(1000, limit - count).toString())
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

    private suspend fun get(path: String, params: Map<String, String>): JSONObject {
        val url = "$BASE$path".toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val response = http.newCall(Request.Builder().url(url).build()).await()
        return response.use {
            val body = withContext(Dispatchers.IO) { it.body?.string() }
            if (!it.isSuccessful) throw DriveException(it.code, DriveJson.errorMessage(it.code, body))
            JSONObject(body ?: "{}")
        }
    }

    private companion object {
        const val BASE = "https://www.googleapis.com/drive/v3"
        const val SCAN_BATCH = 25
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
