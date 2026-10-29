package com.justdataplease.justviewer

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.ImageRequest
import com.justdataplease.justviewer.data.IndexStore
import com.justdataplease.justviewer.data.Media
import com.justdataplease.justviewer.data.Prefs
import com.justdataplease.justviewer.data.Thumbs
import com.justdataplease.justviewer.demo.DemoDrive
import com.justdataplease.justviewer.demo.DemoImages
import com.justdataplease.justviewer.drive.AuthInterceptor
import com.justdataplease.justviewer.drive.DriveApi
import com.justdataplease.justviewer.drive.DriveAuth
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class JustViewerApp : Application(), ImageLoaderFactory {
    lateinit var services: Services
        private set

    override fun onCreate() {
        super.onCreate()
        services = Services(this)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(services.http)
        // Drive thumbnail links expire after a few hours; requests use stable cache keys instead of their headers.
        .respectCacheHeaders(false)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(768L * 1024 * 1024).build() }
        .components {
            add(ImageDecoderDecoder.Factory())
            add(DemoImages.Factory())
        }
        .crossfade(true)
        .build()
}

/** Long-lived objects shared by the screens. */
class Services(context: Context) {
    val prefs = Prefs(context)
    val indexStore = IndexStore(context)
    val auth = DriveAuth(context).apply { account = prefs.account }
    val http: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(AuthInterceptor(auth))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    val driveApi = DriveApi(http)
    val demo = DemoDrive()
}

val Context.services: Services get() = (applicationContext as JustViewerApp).services

/** Image requests with cache keys that outlive Drive's short-lived thumbnail links. */
object MediaImages {
    /** Thumbnail size the grid last drew; the viewer shows that cached thumbnail while its large picture loads. */
    @Volatile var gridPx = 384

    fun thumbKey(item: Media, px: Int) = "t:${item.id}:${item.modifiedAt}:$px"

    fun thumb(context: Context, item: Media, px: Int): ImageRequest {
        val key = thumbKey(item, px)
        val link = item.thumbnailLink
        val data: Any? = when {
            link != null -> Thumbs.sized(link, px)
            item.isVideo -> null
            else -> context.services.driveApi.mediaUrl(item)
        }
        return ImageRequest.Builder(context)
            .data(data)
            .size(px)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .build()
    }

    /** The viewer's screen-sized picture; shows the grid thumbnail while it loads. */
    fun large(context: Context, item: Media, px: Int, placeholderPx: Int): ImageRequest {
        val key = "v:${item.id}:${item.modifiedAt}:$px"
        val link = item.thumbnailLink
        return ImageRequest.Builder(context)
            .data(if (link != null && !item.isGif) Thumbs.sized(link, px) else null)
            .size(px)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .placeholderMemoryCacheKey(thumbKey(item, placeholderPx))
            .crossfade(false)
            .build()
    }

    /** The original file, for deep zoom and animated GIFs. */
    fun original(context: Context, url: String, item: Media, px: Int): ImageRequest {
        val key = "o:${item.id}:${item.modifiedAt}:$px"
        return ImageRequest.Builder(context)
            .data(url)
            .size(px)
            .memoryCacheKey(key)
            .diskCacheKey(key)
            .crossfade(false)
            .build()
    }
}
