package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.DateTaken
import com.justdataplease.justviewer.data.Media
import org.json.JSONObject

/** Drive API v3 field lists, queries and response parsing. */
object DriveJson {
    const val API = "https://www.googleapis.com/drive/v3"
    const val FOLDER_MIME = "application/vnd.google-apps.folder"
    const val MEDIA_TYPES = "(mimeType contains 'image/' or mimeType contains 'video/')"
    const val MEDIA_FIELDS = "id,name,mimeType,parents,driveId,createdTime,modifiedTime,size,thumbnailLink,webViewLink,description," +
        "imageMediaMetadata(width,height,time,cameraMake,cameraModel,exposureTime,aperture,isoSpeed,focalLength,location)," +
        "videoMediaMetadata(width,height,durationMillis)"

    /** Quotes a value for a Drive query string. */
    fun quote(value: String): String = "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"

    /** Children of any of [parents] that are photos, videos or (when [withFolders]) folders. */
    fun childrenQuery(parents: List<String>, withFolders: Boolean, types: String? = MEDIA_TYPES): String {
        val inParents = parents.joinToString(" or ") { "${quote(it)} in parents" }
        if (types == null) return "($inParents) and trashed = false"
        val kinds = if (withFolders) "(mimeType = '$FOLDER_MIME' or $types)" else types
        return "($inParents) and trashed = false and $kinds"
    }

    fun parseMedia(f: JSONObject, folderId: String?, now: Long = System.currentTimeMillis()): Media? {
        val id = f.optString("id").ifEmpty { return null }
        val mime = f.optString("mimeType")
        if (!mime.startsWith("image/") && !mime.startsWith("video/")) return null
        val name = f.optString("name")
        val created = DateTaken.parseRfc3339(f.optString("createdTime").ifEmpty { null }) ?: 0L
        val modified = DateTaken.parseRfc3339(f.optString("modifiedTime").ifEmpty { null }) ?: created
        val img = f.optJSONObject("imageMediaMetadata")
        val vid = f.optJSONObject("videoMediaMetadata")
        val (taken, source) = DateTaken.resolve(img?.text("time"), name, created, modified, now = now)
        val location = img?.optJSONObject("location")
        return Media(
            id = id,
            name = name,
            mimeType = mime,
            folderId = folderId,
            takenAt = taken,
            dateSource = source,
            createdAt = created,
            modifiedAt = modified,
            size = f.optString("size").toLongOrNull() ?: 0L,
            width = img?.optInt("width")?.takeIf { it > 0 } ?: vid?.optInt("width") ?: 0,
            height = img?.optInt("height")?.takeIf { it > 0 } ?: vid?.optInt("height") ?: 0,
            durationMs = vid?.optString("durationMillis")?.toLongOrNull() ?: 0L,
            thumbnailLink = f.text("thumbnailLink"),
            webViewLink = f.text("webViewLink"),
            description = f.text("description"),
            cameraMake = img?.text("cameraMake"),
            cameraModel = img?.text("cameraModel"),
            aperture = img?.number("aperture")?.toFloat(),
            exposureTime = img?.number("exposureTime")?.toFloat(),
            iso = img?.optInt("isoSpeed")?.takeIf { it > 0 },
            focalLength = img?.number("focalLength")?.toFloat(),
            latitude = location?.number("latitude"),
            longitude = location?.number("longitude"),
        )
    }

    /** A readable message for a failed Drive call. */
    fun errorMessage(code: Int, body: String?): String {
        val error = runCatching { JSONObject(body ?: "").optJSONObject("error") }.getOrNull()
        val reason = error?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty()
        val message = error?.optString("message").orEmpty()
        return when {
            reason == "accessNotConfigured" || "SERVICE_DISABLED" in (body ?: "") || "has not been used in project" in message ->
                "The Google Drive API isn't switched on for DriveViewer's Google Cloud project yet."
            code == 401 -> "Google Drive access has expired. Reconnect your account."
            reason == "insufficientPermissions" || reason == "insufficientFilePermissions" ->
                "DriveViewer doesn't have permission to read this Drive folder."
            code == 404 -> "This folder is no longer available in Google Drive."
            code == 429 || reason.contains("rateLimitExceeded", ignoreCase = true) -> "Google Drive is busy. Try again in a minute."
            // Drive's own failures say only "Internal Error" or "Backend Error".
            code >= 500 -> "Google Drive had a problem on its side (error $code). Try again in a few minutes."
            message.isNotEmpty() -> message
            else -> "Google Drive returned error $code."
        }
    }

    /** Google is busy rather than refusing: 429 and 5xx, and Drive's rate limits, which come as 403. */
    fun busy(code: Int, body: String?): Boolean =
        code == 429 || code >= 500 || (code == 403 && body?.contains("rateLimitExceeded", ignoreCase = true) == true)

    private fun JSONObject.text(key: String): String? = if (has(key) && !isNull(key)) optString(key).ifEmpty { null } else null
    private fun JSONObject.number(key: String): Double? = if (has(key)) optDouble(key).takeUnless { it.isNaN() } else null
}
