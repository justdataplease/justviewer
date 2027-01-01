@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@file:OptIn(coil.annotation.ExperimentalCoilApi::class)

package com.justdataplease.justviewer.music

import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import coil.ImageLoader
import coil.disk.DiskCache
import coil.intercept.Interceptor
import coil.memory.MemoryCache
import coil.request.ImageResult
import com.justdataplease.justviewer.services
import com.justdataplease.justviewer.MainActivity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dispatcher
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Only network requests go through the bounded audio cache. Documents stay in their original location. */
class MusicSources(private val context: Context) {
    // Keep folder pictures and embedded covers independently removable from the gallery's thumbnails.
    val images by lazy {
        ImageLoader.Builder(context)
            .okHttpClient(context.services.http)
            .respectCacheHeaders(false)
            .memoryCache { MemoryCache.Builder(context).maxSizeBytes(16 * 1024 * 1024).build() }
            .diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("covers")).maxSizeBytes(128L * 1024 * 1024).build() }
            .components { add(OneCoverAtATime()) }
            .build()
    }

    /** The rows of an album ask for the same cover together: the first one loads it, the others find it in memory. */
    private class OneCoverAtATime : Interceptor {
        private val loading = ConcurrentHashMap<MemoryCache.Key, Mutex>()

        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val key = chain.request.memoryCacheKey ?: return chain.proceed(chain.request)
            return loading.getOrPut(key) { Mutex() }.withLock { chain.proceed(chain.request) }
        }
    }

    private val cache by lazy {
        SimpleCache(context.cacheDir.resolve("music"), LeastRecentlyUsedCacheEvictor(512L * 1024 * 1024),
            StandaloneDatabaseProvider(context))
    }
    val factory by lazy {
        // Its own request queue: a folder scan or a filling grid doesn't hold up the next track.
        val http = context.services.http.newBuilder().dispatcher(Dispatcher()).build()
        val network = CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(http))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        DefaultDataSource.Factory(context, network)
    }

    // Share cached bytes, but a slow Drive range request must not hold up the music player.
    val tagFactory by lazy {
        val http = context.services.http.newBuilder()
            .callTimeout(5, TimeUnit.SECONDS)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
        CacheDataSource.Factory().setCache(cache)
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(http))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun url(file: MusicFile) = when {
        file.id.startsWith("content://") -> file.id
        file.id.startsWith("gs://") -> context.services.gcs.mediaUrl(file.id)
        else -> context.services.driveApi.mediaUrl(file.id)
    }

    fun clear() {
        cache.keys.forEach { cache.removeResource(it) }
        images.memoryCache?.clear()
        images.diskCache?.clear()
    }

    suspend fun lyrics(file: MusicFile): List<LyricLine> = withContext(Dispatchers.IO) {
        val spec = DataSpec.Builder().setUri(url(file)).setKey(file.key).build()
        DataSourceInputStream(factory.createDataSource(), spec).use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (bytes.size() + n > 1024 * 1024) throw IOException("Lyrics file exceeds 1 MB.")
                bytes.write(buffer, 0, n)
            }
            Lyrics.parse(bytes.toString("UTF-8"))
        }
    }
}

/** App and service run in the same process. Large folder queues never need to cross an intent boundary. */
class MusicPlayback(private val context: Context, private val music: MusicState, private val store: MusicStore) : Player.Listener {
    val sources = MusicSources(context)
    private var player: ExoPlayer? = null
    var queue by mutableStateOf<List<Song>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    val current get() = queue.getOrNull(index)
    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        private set
    val canGoNext get() = index < queue.lastIndex || (queue.isNotEmpty() && repeatMode == Player.REPEAT_MODE_ALL)
    var embeddedArt by mutableStateOf<ByteArray?>(null)
        private set
    private var startMs = 0L

    fun restore(saved: SavedQueue?) {
        if (player != null || buffering) {
            // Lyrics and covers added since the queue was made reach it with a refresh.
            val fresh = saved?.songs.orEmpty().associateBy { it.file.key }
            queue = queue.map { fresh[it.file.key] ?: it }
            return
        }
        queue = saved?.songs.orEmpty()
        index = saved?.index ?: 0
        startMs = saved?.position ?: 0L
    }

    fun play(songs: List<Song>, start: Int = 0) {
        if (start !in songs.indices) return
        queue = songs
        index = start
        startMs = 0L
        store.saveQueue(songs)
        store.savePosition(songs[start].file.key, 0)
        startPlayback()
    }

    private fun startPlayback() {
        if (queue.isEmpty()) return
        failed = false
        embeddedArt = null
        if (player == null) {
            buffering = true
            context.startService(Intent(context, MusicService::class.java))
        } else prepare()
    }

    fun attach(exo: ExoPlayer) {
        player = exo
        exo.addListener(this)
        if (queue.isNotEmpty()) prepare()
    }

    private fun prepare() {
        val exo = player ?: return
        val items = queue.map { song ->
            val file = song.file
            val tags = music.tags[file.key]
            MediaItem.Builder().setMediaId(file.key).setUri(sources.url(file)).setCustomCacheKey(file.key)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(tags?.title ?: file.stem)
                    .setArtist(tags?.artist).setAlbumTitle(tags?.album).build()).build()
        }
        exo.repeatMode = repeatMode
        // Keeps the processor awake, and the Wi-Fi only for songs that come over it. A queue has one source.
        exo.setWakeMode(if (queue[index].file.id.startsWith("content://")) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK)
        exo.setMediaItems(items, index, startMs)
        exo.prepare()
        exo.play()
    }

    fun stop() {
        queue = emptyList()
        store.clearQueue()
        player?.stop()
        player?.clearMediaItems()
        context.stopService(Intent(context, MusicService::class.java))
        reset()
    }

    fun detach(exo: ExoPlayer) {
        exo.removeListener(this)
        if (player === exo) {
            checkpoint()
            val position = position()
            player = null
            startMs = position
            playing = false
            buffering = false
            embeddedArt = null
        }
    }

    private fun reset() {
        playing = false
        buffering = false
        failed = false
        embeddedArt = null
        index = 0
        startMs = 0L
        repeatMode = Player.REPEAT_MODE_OFF
    }

    fun toggle() {
        val exo = player ?: return startPlayback()
        if (playing) exo.pause() else {
            if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0, 0L)
            if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
            exo.play()
        }
    }

    fun select(i: Int) {
        if (i !in queue.indices) return
        val exo = player ?: run {
            index = i
            startMs = 0L
            return startPlayback()
        }
        exo.seekTo(i, 0L)
        if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
        exo.play()
    }

    fun previous() = select(if (position() > 3000L) index else (index - 1).coerceAtLeast(0))
    fun next() = select(if (index == queue.lastIndex && repeatMode == Player.REPEAT_MODE_ALL) 0 else index + 1)
    fun seek(ms: Long) {
        startMs = ms
        player?.seekTo(ms)
        checkpoint()
    }
    fun position() = player?.currentPosition?.coerceAtLeast(0) ?: startMs
    fun checkpoint() {
        val song = current ?: return
        if (player?.playbackState == Player.STATE_ENDED) store.savePosition(queue.first().file.key, 0)
        else store.savePosition(song.file.key, position())
    }

    fun cycleRepeat() {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        player?.repeatMode = repeatMode
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val item = player.currentMediaItem ?: return
        index = player.currentMediaItemIndex
        val song = current?.takeIf { it.file.key == item.mediaId } ?: return
        val state = player.playbackState
        failed = player.playerError != null
        playing = player.playWhenReady && !failed && state != Player.STATE_ENDED && state != Player.STATE_IDLE
        buffering = state == Player.STATE_BUFFERING
        repeatMode = player.repeatMode
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) checkpoint()
        embeddedArt = player.mediaMetadata.artworkData
        if (state != Player.STATE_READY || !events.containsAny(Player.EVENT_TRACKS_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_TIMELINE_CHANGED)) return
        // Explicit queue titles hide embedded titles in player.mediaMetadata. Read the underlying tags first.
        val metadata = MediaMetadata.Builder()
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
            val entries = group.getTrackFormat(0).metadata ?: continue
            for (i in 0 until entries.length()) entries[i].populateMediaMetadata(metadata)
        }
        val raw = metadata.build()
        val known = music.tags[item.mediaId] ?: Tags()
        val updated = Tags(
            raw.title?.toString()?.takeIf { it.isNotBlank() } ?: known.title,
            raw.artist?.toString() ?: known.artist, raw.albumTitle?.toString() ?: known.album,
            player.duration.takeIf { it > 0 } ?: known.duration,
            raw.trackNumber ?: known.track, raw.discNumber ?: known.disc, known.embeddedCover,
        )
        if (known != updated) music.rememberTags(mapOf(song.file.key to updated))
        if (song.cover == null && !updated.embeddedCover) embeddedArt?.let { music.keepCover(song.file.key, it) }
        val title = updated.title ?: song.file.stem
        if (item.mediaMetadata.title != title || item.mediaMetadata.artist != updated.artist || item.mediaMetadata.albumTitle != updated.album) {
            val display = item.mediaMetadata.buildUpon().setTitle(title).setArtist(updated.artist).setAlbumTitle(updated.album).build()
            player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(display).build())
        }
    }
}

class MusicService : MediaSessionService() {
    private val scope = MainScope()
    private lateinit var session: MediaSession
    private lateinit var player: ExoPlayer

    override fun onCreate() {
        super.onCreate()
        val playback = services.music.playback
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(playback.sources.factory))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        val open = Intent(this, MainActivity::class.java).setAction(OPEN_MUSIC)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val activity = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player).setSessionActivity(activity).build()
        addSession(session)
        playback.attach(player)
        scope.launch {
            while (true) {
                delay(10_000)
                if (player.isPlaying) playback.checkpoint()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        scope.cancel()
        services.music.playback.detach(player)
        session.release()
        player.release()
        super.onDestroy()
    }
}

const val OPEN_MUSIC = "com.justdataplease.justviewer.MUSIC"
