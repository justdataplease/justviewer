package com.justdataplease.justviewer.gcs

import com.justdataplease.justviewer.data.DateTaken
import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.GCP_PROJECT
import com.justdataplease.justviewer.data.GCS
import com.justdataplease.justviewer.data.Media
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

/** Cloud Storage paths, object listings and errors. Folders are prefixes ending in "/". */
object Gcs {
    data class Path(val bucket: String, val prefix: String) {
        val id: String get() = "$GCS$bucket/$prefix"
        val name: String get() = if (prefix.isEmpty()) bucket else prefix.trimEnd('/').substringAfterLast('/')
        fun ref() = FolderRef(id, name)
    }

    private val BUCKET = Regex("""[a-z0-9][a-z0-9._-]{1,220}[a-z0-9]""")
    private val URL_PREFIXES = listOf(
        "https://console.cloud.google.com/storage/browser/_details/",
        "https://console.cloud.google.com/storage/browser/",
        "https://storage.googleapis.com/",
        "https://storage.cloud.google.com/",
    )

    /** Reads "gs://bucket/folder", "bucket/folder" or a Cloud Console / storage.googleapis.com link. */
    fun parse(input: String): Path? {
        var s = input.trim()
        URL_PREFIXES.firstOrNull { s.startsWith(it, ignoreCase = true) }?.let { prefix ->
            s = URLDecoder.decode(s.substring(prefix.length).substringBefore('?').substringBefore(';'), "UTF-8")
        }
        s = s.removePrefix(GCS)
        val bucket = s.substringBefore('/').lowercase()
        if (!BUCKET.matches(bucket)) return null
        val rest = s.substringAfter('/', "").trim('/')
        return Path(bucket, if (rest.isEmpty()) "" else "$rest/")
    }

    fun path(ref: FolderRef): Path = parse(ref.id) ?: error("Not a Cloud Storage folder: ${ref.id}")

    fun projectRef(id: String, name: String = id) = FolderRef("$GCP_PROJECT$id", name.ifBlank { id })

    fun projectId(ref: FolderRef): String = ref.id.removePrefix(GCP_PROJECT)

    private val PROJECT_ID = Regex("""[a-z][a-z0-9-]{4,28}[a-z0-9]|[a-z0-9.-]+:[a-z][a-z0-9-]{4,28}[a-z0-9]""")

    /** A project ID as typed, or null; older projects may carry a domain ("example.com:photos"). Console links work too. */
    fun parseProject(input: String): String? {
        val s = input.trim().let { it.substringAfter("project=", it).substringBefore('&') }.lowercase()
        return s.takeIf { PROJECT_ID.matches(it) }
    }

    /** "gs://bucket/a/b/c.jpg" → bucket and object name. */
    fun objectOf(item: Media): Pair<String, String> {
        val s = item.id.removePrefix(GCS)
        return s.substringBefore('/') to s.substringAfter('/')
    }

    private val IMAGE_TYPES = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
        "heic" to "image/heic", "heif" to "image/heif", "avif" to "image/avif", "bmp" to "image/bmp",
    )
    private val VIDEO_TYPES = mapOf(
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mov" to "video/quicktime", "webm" to "video/webm",
        "3gp" to "video/3gpp", "mkv" to "video/x-matroska",
    )

    /** The media type to use, or null when the object isn't a photo or video. Uploads often say octet-stream. */
    fun mediaType(name: String, contentType: String?): String? {
        val type = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if ((type.startsWith("image/") && type != "image/svg+xml") || type.startsWith("video/")) return type
        val ext = name.substringAfterLast('.', "").lowercase()
        return IMAGE_TYPES[ext] ?: VIDEO_TYPES[ext]
    }

    fun parseObject(o: JSONObject, bucket: String, now: Long = System.currentTimeMillis()): Media? {
        val name = o.optString("name")
        if (name.isEmpty() || name.endsWith("/")) return null
        val fileName = name.substringAfterLast('/')
        val mime = mediaType(fileName, o.optString("contentType")) ?: return null
        val created = DateTaken.parseRfc3339(o.optString("timeCreated").ifEmpty { null }) ?: 0L
        val updated = DateTaken.parseRfc3339(o.optString("updated").ifEmpty { null }) ?: created
        // gsutil and gcloud keep the file's own modified time here (seconds) when uploading with -P / --preserve-posix.
        val fileTime = o.optJSONObject("metadata")?.optString("goog-reserved-file-mtime")?.toLongOrNull()?.times(1000)
        val (taken, source) = DateTaken.resolve(null, fileName, created, fileTime ?: created, now = now)
        val dir = name.substringBeforeLast('/', "")
        return Media(
            id = "$GCS$bucket/$name",
            name = fileName,
            mimeType = mime,
            folderId = "$GCS$bucket/" + if (dir.isEmpty()) "" else "$dir/",
            takenAt = taken,
            dateSource = source,
            createdAt = created,
            modifiedAt = updated,
            size = o.optString("size").toLongOrNull() ?: 0L,
            width = 0,
            height = 0,
            durationMs = 0L,
            thumbnailLink = null,
            webViewLink = consoleUrl(bucket, name),
            description = null,
            cameraMake = null,
            cameraModel = null,
            aperture = null,
            exposureTime = null,
            iso = null,
            focalLength = null,
            latitude = null,
            longitude = null,
        )
    }

    /** Adds [folderId] and its parents up to [rootId] to [folders]. */
    fun addFolderChain(folderId: String, rootId: String, folders: MutableMap<String, DriveFolder>) {
        var id = folderId
        while (id != rootId && id !in folders && id.length > rootId.length) {
            val bucket = id.removePrefix(GCS).substringBefore('/')
            val path = id.removePrefix("$GCS$bucket/").trimEnd('/')
            val parentPath = path.substringBeforeLast('/', "")
            val parent = "$GCS$bucket/" + if (parentPath.isEmpty()) "" else "$parentPath/"
            folders[id] = DriveFolder(id, path.substringAfterLast('/'), parent)
            id = parent
        }
    }

    fun consoleUrl(bucket: String, name: String): String =
        "https://console.cloud.google.com/storage/browser/_details/$bucket/" +
            name.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun errorMessage(code: Int, body: String?): String {
        val error = runCatching { JSONObject(body ?: "").optJSONObject("error") }.getOrNull()
        val reason = error?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty()
        val message = error?.optString("message").orEmpty()
        return when {
            reason == "accessNotConfigured" || "SERVICE_DISABLED" in (body ?: "") || "has not been used in project" in message ->
                if ("cloudresourcemanager" in (body ?: "")) "The Cloud Resource Manager API isn't switched on for JustAPhotoViewer's Google Cloud project yet."
                else "The Cloud Storage API isn't switched on for JustAPhotoViewer's Google Cloud project yet."
            code == 401 && "storage.buckets.list" in message -> "Allow Cloud Storage access for your Google account to see this project's buckets."
            code == 401 -> "This bucket isn't public. Allow Cloud Storage access for your Google account first."
            "insufficient" in message.lowercase() && "scope" in message.lowercase() ->
                "Allow Cloud Storage access for your Google account first."
            code == 403 && "storage.buckets.list" in message ->
                "Your Google account can't list this project's buckets. Its owner can give you the Viewer role, or enter a bucket path."
            code == 400 && "unknown project" in message.lowercase() -> "There's no Google Cloud project with this ID."
            code == 403 && "does not have storage." in message ->
                "Your Google account can't read this bucket. Its owner can give you the Storage Object Viewer role."
            code == 403 && "requester pays" in message.lowercase() -> "Requester-pays buckets aren't supported."
            code == 404 -> "This bucket or folder doesn't exist."
            code == 429 -> "Cloud Storage is busy. Try again in a minute."
            message.isNotEmpty() -> message
            else -> "Cloud Storage returned error $code."
        }
    }
}
