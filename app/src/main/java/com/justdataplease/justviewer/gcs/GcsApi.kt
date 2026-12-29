package com.justdataplease.justviewer.gcs

import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Media
import com.justdataplease.justviewer.music.MusicFile
import com.justdataplease.justviewer.music.MusicIndex
import com.justdataplease.justviewer.drive.DriveException
import com.justdataplease.justviewer.drive.FolderLocation
import com.justdataplease.justviewer.drive.FolderPreview
import com.justdataplease.justviewer.drive.MediaSource
import com.justdataplease.justviewer.drive.await
import com.justdataplease.justviewer.drive.retrying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Cloud Storage JSON API, read-only. Private buckets use the signed-in account's token (added by AuthInterceptor
 * once Cloud Storage access is allowed); public buckets work without one.
 */
class GcsApi(private val http: OkHttpClient) : MediaSource {

    override suspend fun folders(location: FolderLocation): List<FolderRef> = when (location) {
        is FolderLocation.Children -> {
            val p = Gcs.path(location.folder)
            val found = ArrayList<FolderRef>()
            list(p.bucket, p.prefix, delimiter = true, fields = "nextPageToken,prefixes") { page ->
                val prefixes = page.optJSONArray("prefixes") ?: JSONArray()
                for (i in 0 until prefixes.length()) found += Gcs.Path(p.bucket, prefixes.getString(i)).ref()
            }
            found.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
        FolderLocation.Projects -> {
            val found = ArrayList<FolderRef>()
            var token: String? = null
            do {
                val page = get(PROJECTS.newBuilder().apply {
                    addQueryParameter("filter", "lifecycleState:ACTIVE")
                    addQueryParameter("pageSize", "500")
                    addQueryParameter("fields", "nextPageToken,projects(projectId,name)")
                    token?.let { addQueryParameter("pageToken", it) }
                }.build())
                val projects = page.optJSONArray("projects") ?: JSONArray()
                for (i in 0 until projects.length()) {
                    val p = projects.getJSONObject(i)
                    found += Gcs.projectRef(p.getString("projectId"), p.optString("name"))
                }
                token = page.optString("nextPageToken").ifEmpty { null }
            } while (token != null)
            found.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
        is FolderLocation.Buckets -> {
            val found = ArrayList<FolderRef>()
            var token: String? = null
            do {
                val page = get(BASE.newBuilder().addPathSegment("b").apply {
                    addQueryParameter("project", location.project)
                    addQueryParameter("maxResults", "1000")
                    addQueryParameter("fields", "nextPageToken,items(name)")
                    token?.let { addQueryParameter("pageToken", it) }
                }.build())
                val items = page.optJSONArray("items") ?: JSONArray()
                for (i in 0 until items.length()) found += Gcs.Path(items.getJSONObject(i).getString("name"), "").ref()
                token = page.optString("nextPageToken").ifEmpty { null }
            } while (token != null)
            found.sortedBy { it.name }
        }
        else -> emptyList()
    }

    override suspend fun preview(folder: FolderRef, limit: Int): FolderPreview {
        val p = Gcs.path(folder)
        val items = ArrayList<Media>()
        var more = false
        list(p.bucket, p.prefix, delimiter = true, fields = OBJECT_FIELDS, pages = 1) { page ->
            val objects = page.optJSONArray("items") ?: JSONArray()
            for (i in 0 until objects.length()) Gcs.parseObject(objects.getJSONObject(i), p.bucket)?.let(items::add)
            if (page.has("nextPageToken")) more = true
        }
        val sorted = items.sortedByDescending { it.takenAt }
        return FolderPreview(sorted.take(limit), more || sorted.size > limit)
    }

    override suspend fun scan(root: FolderRef, includeSubfolders: Boolean, onProgress: (soFar: LibraryIndex) -> Unit): LibraryIndex {
        val p = Gcs.path(root)
        val folders = LinkedHashMap<String, DriveFolder>()
        folders[root.id] = DriveFolder(root.id, root.name, null)
        val items = ArrayList<Media>()
        // Without a delimiter one listing returns every object under the prefix, subfolders included.
        list(p.bucket, p.prefix, delimiter = !includeSubfolders, fields = OBJECT_FIELDS, tries = SCAN_TRIES) { page ->
            val objects = page.optJSONArray("items") ?: JSONArray()
            for (i in 0 until objects.length()) {
                val media = Gcs.parseObject(objects.getJSONObject(i), p.bucket) ?: continue
                media.folderId?.let { Gcs.addFolderChain(it, root.id, folders) }
                items += media
            }
            onProgress(LibraryIndex(root, includeSubfolders, ArrayList(items), LinkedHashMap(folders), 0))
        }
        return LibraryIndex(root, includeSubfolders, items, folders, System.currentTimeMillis())
    }

    suspend fun scanMusic(root: FolderRef, progress: (Int) -> Unit): MusicIndex {
        val p = Gcs.path(root)
        val folders = linkedMapOf(root.id to DriveFolder(root.id, root.name, null))
        val files = ArrayList<MusicFile>()
        var count = 0
        list(p.bucket, p.prefix, delimiter = false, fields = "nextPageToken,items(name,contentType,generation,size)", tries = SCAN_TRIES) { page ->
            val objects = page.optJSONArray("items") ?: JSONArray()
            for (i in 0 until objects.length()) {
                val o = objects.getJSONObject(i)
                val name = o.getString("name")
                if (!name.startsWith(p.prefix)) continue
                val id = "gs://${p.bucket}/$name"
                val parent = id.substringBeforeLast('/') + "/"
                // Preserve folder markers and folders that don't contain a supported audio file.
                Gcs.addFolderChain(parent, root.id, folders)
                if (name.endsWith('/')) continue
                val file = MusicFile.from(id, name.substringAfterLast('/'), parent, o.getString("generation"),
                    o.optString("contentType"), o.optLong("size")) ?: continue
                files += file
                if (file.kind == MusicFile.Kind.Audio) count++
            }
            progress(count)
        }
        return MusicIndex(root, folders, files)
    }

    override suspend fun contentSearch(text: String, root: FolderRef): Set<String> = emptySet()

    override suspend fun download(item: Media, out: OutputStream, onBytes: (Long) -> Unit) {
        val response = http.newCall(Request.Builder().url(mediaUrl(item)).build()).await()
        response.use {
            if (!it.isSuccessful) throw DriveException(it.code, Gcs.errorMessage(it.code, it.body?.string()))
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

    fun mediaUrl(id: String): String {
        val path = id.removePrefix("gs://")
        val bucket = path.substringBefore('/')
        val name = path.substringAfter('/')
        return MEDIA.newBuilder().addPathSegment(bucket).addPathSegment("o").addPathSegment(name)
            .addQueryParameter("alt", "media").build().toString()
    }

    /** The first [length] bytes of the object (its EXIF block and embedded thumbnail for most JPEGs). */
    suspend fun head(item: Media, length: Int = HEAD_BYTES): ByteArray? {
        val request = Request.Builder().url(mediaUrl(item)).header("Range", "bytes=0-${length - 1}").build()
        return http.newCall(request).await().use { r ->
            if (!r.isSuccessful) return null
            withContext(Dispatchers.IO) { r.body?.byteStream()?.let { readUpTo(it, length) } }
        }
    }

    /** The whole object, or null when it is bigger than [maxBytes]. */
    suspend fun bytes(item: Media, maxBytes: Long = MAX_FULL_BYTES): ByteArray? {
        if (item.size > maxBytes) return null
        return http.newCall(Request.Builder().url(mediaUrl(item)).build()).await().use { r ->
            if (!r.isSuccessful) return null
            withContext(Dispatchers.IO) { r.body?.byteStream()?.let { readUpTo(it, maxBytes.toInt()) } }
        }
    }

    private fun readUpTo(input: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(limit, 256 * 1024))
        val buffer = ByteArray(32 * 1024)
        while (out.size() < limit) {
            val read = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private suspend fun list(
        bucket: String,
        prefix: String,
        delimiter: Boolean,
        fields: String,
        pages: Int = Int.MAX_VALUE,
        tries: Int = TRIES,
        onPage: (JSONObject) -> Unit,
    ) {
        var token: String? = null
        var count = 0
        do {
            val url = BASE.newBuilder().addPathSegment("b").addPathSegment(bucket).addPathSegment("o").apply {
                if (prefix.isNotEmpty()) addQueryParameter("prefix", prefix)
                if (delimiter) addQueryParameter("delimiter", "/")
                addQueryParameter("maxResults", "1000")
                addQueryParameter("fields", fields)
                token?.let { addQueryParameter("pageToken", it) }
            }.build()
            val page = get(url, tries)
            onPage(page)
            token = page.optString("nextPageToken").ifEmpty { null }
        } while (token != null && ++count < pages)
    }

    private suspend fun get(url: HttpUrl, tries: Int = TRIES): JSONObject = retrying(tries) {
        http.newCall(Request.Builder().url(url).build()).await().use {
            val body = withContext(Dispatchers.IO) { it.body?.string() }
            if (!it.isSuccessful) throw DriveException(it.code, Gcs.errorMessage(it.code, body))
            JSONObject(body ?: "{}")
        }
    }

    companion object {
        private val BASE = "https://storage.googleapis.com/storage/v1".toHttpUrl()
        private val MEDIA = "https://storage.googleapis.com/download/storage/v1/b".toHttpUrl()
        private val PROJECTS = "https://cloudresourcemanager.googleapis.com/v1/projects".toHttpUrl()
        private const val OBJECT_FIELDS = "nextPageToken,items(name,contentType,size,timeCreated,updated,metadata)"
        private const val TRIES = 3
        private const val SCAN_TRIES = 6
        const val HEAD_BYTES = 96 * 1024
        const val MAX_FULL_BYTES = 40L * 1024 * 1024
    }
}
