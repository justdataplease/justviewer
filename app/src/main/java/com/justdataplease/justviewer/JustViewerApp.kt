package com.justdataplease.justviewer

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import com.justdataplease.justviewer.drive.ApiKeyInterceptor
import com.justdataplease.justviewer.drive.AuthInterceptor
import com.justdataplease.justviewer.drive.DriveApi
import com.justdataplease.justviewer.drive.DriveAuth
import com.justdataplease.justviewer.drive.DriveThumb
import com.justdataplease.justviewer.drive.FreshThumbnails
import com.justdataplease.justviewer.gcs.GcsApi
import com.justdataplease.justviewer.gcs.GcsThumb
import com.justdataplease.justviewer.gcs.GcsThumbs
import com.justdataplease.justviewer.music.MusicState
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
            add(GcsThumbs.Factory(services.gcs, services::storageHeaders))
        }
        .crossfade(true)
        .build()
}

/** Long-lived objects shared by the screens. */
class Services(context: Context) {
    val prefs = Prefs(context)
    val indexStore = IndexStore(context)
    val auth = DriveAuth(context, prefs).apply {
        account = prefs.account
        drive = prefs.driveAllowed
        storage = prefs.storageAllowed
        projects = prefs.projectsAllowed
    }
    val http: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(FreshThumbnails())
        .addInterceptor(AuthInterceptor(auth))
        // Shared Drive links without a sign-in go out with the app's restricted API key instead.
        .addInterceptor(ApiKeyInterceptor(context, BuildConfig.DRIVE_API_KEY) { auth.drive })
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    val driveApi = DriveApi(http) { auth.account }
    val gcs = GcsApi(http)
    val demo = DemoDrive()
    /** Made by the first look at it, so opening the gallery stays light. */
    val music by lazy { MusicState(context.applicationContext, this) }

    /** For players that bypass OkHttp (video frames); public buckets get no header. */
    fun storageHeaders(): Map<String, String> =
        if (auth.storage) auth.currentToken()?.let { mapOf("Authorization" to "Bearer $it") }.orEmpty() else emptyMap()
}

/** Wi-Fi or another connection that isn't counted; asked again before every extra read, as people leave the house. */
val Context.unmetered: Boolean get() = getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false

val Context.online: Boolean get() = getSystemService(ConnectivityManager::class.java)
    ?.run { getNetworkCapabilities(activeNetwork) }?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

val Context.services: Services get() = (applicationContext as JustViewerApp).services

/** Image requests with cache keys that outlive Drive's short-lived thumbnail links. */
object MediaImages {
    /** Thumbnail size the grid last drew; the viewer shows that cached thumbnail while its large picture loads. */
    @Volatile var gridPx = 384

    fun thumbKey(item: Media, px: Int) = "t:${item.id}:${item.modifiedAt}:$px"
    fun originalKey(item: Media) = "o:${item.id}:${item.modifiedAt}"

    fun thumb(context: Context, item: Media, px: Int): ImageRequest {
        val key = thumbKey(item, px)
        val link = item.thumbnailLink
        val data: Any? = when {
            item.isGcs -> GcsThumb(item)
            link != null -> Thumbs.sized(link, px)
            item.isVideo -> null
            else -> context.services.driveApi.mediaUrl(item)
        }
        // Cloud Storage previews are made and cached by GcsThumbs, under their own keys.
        return ImageRequest.Builder(context)
            .data(data)
            .size(px)
            .memoryCacheKey(key)
            .apply { if (!item.isGcs) diskCacheKey(if (link == null) originalKey(item) else key) }
            .tag(DriveThumb::class.java, link?.let { DriveThumb(it, item.id, px) })
            .build()
    }

    /** The viewer's screen-sized picture; shows the grid thumbnail while it loads. */
    fun large(context: Context, item: Media, px: Int, placeholderPx: Int): ImageRequest {
        val key = "v:${item.id}:${item.modifiedAt}:$px"
        val link = item.thumbnailLink
        val data = when {
            item.isGif -> null
            item.isGcs -> context.services.gcs.mediaUrl(item)
            link != null -> Thumbs.sized(link, px)
            item.isVideo -> null
            else -> context.services.driveApi.mediaUrl(item)
        }
        return ImageRequest.Builder(context)
            .data(data)
            .size(px)
            .memoryCacheKey(key)
            // Cloud Storage has no sized copies, nor has Drive right after an upload: the original is downloaded once
            // and shared with deep zoom.
            .diskCacheKey(if (item.isGcs || link == null) originalKey(item) else key)
            .tag(DriveThumb::class.java, link?.let { DriveThumb(it, item.id, px) })
            .placeholderMemoryCacheKey(thumbKey(item, placeholderPx))
            .crossfade(false)
            .build()
    }

    /** The original file, for deep zoom and animated GIFs. */
    fun original(context: Context, url: String, item: Media, px: Int): ImageRequest {
        return ImageRequest.Builder(context)
            .data(url)
            .size(px)
            .memoryCacheKey("o:${item.id}:${item.modifiedAt}:$px")
            .diskCacheKey(originalKey(item))
            .crossfade(false)
            .build()
    }
}
