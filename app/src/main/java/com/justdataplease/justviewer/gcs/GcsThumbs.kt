@file:OptIn(ExperimentalCoilApi::class)

package com.justdataplease.justviewer.gcs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.pxOrElse
import com.justdataplease.justviewer.data.DateSource
import com.justdataplease.justviewer.data.DateTaken
import com.justdataplease.justviewer.data.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Buffer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Coil request data for a Cloud Storage grid preview. */
data class GcsThumb(val item: Media)

/**
 * Cloud Storage has no thumbnails, so previews are made on the phone and kept in Coil's disk cache:
 * the JPEG's embedded EXIF thumbnail (one 96 KB range read) for small cells, else the downloaded original shrunk
 * to 768 px, and a frame for videos.
 */
object GcsThumbs {
    private const val LARGE_EDGE = 768
    private const val MIN_EXIF_EDGE = 150

    /** Whole originals are held in memory while their preview is made; a cell scrolled away while waiting costs nothing. */
    private val gate = Semaphore(4)

    private fun key(item: Media, tier: String) = "gt:${item.id}:${item.modifiedAt}:$tier"

    /** Keeps an EXIF thumbnail found while reading photo details, so the grid needn't fetch it again. */
    fun store(loader: ImageLoader, item: Media, jpeg: ByteArray) {
        if (Previews.longEdge(jpeg) >= MIN_EXIF_EDGE) loader.diskCache?.put(key(item, "s"), jpeg)
    }

    class Factory(private val gcs: GcsApi, private val headers: () -> Map<String, String>) : Fetcher.Factory<GcsThumb> {
        override fun create(data: GcsThumb, options: Options, imageLoader: ImageLoader): Fetcher =
            ThumbFetcher(data.item, options, imageLoader, gcs, headers)
    }

    private class ThumbFetcher(
        private val item: Media,
        private val options: Options,
        private val loader: ImageLoader,
        private val gcs: GcsApi,
        private val headers: () -> Map<String, String>,
    ) : Fetcher {
        override suspend fun fetch(): FetchResult {
            val px = maxOf(options.size.width.pxOrElse { 512 }, options.size.height.pxOrElse { 512 })
            val large = px > 400 || item.isVideo
            val cache = loader.diskCache
            for (tier in if (large) listOf("l") else listOf("l", "s")) {
                val k = key(item, tier)
                cache?.openSnapshot(k)?.let { snap ->
                    return SourceResult(ImageSource(snap.data, cache.fileSystem, k, snap), "image/jpeg", DataSource.DISK)
                }
            }
            val (tier, jpeg) = make(large) ?: throw IOException("No preview for ${item.name}")
            cache?.put(key(item, tier), jpeg)
            return SourceResult(ImageSource(Buffer().write(jpeg), options.context), "image/jpeg", DataSource.NETWORK)
        }

        private suspend fun make(large: Boolean): Pair<String, ByteArray>? {
            if (item.isVideo) return withContext(Dispatchers.IO) { Previews.videoFrame(gcs.mediaUrl(item), headers(), LARGE_EDGE) }?.let { "l" to it }
            if (!large && item.mimeType == "image/jpeg") {
                val exifThumb = gcs.head(item)?.let { PhotoExif.read(it)?.thumbnail }
                if (exifThumb != null && Previews.longEdge(exifThumb) >= MIN_EXIF_EDGE) return "s" to exifThumb
            }
            return gate.withPermit {
                gcs.bytes(item)?.let { full -> withContext(Dispatchers.Default) { Previews.shrink(full, LARGE_EDGE) } }
            }?.let { "l" to it }
        }
    }
}

/** Keeps a picture made on the phone; false when it couldn't be written. */
fun DiskCache.put(key: String, bytes: ByteArray): Boolean {
    val editor = openEditor(key) ?: return false
    return try {
        fileSystem.write(editor.data) { write(bytes) }
        editor.commit()
        true
    } catch (_: Exception) {
        editor.abort()
        false
    }
}

/** Bitmap work for previews made on the phone. */
object Previews {
    fun shrink(bytes: ByteArray, edge: Int): ByteArray? = runCatching {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val k = edge.toFloat() / maxOf(w, h)
            if (k < 1f) decoder.setTargetSize(maxOf(1, (w * k).roundToInt()), maxOf(1, (h * k).roundToInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        jpeg(bitmap)
    }.getOrNull()

    fun videoFrame(url: String, headers: Map<String, String>, edge: Int): ByteArray? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(url, headers)
            // Many clips open on a black or white title; a tenth of the way in usually shows the scene.
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val atUs = (durationMs * 100).coerceIn(1_000_000L, 10_000_000L)
            retriever.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, edge, edge)?.let(::jpeg)
        } finally {
            retriever.release()
        }
    }.getOrNull()

    fun longEdge(jpeg: ByteArray): Int {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
        return maxOf(o.outWidth, o.outHeight)
    }

    /** EXIF thumbnails are stored unrotated; turn them like the photo they belong to. */
    fun rotate(jpeg: ByteArray, orientation: Int): ByteArray {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90f
            ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270f
            else -> return jpeg
        }
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return jpeg
        val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
        return jpeg(turned, 90)
    }

    private fun jpeg(bitmap: Bitmap, quality: Int = 85): ByteArray {
        // PNG screenshots and GIFs may be transparent; JPEG would turn that black.
        val opaque = if (bitmap.hasAlpha()) {
            Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
            }
        } else bitmap
        return ByteArrayOutputStream().also { opaque.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
    }
}

/** Camera details from the start of a JPEG; Cloud Storage keeps none of its own. */
object PhotoExif {
    class Details(
        val takenAt: Long?,
        val make: String?,
        val model: String?,
        val aperture: Float?,
        val exposure: Float?,
        val iso: Int?,
        val focal: Float?,
        val latitude: Double?,
        val longitude: Double?,
        val width: Int,
        val height: Int,
        val thumbnail: ByteArray?,
    )

    fun read(head: ByteArray): Details? = runCatching {
        val exif = ExifInterface(ByteArrayInputStream(head))
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        var w = exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0).takeIf { it > 0 } ?: exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
        var h = exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0).takeIf { it > 0 } ?: exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
        if (orientation in TURNED) w = h.also { h = w }
        val latLong = exif.latLong
        fun number(tag: String) = exif.getAttributeDouble(tag, 0.0).takeIf { it > 0.0 }
        Details(
            takenAt = DateTaken.parseExif(
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME),
            ),
            make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.ifEmpty { null },
            model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.ifEmpty { null },
            aperture = number(ExifInterface.TAG_F_NUMBER)?.toFloat(),
            exposure = number(ExifInterface.TAG_EXPOSURE_TIME)?.toFloat(),
            iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 },
            focal = number(ExifInterface.TAG_FOCAL_LENGTH)?.toFloat(),
            latitude = latLong?.getOrNull(0),
            longitude = latLong?.getOrNull(1),
            width = w,
            height = h,
            thumbnail = if (exif.hasThumbnail()) exif.thumbnailBytes?.let { Previews.rotate(it, orientation) } else null,
        )
    }.getOrNull()

    /** The item with what its EXIF says; marked read either way so it isn't fetched again. */
    fun apply(item: Media, d: Details?): Media = if (d == null) item.copy(metadataRead = true) else item.copy(
        takenAt = d.takenAt ?: item.takenAt,
        dateSource = if (d.takenAt != null) DateSource.Camera else item.dateSource,
        cameraMake = d.make ?: item.cameraMake,
        cameraModel = d.model ?: item.cameraModel,
        aperture = d.aperture ?: item.aperture,
        exposureTime = d.exposure ?: item.exposureTime,
        iso = d.iso ?: item.iso,
        focalLength = d.focal ?: item.focalLength,
        latitude = d.latitude ?: item.latitude,
        longitude = d.longitude ?: item.longitude,
        width = if (d.width > 0) d.width else item.width,
        height = if (d.height > 0) d.height else item.height,
        metadataRead = true,
    )

    private val TURNED = setOf(
        ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270,
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE,
    )
}
