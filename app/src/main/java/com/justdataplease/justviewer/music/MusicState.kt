package com.justdataplease.justviewer.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.ConnectivityManager
import androidx.core.net.toUri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.justdataplease.justviewer.Services
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.drive.readable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared with the playback service so changing screens doesn't discard a scan or interrupt a song. */
class MusicState(private val context: Context, private val services: Services) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = MusicStore(context)
    val playback = MusicPlayback(context, this, store)
    val tags = mutableStateMapOf<String, Tags>()
    var root by mutableStateOf(services.prefs.musicFolder)
        private set
    var library by mutableStateOf<MusicLibrary?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set
    var found by mutableIntStateOf(0)
        private set
    var details by mutableStateOf(services.prefs.readMusicDetails)
        private set
    var detailsLeft by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var scan: Job? = null
    private var metadata: Job? = null
    private var cover: Job? = null
    private var cleanup: Job? = null

    fun load() {
        val folder = root ?: return
        if (scanning) return
        val index = library?.index
        if (index == null || System.currentTimeMillis() - index.scannedAt > 3_600_000) read(folder, cached = true)
        else if (metadata?.isActive != true) readDetails()
    }

    fun refresh() { root?.let { read(it, cached = false) } }

    fun selectTree(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            choose(FolderRef(uri.toString(), "Music"))
        } catch (_: SecurityException) {
            error = "Can't keep access to this folder. Choose it again in Files."
        }
    }

    private fun releaseTree(ref: FolderRef?) {
        if (ref?.id?.startsWith("content://") == true) runCatching {
            context.contentResolver.releasePersistableUriPermission(ref.id.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun choose(folder: FolderRef) {
        if (root?.id != folder.id) {
            cover?.cancel()
            playback.stop()
            releaseTree(root)
            tags.clear()
            library = null
        }
        root = folder
        services.prefs.musicFolder = folder
        read(folder, cached = false)
    }

    private fun read(folder: FolderRef, cached: Boolean) {
        scan?.cancel()
        metadata?.cancel()
        detailsLeft = 0
        scanning = true
        found = 0
        error = null
        scan = scope.launch {
            try {
                cleanup?.join()
                val saved = if (cached) withContext(Dispatchers.IO) { store.load()?.takeIf { it.root.id == folder.id } } else null
                if (saved != null) display(saved)
                val local = folder.id.startsWith("content://")
                if (saved == null || System.currentTimeMillis() - saved.scannedAt > 3_600_000) {
                    val progress = { count: Int -> if (root?.id == folder.id) found = count }
                    val fresh = withContext(Dispatchers.IO) {
                        when {
                            local -> scanLocal(context.contentResolver, folder.id.toUri(), progress)
                            folder.isGcs -> services.gcs.scanMusic(folder, progress)
                            else -> services.driveApi.scanMusic(folder, progress)
                        }
                    }
                    display(fresh)
                    root = fresh.root
                    services.prefs.musicFolder = fresh.root
                    withContext(Dispatchers.IO) { store.save(fresh) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                error = "Access has expired. Choose the music folder again."
            } catch (e: Exception) {
                error = e.readable("Couldn't read the music folder.")
            } finally {
                if (isActive) scanning = false
            }
            if (error == null) readDetails()
        }
    }

    private suspend fun display(index: MusicIndex) {
        val cached = withContext(Dispatchers.IO) { store.readTags(index) }
        tags.putAll(cached)
        val snapshot = tags.toMap()
        val built = withContext(Dispatchers.Default) { MusicLibrary(index, snapshot) }
        val saved = withContext(Dispatchers.IO) { store.loadQueue(built) }
        library = built
        playback.restore(saved)
    }

    fun changeDetails(enabled: Boolean) {
        details = enabled
        services.prefs.readMusicDetails = enabled
        if (!scanning) readDetails()
    }

    private fun readDetails() {
        metadata?.cancel()
        detailsLeft = 0
        val current = library ?: return
        val local = current.root.id.startsWith("content://")
        val network = context.getSystemService(ConnectivityManager::class.java)
        fun allowed() = local || (details && network?.isActiveNetworkMetered == false)
        if (!allowed()) return
        metadata = scope.launch {
            val known = tags.toMap()
            val missing = withContext(Dispatchers.Default) {
                current.playlist(current.root.id).filter { it.file.key !in known && (local || it.file.size > 0) }
            }
            if (missing.isEmpty()) return@launch
            detailsLeft = missing.size
            try {
                for (batch in missing.chunked(if (local) 32 else 4)) {
                    if (!allowed()) break
                    val result = withContext(Dispatchers.IO) {
                        val job = coroutineContext[Job]!!
                        buildMap {
                            for (song in batch) {
                                ensureActive()
                                if (!allowed()) break
                                playback.sources.readTags(context, song) { job.isActive && allowed() }?.let { put(song.file.key, it) }
                            }
                        }
                    }
                    // A track may already have supplied more complete tags during playback.
                    rememberTags(result.filterKeys { it !in tags })
                    detailsLeft -= batch.size
                }
                val snapshot = tags.toMap()
                library = withContext(Dispatchers.Default) { MusicLibrary(current.index, snapshot) }
            } finally {
                if (isActive) detailsLeft = 0
            }
        }
    }

    fun rememberTags(values: Map<String, Tags>) {
        if (values.isEmpty()) return
        tags.putAll(values)
        store.update(values)
    }

    fun keepCover(key: String, bytes: ByteArray) {
        cover?.cancel()
        cover = scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { playback.sources.saveEmbeddedCover(key, bytes) }.getOrDefault(false) }
            if (saved) tags[key]?.let { rememberTags(mapOf(key to it.copy(embeddedCover = true))) }
        }
    }

    fun forget() {
        val previous = scan
        previous?.cancel()
        val previousMetadata = metadata
        previousMetadata?.cancel()
        val previousCover = cover
        previousCover?.cancel()
        detailsLeft = 0
        scanning = false
        playback.stop()
        releaseTree(root)
        root = null
        services.prefs.musicFolder = null
        tags.clear()
        library = null
        error = null
        val pending = cleanup
        cleanup = scope.launch(Dispatchers.IO) {
            pending?.join()
            previous?.join()
            previousMetadata?.join()
            previousCover?.join()
            store.clear()
            playback.sources.clear()
        }
    }
}
