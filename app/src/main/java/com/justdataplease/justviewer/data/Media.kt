package com.justdataplease.justviewer.data

/** Where a [Media.takenAt] value came from, most to least trustworthy. */
enum class DateSource { Camera, FileName, Drive }

/** One photo or video in Google Drive, with the metadata Drive exposes for it. */
data class Media(
    val id: String,
    val name: String,
    val mimeType: String,
    val folderId: String?,
    val takenAt: Long,
    val dateSource: DateSource,
    val createdAt: Long,
    val modifiedAt: Long,
    val size: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val thumbnailLink: String?,
    val webViewLink: String?,
    val description: String?,
    val cameraMake: String?,
    val cameraModel: String?,
    val aperture: Float?,
    val exposureTime: Float?,
    val iso: Int?,
    val focalLength: Float?,
    val latitude: Double?,
    val longitude: Double?,
    /** Cloud Storage only: the photo's own EXIF has been read (Drive supplies its metadata itself). */
    val metadataRead: Boolean = false,
) {
    /** Cloud Storage objects use "gs://bucket/object" ids; Drive ids never contain "://". */
    val isGcs: Boolean get() = id.startsWith(GCS)
    val isVideo: Boolean get() = mimeType.startsWith("video/")
    val isGif: Boolean get() = mimeType == "image/gif"
    val hasLocation: Boolean get() = latitude != null && longitude != null

    /** "Google Pixel 8", or just the model when it already names the maker ("Canon EOS R5"). */
    val camera: String?
        get() {
            val model = cameraModel?.trim().orEmpty()
            val make = cameraMake?.trim().orEmpty()
            return when {
                model.isEmpty() && make.isEmpty() -> null
                model.isEmpty() -> make
                make.isEmpty() || model.startsWith(make, ignoreCase = true) -> model
                else -> "$make $model"
            }
        }

    val isScreenshot: Boolean
        get() = SCREENSHOT.containsMatchIn(name)

    private companion object {
        val SCREENSHOT = Regex("screen[ _-]?shot|screenrecord|screen_record", RegexOption.IGNORE_CASE)
    }
}

const val GCS = "gs://"

/** Id prefix of a Google Cloud project in the folder picker; projects hold buckets but aren't folders. */
const val GCP_PROJECT = "gcp:"

/**
 * A library folder: a Drive folder ([driveId] set inside a shared drive), or a Cloud Storage prefix
 * whose id is "gs://bucket/" or "gs://bucket/some/prefix/".
 */
data class FolderRef(val id: String, val name: String, val driveId: String? = null) {
    val isGcs: Boolean get() = id.startsWith(GCS)
    /** A folder on the phone, for music. */
    val isDevice: Boolean get() = id.startsWith("content://")
    val isProject: Boolean get() = id.startsWith(GCP_PROJECT)
}

/** A folder found while scanning the chosen library folder. */
data class DriveFolder(val id: String, val name: String, val parentId: String?)

/** Everything found under the chosen folder, cached on the phone between launches. */
data class LibraryIndex(
    val root: FolderRef,
    val includeSubfolders: Boolean,
    val items: List<Media>,
    val folders: Map<String, DriveFolder>,
    val scannedAt: Long,
    /** Where the next check goes on in Drive's list of changes; null when the folder has to be listed again. */
    val cursor: String? = null,
) {
    /** A read still running, or one that stopped part-way, is dated 0: the next open reads the folder again. */
    val complete: Boolean get() = scannedAt > 0
}

data class DriveUser(val name: String, val email: String, val photoUrl: String?)
