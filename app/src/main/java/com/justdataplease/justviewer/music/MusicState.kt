package com.justdataplease.justviewer.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.justdataplease.justviewer.Services
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.isDue
import com.justdataplease.justviewer.data.maxAge
import com.justdataplease.justviewer.drive.readable
import com.justdataplease.justviewer.unmetered
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared with the playback service so changing screens doesn't discard a scan or interrupt a song. */
class MusicState(private val context: Context, private val services: Services) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = MusicStore(context)
    val playback = MusicPlayback(context, this, store)
    val translator = LyricsTranslator(context, services.prefs)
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
    var error by mutableStateOf<String?>(null)
        private set

    /** Folders opened lately, newest first. Each keeps its list on the phone, so going back to one only asks for changes. */
    var recent by mutableStateOf(services.prefs.recentMusic ?: listOfNotNull(root))
        private set
    private var scan: Job? = null
    /** The music on screen with its newest check; [library] stays the same object while nothing changes. */
    private var checked by mutableStateOf<MusicIndex?>(null)
    val checkedAt get() = checked?.scannedAt ?: 0L
    private var tried = 0L
    private val tagReader = TagReader()
    private var cover: Job? = null
    private var cleanup: Job? = null
    private val unsaved = HashMap<String, Tags>()
    private var saving: Job? = null

    fun load() {
        val folder = root ?: return
        if (scanning) return
        val index = checked
        if (index == null || isDue(index.scannedAt, index.cursor, tried)) read(folder, cached = true)
    }

    fun refresh() { root?.let { read(it, cached = false) } }

    /** A folder picked on the phone, with lasting access to it. */
    fun device(uri: Uri): FolderRef? = try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The address only hints at the name; a folder that was read before has its own.
        (recent + listOfNotNull(root)).find { it.id == uri.toString() } ?: FolderRef(uri.toString(), uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifEmpty { null } ?: "Music")
    } catch (_: SecurityException) {
        error = "Can't keep access to this folder. Choose it again in Files."
        null
    }

    /** Sets the open folder and the recent ones; a folder that is neither any more leaves the phone. */
    private fun keep(open: FolderRef?, folders: List<FolderRef>) {
        val gone = (recent + listOfNotNull(root)).distinctBy { it.id }.filter { old -> old.id != open?.id && folders.none { it.id == old.id } }
        root = open
        recent = folders
        services.prefs.musicFolder = open
        services.prefs.recentMusic = folders
        for (folder in gone) {
            if (folder.isDevice) runCatching {
                context.contentResolver.releasePersistableUriPermission(folder.id.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            scope.launch(Dispatchers.IO) { store.delete(folder.id) }
        }
    }

    private fun close() {
        scan?.cancel()
        cover?.cancel()
        playback.stop()
        tags.clear()
        library = null
        checked = null
        scanning = false
        error = null
    }

    /** As in the gallery: another folder opens from the phone and is checked for changes; the open one is read in full again. */
    fun choose(folder: FolderRef) {
        val again = root?.id == folder.id
        if (!again) close()
        keep(folder, (listOf(folder) + recent.filter { it.id != folder.id }).take(6))
        read(folder, cached = !again, whole = again)
    }

    /** Off the recent list. The open folder stays open and only leaves the list. */
    fun forgetFolder(folder: FolderRef) = keep(root, recent.filter { it.id != folder.id })

    /** With [cached], what was read before is enough while it isn't old. Drive is only asked for changes, unless the [whole] folder is wanted. */
    private fun read(folder: FolderRef, cached: Boolean, whole: Boolean = false) {
        scan?.cancel()
        scanning = true
        found = 0
        error = null
        tried = System.currentTimeMillis()
        scan = scope.launch {
            try {
                cleanup?.join()
                val known = checked?.takeIf { it.root.id == folder.id }
                    ?: withContext(Dispatchers.IO) { store.load(folder.id) }?.also { display(it) }
                if (known == null || !cached || System.currentTimeMillis() - known.scannedAt > maxAge(known.cursor)) {
                    val progress = { count: Int -> if (root?.id == folder.id) found = count }
                    val updated = if (whole || known?.cursor == null) null else withContext(Dispatchers.IO) { services.driveApi.updateMusic(known) }
                    // As in the gallery: a place in Drive's changes that is of no use any more isn't asked about every minute.
                    if (updated == null && !whole && known?.cursor != null) checked = known.copy(cursor = null)
                    val fresh = updated ?: withContext(Dispatchers.IO) {
                        when {
                            folder.isDevice -> scanLocal(context.contentResolver, folder.id.toUri(), progress)
                            folder.isGcs -> services.gcs.scanMusic(folder, progress)
                            else -> services.driveApi.scanMusic(folder, known, progress)
                        }
                    }
                    val complete = fresh.scannedAt > 0
                    val before = known?.scannedAt ?: 0L
                    if (complete && before > 0 && fresh.root == known?.root && fresh.folders == known.folders && fresh.files == known.files) {
                        checked = fresh
                        withContext(NonCancellable + Dispatchers.IO) { store.saveCheck(fresh) }
                    } else if (complete || before == 0L) { // One read in full isn't replaced by one that Drive only answered in part.
                        display(fresh)
                        keep(fresh.root, recent.map { if (it.id == fresh.root.id) fresh.root else it })
                        withContext(NonCancellable + Dispatchers.IO) { store.save(fresh) }
                    }
                    if (!complete) error = "Google Drive couldn't read some folders. Retry later."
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
        }
    }

    private suspend fun display(index: MusicIndex) {
        val cached = withContext(Dispatchers.IO) { store.readTags(index) }
        // Tags in memory are newer: some may still be waiting to be saved.
        tags.putAll(cached - tags.keys)
        val snapshot = tags.toMap()
        val built = withContext(Dispatchers.Default) { MusicLibrary(index, snapshot) }
        val saved = withContext(Dispatchers.IO) { store.loadQueue(built) }
        library = built
        checked = index
        playback.restore(saved)
    }

    fun changeDetails(enabled: Boolean) {
        details = enabled
        services.prefs.readMusicDetails = enabled
    }

    /** A visible track owns its read. Scrolling away or opening another folder cancels it. */
    suspend fun readDetails(song: Song) {
        val current = library ?: return
        val key = song.file.key
        if (key in tags) return
        val local = current.root.isDevice
        if (!local && (!details || song.file.size <= 0)) return
        // Avoid starting requests for rows that only flash past during a fling.
        if (!local) delay(250)
        val value = tagReader.read { active ->
            fun allowed() = active() && current === library && (local || details && context.unmetered)
            if (allowed()) playback.sources.readTags(context, song, ::allowed) else null
        } ?: return
        // Never overwrite tags that playback has supplied in the meantime.
        if (current === library && key !in tags) rememberTags(mapOf(key to value))
    }

    fun rememberTags(values: Map<String, Tags>) {
        if (values.isEmpty()) return
        tags.putAll(values)
        // Every write holds the tags of all tracks, so those read within a few seconds are saved together.
        unsaved += values
        if (saving?.isActive != true) saving = scope.launch {
            delay(5_000)
            store.update(unsaved)
            unsaved.clear()
        }
    }

    fun keepCover(key: String, bytes: ByteArray) {
        cover?.cancel()
        cover = scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { playback.sources.saveEmbeddedCover(key, bytes) }.getOrDefault(false) }
            if (saved) tags[key]?.let { rememberTags(mapOf(key to it.copy(embeddedCover = true))) }
        }
    }

    /** For another Google account: folders on the phone have nothing to do with it and stay. */
    fun forgetCloud() {
        val open = root?.takeIf { it.isDevice }
        val device = recent.filter { it.isDevice }
        if (open == null && device.isEmpty()) return forget()
        if (open == null) close()
        keep(open, device)
    }

    fun forget() {
        val previous = scan
        previous?.cancel()
        val previousCover = cover
        previousCover?.cancel()
        saving?.cancel()
        unsaved.clear()
        scanning = false
        playback.stop()
        keep(null, emptyList())
        tags.clear()
        library = null
        checked = null
        error = null
        val pending = cleanup
        cleanup = scope.launch(Dispatchers.IO) {
            pending?.join()
            previous?.join()
            previousCover?.join()
            store.clear()
            playback.sources.clear()
        }
    }
}
