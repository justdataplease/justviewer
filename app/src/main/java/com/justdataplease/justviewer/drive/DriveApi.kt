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
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Google Drive REST API v3, read-only. The OkHttp client adds the access token (see AuthInterceptor) of [account]. */
class DriveApi(
    private val http: OkHttpClient, private val retryWait: Long = 1_000, private val account: () -> String? = { null },
) : DriveSource {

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
        val start = changesStart(root, dated())
        val items = ArrayList<Media>()
        val folders = scanTree(listOf(top(root)), root.driveId, includeSubfolders, DriveJson.MEDIA_FIELDS, DriveJson.MEDIA_TYPES,
            onFile = { f, parent -> DriveJson.parseMedia(f, parent)?.let(items::add) },
            onPage = { onProgress(LibraryIndex(root, includeSubfolders, ArrayList(items), LinkedHashMap(it), 0)) },
        )
        return LibraryIndex(root, includeSubfolders, items, folders, System.currentTimeMillis(), start)
    }

    override suspend fun update(known: LibraryIndex): LibraryIndex? {
        val now = changed(dated(), known.cursor, known.root, known.includeSubfolders, known.folders, known.items,
            DriveJson.MEDIA_FIELDS, DriveJson.MEDIA_TYPES, { it.id }, { it.folderId }, ::photo) ?: return null
        val (items, all) = finished(now.files, known)
        // Without an answer about all the unfinished ones the time moves an hour at most: the next check asks for them again,
        // but not for ever.
        val time = System.currentTimeMillis()
        val at = if (all) time else minOf(time, known.scannedAt + 60 * 60 * 1000L)
        return known.copy(items = items, folders = now.folders, scannedAt = at, cursor = now.cursor)
    }

    /** A camera's date has no time zone and is read in the phone's: in another zone the folder is listed once again. */
    private fun dated() = account()?.let { "$it/${ZoneId.systemDefault().id}" }

    /** Opening or starring a photo is a change to Drive too. Then only the link is new, and [old] stays as it is. */
    private fun photo(f: JSONObject, parent: String, old: Media?): Media? = DriveJson.parseMedia(f, parent)?.let {
        if (old?.thumbnailLink != null && old.copy(thumbnailLink = it.thumbnailLink) == it) old else it
    }

    /**
     * Drive makes a new photo's thumbnail and reads its date some time after the upload: asks again for those that had
     * none at the last check, until they are a day old. The same goes for a photo that was replaced. Also
     * tells whether Drive answered about all of them.
     */
    private suspend fun finished(items: List<Media>, known: LibraryIndex): Pair<List<Media>, Boolean> {
        val dayBefore = known.scannedAt - 24 * 60 * 60 * 1000L
        fun uploaded(item: Media) = maxOf(item.createdAt, item.modifiedAt)
        val waiting = items.filter { (it.thumbnailLink == null || it.width == 0) && uploaded(it) > dayBefore }.associateBy { it.id }
        if (waiting.isEmpty()) return items to true
        val news = HashMap<String, Media>()
        var failed = 0
        val since = Instant.ofEpochMilli(waiting.values.minOf(::uploaded))
        suspend fun ask(page: Int, tries: Int, folders: Int) {
            for (parents in waiting.values.mapNotNull { it.folderId }.distinct().chunked(folders)) try {
                list(
                    DriveJson.childrenQuery(parents, withFolders = false) + " and (createdTime >= '$since' or modifiedTime >= '$since')",
                    DriveJson.MEDIA_FIELDS, known.root.driveId, pageSize = page, tries = tries,
                ) { files ->
                    for (i in 0 until files.length()) {
                        val f = files.getJSONObject(i)
                        val old = waiting[f.optString("id")] ?: continue
                        photo(f, old.folderId ?: continue, old)?.takeIf { it != old }?.let { news[it.id] = it }
                    }
                }
            } catch (e: DriveException) {
                // Drive's own error on one folder: ask for the others, unless it goes on like that.
                if (folders > 1 || e.code < 500 || ++failed > 3) throw e
            }
        }
        try {
            try {
                ask(SCAN_PAGE, SPLIT_TRIES, SCAN_BATCH)
            } catch (e: IOException) {
                if (!tooMuch(e)) throw e
                ask(SCAN_PAGE_MIN, TRIES, 1)
            }
        } catch (e: IOException) {
            if (e is DriveException && !e.busy) throw e
            failed++
        }
        return (if (news.isEmpty()) items else items.map { news[it.id] ?: it }) to (failed == 0)
    }

    private fun top(root: FolderRef) = DriveFolder(root.id, root.name, null)

    private fun musicFile(f: JSONObject, parent: String, old: MusicFile?): MusicFile? {
        // Drive counts a new version for every star and share as well. The checksum only changes with the sound, so the
        // tags and the cached song stay. Files saved before 0.7.0 keep their version until Drive has a new one.
        val version = f.optString("version")
        val revision = version.takeIf { it.isNotEmpty() && it == old?.version }
            ?: f.optString("md5Checksum").ifEmpty { version }.ifEmpty { f.optString("modifiedTime") + ":" + f.optString("size") }
        return MusicFile.from(f.getString("id"), f.optString("name"), parent, revision, f.optString("mimeType"), f.optLong("size"))
    }

    suspend fun updateMusic(known: MusicIndex): MusicIndex? {
        val now = changed(account(), known.cursor, known.root, true, known.folders, known.files, MUSIC_FIELDS, null, { it.id }, { it.folderId }, ::musicFile)
            ?: return null
        return known.copy(files = now.files, folders = now.folders, scannedAt = System.currentTimeMillis(), cursor = now.cursor)
    }

    suspend fun scanMusic(root: FolderRef, known: MusicIndex? = null, progress: (Int) -> Unit): MusicIndex {
        val start = changesStart(root, account())
        val old = known?.files.orEmpty().associateBy { it.id }
        val files = ArrayList<MusicFile>()
        var count = 0
        var folders: Map<String, DriveFolder> = emptyMap()
        var complete = true
        // Drive often lists FLAC and sidecars as application/octet-stream. Filter by name after listing.
        try {
            scanTree(listOf(top(root)), root.driveId, true, MUSIC_FIELDS, null,
                onFile = { f, parent ->
                    musicFile(f, parent, old[f.optString("id")])?.let {
                        files += it
                        if (it.kind == MusicFile.Kind.Audio) count++
                    }
                },
                onPage = {
                    folders = it
                    progress(count)
                },
            )
        } catch (_: PartlyRead) {
            complete = false
        }
        // Undated, like a gallery read in part: shown, and read again next time.
        return MusicIndex(root, folders, files, if (complete) System.currentTimeMillis() else 0, start.takeIf { complete })
    }

    /**
     * The place in Drive's list of changes to go on from after a read that starts now, or null to list the folder again
     * next time. Drive keeps one list per account and per shared drive, and it is only sure to name everything in the
     * account's own folders and in that shared drive. It goes with [who] reads it.
     */
    private suspend fun changesStart(root: FolderRef, who: String?): String? {
        if (who == null) return null
        return try {
            val f = get("/files/${root.id}", mapOf("fields" to "ownedByMe,trashed", "supportsAllDrives" to "true"), tries = 1)
            // Drive wouldn't name the contents of a folder that comes back from the trash.
            if (root.driveId == null && !f.optBoolean("ownedByMe") || f.optBoolean("trashed")) return null
            val token = get("/changes/startPageToken", buildMap {
                put("supportsAllDrives", "true")
                root.driveId?.let { put("driveId", it) }
            }, tries = 1).optString("startPageToken")
            if (token.isEmpty()) null else "$who $token"
        } catch (_: IOException) {
            null
        }
    }

    private fun isFolder(f: JSONObject) = f.optString("mimeType") == DriveJson.FOLDER_MIME

    /** Google failed on the request or didn't answer in time; a smaller one may work. */
    private fun tooMuch(e: IOException) = (e is DriveException && e.busy) || e is InterruptedIOException

    private class Changed<T>(val files: List<T>, val folders: Map<String, DriveFolder>, val cursor: String)

    /**
     * A tree read before, with Drive's changes since [cursor] put in: one small request when there is nothing new. A
     * folder that came into the tree is listed, as Drive doesn't name what was in it already. What didn't change comes
     * back as the same list and map. Null when the tree has to be listed again.
     */
    private suspend fun <T : Any> changed(
        who: String?, cursor: String?, root: FolderRef, includeSubfolders: Boolean, folders: Map<String, DriveFolder>, files: List<T>,
        fields: String, types: String?, id: (T) -> String, parent: (T) -> String?, parse: (JSONObject, String, T?) -> T?,
    ): Changed<T>? {
        if (who == null || cursor == null || cursor.substringBefore(' ') != who) return null
        // The newest state of each file; null for one that is gone or in the trash.
        val changes = LinkedHashMap<String, JSONObject?>()
        var next = cursor.substringAfter(' ')
        var size = SCAN_PAGE
        suspend fun ask(tries: Int) = get("/changes", tries = tries, params = buildMap {
            put("pageToken", next)
            put("pageSize", size.toString())
            put("fields", "nextPageToken,newStartPageToken,changes(fileId,file(trashed,$fields))")
            put("supportsAllDrives", "true")
            put("includeItemsFromAllDrives", "true")
            root.driveId?.let { put("driveId", it) }
        })
        var folderTrashed = false
        do {
            val page = try {
                try {
                    ask(if (size > SCAN_PAGE_MIN) SPLIT_TRIES else TRIES)
                } catch (e: IOException) {
                    // As in a folder read: what Drive keeps failing on may work in smaller pages.
                    if (!tooMuch(e) || size == SCAN_PAGE_MIN) throw e
                    size = SCAN_PAGE_MIN
                    ask(TRIES)
                }
            } catch (e: DriveException) {
                // Drive doesn't know this place in the list any more.
                if (e.code == 400 || e.code == 404 || e.code == 410) return null else throw e
            }
            val list = page.optJSONArray("changes") ?: JSONArray()
            for (i in 0 until list.length()) {
                val change = list.getJSONObject(i)
                val file = change.optString("fileId").ifEmpty { continue } // a shared drive's own change
                val f = change.optJSONObject("file")
                val trashed = f?.optBoolean("trashed") == true
                if (trashed && isFolder(f) && file !in folders) folderTrashed = true
                changes[file] = f.takeUnless { trashed }
            }
            val more = page.optString("nextPageToken")
            next = more.ifEmpty { page.optString("newStartPageToken").ifEmpty { return null } }
            // After a long time away, listing the folder is less to read.
            if (changes.size > maxOf(MANY_CHANGES, files.size)) return null
        } while (more.isNotEmpty())
        if (root.id in changes && changes[root.id] == null) return null
        // The tree may lie in the folder that went to the trash.
        if (folderTrashed && get("/files/${root.id}", mapOf("fields" to "trashed", "supportsAllDrives" to "true")).optBoolean("trashed")) return null
        if (changes.isEmpty()) return Changed(files, folders, "$who $next")

        // Missing for a file this account can open but whose folder it can't see, so it isn't in the tree.
        fun parentOf(f: JSONObject) = f.optJSONArray("parents")?.optString(0)
        val tree = LinkedHashMap(folders)
        if (includeSubfolders) for ((file, f) in changes) when {
            file == root.id -> Unit
            f == null || !isFolder(f) -> tree.remove(file)
            else -> tree[file] = DriveFolder(file, f.optString("name"), parentOf(f))
        }
        // Moving a folder takes everything below it along, in or out.
        val children = tree.values.groupBy({ it.parentId }, { it.id })
        val inside = HashSet<String>()
        val queue = ArrayDeque(listOf(root.id))
        while (queue.isNotEmpty()) queue.removeFirst().let { if (inside.add(it)) queue += children[it].orEmpty() }
        tree.keys.retainAll(inside)

        val known = files.associateBy(id)
        val fresh = LinkedHashMap<String, T>()
        fun take(f: JSONObject, folder: String) {
            val file = f.optString("id")
            parse(f, folder, known[file])?.let { fresh[file] = it }
        }
        for ((file, f) in changes) if (f != null && !isFolder(f)) {
            val folder = parentOf(f)
            if (folder in tree) take(f, folder!!)
        }
        val added = tree.values.filter { it.id !in folders }
        // A new folder inside a new folder is found on the way.
        val tops = added.filter { it.parentId in folders }
        if (tops.isNotEmpty()) tree += scanTree(tops, root.driveId, true, fields, types, onFile = ::take, onPage = {})

        fun stays(file: T) = id(file) !in fresh && id(file) !in changes && parent(file) in tree
        val same = files.all { stays(it) || fresh[id(it)] == it } && fresh.keys.all { it in known }
        return Changed(if (same) files else files.filter(::stays) + fresh.values, if (tree == folders) folders else tree, "$who $next")
    }

    /**
     * Reads the tree a level at a time, several requests at once; a page Google is slow or busy with is asked again.
     * Drive answers some big requests with "Internal Error" or not in time, again and again, so a request that keeps
     * failing is split into fewer folders and smaller pages, and the rest of the read stays that small. A folder that
     * fails even alone, in pages of 100, is left out; the read goes on and ends with [PartlyRead].
     */
    private suspend fun scanTree(
        roots: List<DriveFolder>, driveId: String?, includeSubfolders: Boolean, fields: String, types: String?,
        onFile: (JSONObject, String) -> Unit, onPage: (Map<String, DriveFolder>) -> Unit,
    ): Map<String, DriveFolder> = coroutineScope {
        val folders = roots.associateByTo(LinkedHashMap()) { it.id }
        val seen = HashSet<String>()
        val lock = Any()
        val gate = Semaphore(SCAN_PARALLEL)
        val batchSize = AtomicInteger(SCAN_BATCH)
        val pageSize = AtomicInteger(SCAN_PAGE)
        val skipped = ArrayList<DriveException>()
        var level = roots.map { it.id }

        suspend fun read(batch: List<String>, page: Int, next: MutableList<String>) {
            val smallest = batch.size == 1 && page <= SCAN_PAGE_MIN
            val batchSet = batch.toSet()
            try {
                list(
                    DriveJson.childrenQuery(batch, includeSubfolders, types), fields, driveId,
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
                if (!tooMuch(e)) throw e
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
            if (seen.isEmpty() && folders.size == roots.size) throw skipped.first()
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

    override suspend fun download(item: Media, out: OutputStream, onBytes: (Long) -> Unit) =
        http.download(mediaUrl(item), out, DriveJson::errorMessage, onBytes)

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
        const val BASE = DriveJson.API
        const val MUSIC_FIELDS = "id,name,parents,mimeType,modifiedTime,size,version,md5Checksum"
        const val MANY_CHANGES = 2000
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

/** Copies a file to [out]; [error] words a refused request. */
suspend fun OkHttpClient.download(url: String, out: OutputStream, error: (Int, String?) -> String, onBytes: (Long) -> Unit) {
    newCall(Request.Builder().url(url).build()).await().use {
        if (!it.isSuccessful) throw DriveException(it.code, error(it.code, it.body?.string()))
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
