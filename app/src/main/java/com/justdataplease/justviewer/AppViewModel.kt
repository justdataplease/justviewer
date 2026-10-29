package com.justdataplease.justviewer

import android.app.Application
import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.justdataplease.justviewer.data.Album
import com.justdataplease.justviewer.data.DriveUser
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.GridLevels
import com.justdataplease.justviewer.data.Library
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Media
import com.justdataplease.justviewer.data.Memory
import com.justdataplease.justviewer.demo.DemoDrive
import com.justdataplease.justviewer.drive.AuthStep
import com.justdataplease.justviewer.drive.DriveSource
import com.justdataplease.justviewer.drive.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import java.io.File
import java.io.IOException

sealed interface AlbumKey {
    val title: String

    data class Folder(val folderId: String, override val title: String) : AlbumKey
    data object Favorites : AlbumKey { override val title = "Favorites" }
    data object Videos : AlbumKey { override val title = "Videos" }
    data object Screenshots : AlbumKey { override val title = "Screenshots" }
    data object Archive : AlbumKey { override val title = "Archive" }
}

sealed interface Route {
    data object Welcome : Route
    data object Home : Route
    data class Picker(val firstRun: Boolean) : Route
    data class AlbumView(val album: AlbumKey) : Route {
        /** Kept with the route so the album keeps its scroll position under the viewer. */
        val grid = LazyGridState()
    }
    data object Settings : Route
    data class Viewer(val items: List<Media>, val start: Int, val slideshow: Boolean = false) : Route
}

data class SearchSuggestions(
    val years: List<Pair<Int, Int>> = emptyList(),
    val cameras: List<String> = emptyList(),
    val albums: List<String> = emptyList(),
    val hasVideos: Boolean = false,
    val hasScreenshots: Boolean = false,
    val hasLocations: Boolean = false,
)

class AppViewModel(private val app: Application) : AndroidViewModel(app) {
    private val services = app.services
    private val prefs = services.prefs

    var demo by mutableStateOf(prefs.demo)
        private set
    val drive: DriveSource get() = if (demo) services.demo else services.driveApi

    val routes = mutableStateListOf<Route>()
    val route: Route get() = routes.last()
    var tab by mutableIntStateOf(0)

    // Grid positions live here: screens leave composition while the viewer is open.
    val photosGrid = LazyGridState()
    val albumsGrid = LazyGridState()
    val searchGrid = LazyGridState()

    /** The photo the viewer closed on; grids scroll to it if it isn't on screen. */
    var revealId by mutableStateOf<String?>(null)

    var user by mutableStateOf(prefs.user)
        private set
    var connecting by mutableStateOf(false)
        private set
    var authError by mutableStateOf<String?>(null)
    var needsReconnect by mutableStateOf(false)
        private set

    /** A Google consent screen the activity should show. */
    var consent by mutableStateOf<PendingIntent?>(null)
        private set
    private var reconnectIntent: PendingIntent? = null

    var folder by mutableStateOf(prefs.folder)
        private set
    var recentFolders by mutableStateOf(prefs.recentFolders)
        private set
    var index by mutableStateOf<LibraryIndex?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set
    var scanFound by mutableIntStateOf(0)
        private set
    var scanError by mutableStateOf<String?>(null)
        private set
    var includeSubfolders by mutableStateOf(prefs.includeSubfolders)
        private set

    var favorites by mutableStateOf(prefs.favorites)
        private set
    var archived by mutableStateOf(prefs.archived)
        private set
    var gridLevel by mutableIntStateOf(GridLevels.clamp(prefs.gridLevel))
        private set

    /** Everything in the library, newest first, archived included. */
    var all by mutableStateOf<List<Media>>(emptyList())
        private set
    /** The Photos tab: [all] without archived items. */
    var timeline by mutableStateOf<List<Media>>(emptyList())
        private set
    var albums by mutableStateOf<List<Album>>(emptyList())
        private set
    var memories by mutableStateOf<List<Memory>>(emptyList())
        private set
    var suggestions by mutableStateOf(SearchSuggestions())
        private set
    private var corpus: List<Pair<Media, String>> = emptyList()

    var query by mutableStateOf("")
        private set
    var searchResults by mutableStateOf<List<Media>>(emptyList())
        private set
    var searchingDrive by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
    var shareIntent by mutableStateOf<Intent?>(null)
    var transferLabel by mutableStateOf<String?>(null)
        private set
    var transferDone by mutableLongStateOf(0L)
        private set
    var transferTotal by mutableLongStateOf(0L)
        private set

    private var scanJob: Job? = null
    private var deriveJob: Job? = null
    private var searchJob: Job? = null
    private var transferJob: Job? = null

    init {
        when {
            demo -> {
                routes += Route.Home
                loadLibrary(folder ?: DemoDrive.LIBRARY.also { folder = it }, force = false)
            }
            prefs.account == null -> routes += Route.Welcome
            else -> {
                routes += Route.Home
                folder?.let { loadLibrary(it, force = false) } ?: routes.add(Route.Picker(firstRun = true))
                viewModelScope.launch { onStartupAuth(services.auth.authorize()) }
            }
        }
    }

    // ---- Navigation

    fun push(route: Route) {
        routes += route
    }

    /** Returns false when there is nothing to go back to. */
    fun back(): Boolean {
        if (routes.size <= 1) return false
        routes.removeAt(routes.lastIndex)
        return true
    }

    fun closeViewer(lastId: String?) {
        revealId = lastId
        back()
    }

    fun openViewer(items: List<Media>, start: Int, slideshow: Boolean = false) {
        if (items.isNotEmpty()) push(Route.Viewer(items, start.coerceIn(0, items.lastIndex), slideshow))
    }

    // ---- Google account

    fun connect() {
        connecting = true
        authError = null
        viewModelScope.launch { onAuth(services.auth.authorize()) }
    }

    fun reconnect() {
        val intent = reconnectIntent
        if (intent != null) {
            reconnectIntent = null
            connecting = true
            consent = intent
        } else connect()
    }

    fun consentShown() {
        consent = null
    }

    fun onConsentResult(data: Intent?) {
        onAuth(services.auth.fromConsent(data))
    }

    /** A different Google account was picked: start over with that account's Drive. */
    fun switchAccount(email: String) {
        if (email == prefs.account) return
        services.auth.signOut()
        services.auth.account = email
        prefs.account = email
        resetLibrary()
        routes.clear()
        routes += Route.Welcome
        connect()
    }

    private fun onAuth(step: AuthStep) {
        when (step) {
            is AuthStep.NeedsConsent -> consent = step.intent
            is AuthStep.Failed -> {
                connecting = false
                authError = step.message
            }
            is AuthStep.Granted -> viewModelScope.launch {
                val fetched = runCatching { drive.user() }
                connecting = false
                fetched.onFailure { authError = it.message }
                val signedIn = fetched.getOrNull() ?: return@launch
                needsReconnect = false
                user = signedIn
                prefs.user = signedIn
                val email = step.email ?: signedIn.email
                prefs.account = email
                services.auth.account = email
                if (route is Route.Welcome) {
                    routes.clear()
                    routes += Route.Home
                    folder?.let { loadLibrary(it, force = true) } ?: routes.add(Route.Picker(firstRun = true))
                } else folder?.let { refresh() }
            }
        }
    }

    private fun onStartupAuth(step: AuthStep) {
        when (step) {
            is AuthStep.Granted -> needsReconnect = false
            is AuthStep.NeedsConsent -> {
                reconnectIntent = step.intent
                needsReconnect = true
            }
            is AuthStep.Failed -> Unit // Usually offline; the cached library still shows.
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun disconnect() {
        val wasDemo = demo
        viewModelScope.launch {
            val token = services.auth.signOut()
            if (token != null && !wasDemo) withContext(Dispatchers.IO) {
                runCatching {
                    val request = Request.Builder().url("https://oauth2.googleapis.com/revoke")
                        .post(FormBody.Builder().add("token", token).build()).build()
                    services.http.newCall(request).await().close()
                }
            }
            withContext(Dispatchers.IO) {
                services.indexStore.clear()
                app.imageLoader.diskCache?.clear()
                File(app.cacheDir, "shared").deleteRecursively()
            }
            app.imageLoader.memoryCache?.clear()
            prefs.clearAccount()
            demo = false
            user = null
            needsReconnect = false
            resetLibrary()
            favorites = emptySet()
            archived = emptySet()
            routes.clear()
            routes += Route.Welcome
        }
    }

    fun startDemo() {
        demo = true
        prefs.demo = true
        user = DriveUser("Sample library", "Generated on this phone", null)
        prefs.user = user
        routes.clear()
        routes += Route.Home
        openFolder(DemoDrive.LIBRARY)
    }

    // ---- Library

    fun openFolder(ref: FolderRef) {
        folder = ref
        prefs.folder = ref
        recentFolders = (listOf(ref) + recentFolders.filter { it.id != ref.id }).take(6)
        prefs.recentFolders = recentFolders
        index = null
        derive()
        while (routes.size > 1 && route !is Route.Home) routes.removeAt(routes.lastIndex)
        if (route !is Route.Home) {
            routes.clear()
            routes += Route.Home
        }
        tab = 0
        loadLibrary(ref, force = false)
    }

    private fun loadLibrary(ref: FolderRef, force: Boolean) {
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { services.indexStore.load(ref.id) }
            if (folder?.id != ref.id) return@launch
            if (cached != null) applyIndex(cached)
            val stale = cached == null || System.currentTimeMillis() - cached.scannedAt > STALE_MS ||
                cached.includeSubfolders != includeSubfolders
            if (force || stale) refresh()
        }
    }

    fun refresh() {
        val ref = folder ?: return
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            scanning = true
            scanError = null
            scanFound = 0
            try {
                val fresh = withContext(Dispatchers.IO) { drive.scan(ref, includeSubfolders) { scanFound = it } }
                if (folder?.id == ref.id) {
                    applyIndex(fresh)
                    withContext(Dispatchers.IO) { services.indexStore.save(fresh) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                scanError = e.message ?: "Couldn't read Google Drive."
                if (services.auth.needsConsent) needsReconnect = true
            } finally {
                scanning = false
            }
        }
    }

    fun changeIncludeSubfolders(on: Boolean) {
        includeSubfolders = on
        prefs.includeSubfolders = on
        refresh()
    }

    private fun applyIndex(value: LibraryIndex) {
        index = value
        derive()
    }

    private fun resetLibrary() {
        scanJob?.cancel()
        folder = null
        recentFolders = emptyList()
        index = null
        scanError = null
        derive()
    }

    private fun derive() {
        deriveJob?.cancel()
        val current = index
        if (current == null) {
            all = emptyList(); timeline = emptyList(); albums = emptyList(); memories = emptyList()
            corpus = emptyList(); suggestions = SearchSuggestions(); searchResults = emptyList()
            return
        }
        val hidden = archived
        deriveJob = viewModelScope.launch {
            // Published together, so the grid's first frame already has its "On this day" row.
            val sorted = withContext(Dispatchers.Default) { Library.newestFirst(current.items) }
            val visible = withContext(Dispatchers.Default) { sorted.filter { it.id !in hidden } }
            val newAlbums = withContext(Dispatchers.Default) { Library.albums(current, hidden) }
            val newMemories = withContext(Dispatchers.Default) { Library.onThisDay(visible) }
            all = sorted
            timeline = visible
            albums = newAlbums
            memories = newMemories
            corpus = withContext(Dispatchers.Default) { sorted.map { it to Library.searchText(it, current) } }
            suggestions = withContext(Dispatchers.Default) { suggest(visible, newAlbums) }
            if (query.isNotBlank()) search(query)
        }
    }

    private fun suggest(items: List<Media>, albums: List<Album>) = SearchSuggestions(
        years = items.groupingBy { Library.localDate(it.takenAt).year }.eachCount().toList().sortedByDescending { it.first },
        cameras = items.mapNotNull { it.camera }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key },
        albums = albums.sortedByDescending { it.count }.take(10).map { it.title },
        hasVideos = items.any { it.isVideo },
        hasScreenshots = items.any { it.isScreenshot },
        hasLocations = items.any { it.hasLocation },
    )

    fun albumItems(key: AlbumKey): List<Media> = when (key) {
        is AlbumKey.Folder -> all.filter { it.folderId == key.folderId && it.id !in archived }
        AlbumKey.Favorites -> all.filter { it.id in favorites }
        AlbumKey.Videos -> timeline.filter { it.isVideo }
        AlbumKey.Screenshots -> timeline.filter { it.isScreenshot }
        AlbumKey.Archive -> all.filter { it.id in archived }
    }

    fun folderPathOf(item: Media): String {
        val i = index ?: return ""
        val folder = item.folderId?.let { i.folders[it] } ?: return i.root.name
        val inside = Library.folderPath(folder.parentId, i)
        return listOf(i.root.name, inside, if (folder.id == i.root.id) "" else folder.name).filter { it.isNotEmpty() }.joinToString(" / ")
    }

    // ---- Search

    fun search(text: String) {
        query = text
        searchJob?.cancel()
        if (text.isBlank()) {
            searchResults = emptyList()
            searchingDrive = false
            return
        }
        val root = folder
        searchJob = viewModelScope.launch {
            delay(200)
            val local = withContext(Dispatchers.Default) { Library.search(corpus, text, favorites) }
            searchResults = local
            val words = text.trim()
            if (demo || root == null || words.length < 3) return@launch
            searchingDrive = true
            try {
                delay(400)
                val ids = drive.contentSearch(words, root)
                val known = local.mapTo(HashSet()) { it.id }
                val extra = all.filter { it.id in ids && it.id !in known && it.id !in archived }
                if (extra.isNotEmpty()) searchResults = local + extra
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Drive's content search is a bonus; local results stay.
            } finally {
                searchingDrive = false
            }
        }
    }

    // ---- Favorites, archive, grid

    fun setFavorite(ids: Collection<String>, on: Boolean) {
        favorites = if (on) favorites + ids else favorites - ids.toSet()
        prefs.favorites = favorites
    }

    fun setArchived(ids: Collection<String>, on: Boolean) {
        archived = if (on) archived + ids else archived - ids.toSet()
        prefs.archived = archived
        derive()
        message = when {
            on && ids.size == 1 -> "Moved to Archive"
            on -> "${ids.size} items moved to Archive"
            else -> "Back in Photos"
        }
    }

    fun zoomGrid(delta: Int) {
        val next = GridLevels.clamp(gridLevel + delta)
        if (next != gridLevel) {
            gridLevel = next
            prefs.gridLevel = next
        }
    }

    // ---- Share and save

    fun share(items: List<Media>) {
        if (items.isEmpty()) return
        startTransfer(if (items.size == 1) "Preparing to share" else "Preparing ${items.size} items", items) {
            val dir = File(app.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
            val uris = ArrayList<android.net.Uri>()
            var before = 0L
            items.forEachIndexed { i, item ->
                val file = File(File(dir, i.toString()).apply { mkdirs() }, safeName(item.name))
                file.outputStream().use { out -> drive.download(item, out) { progress(before + it) } }
                before += file.length()
                uris += FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            }
            val type = when {
                items.size == 1 -> items[0].mimeType
                items.all { !it.isVideo } -> "image/*"
                items.all { it.isVideo } -> "video/*"
                else -> "*/*"
            }
            val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            send.type = type
            send.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            withContext(Dispatchers.Main) { shareIntent = Intent.createChooser(send, null) }
        }
    }

    fun save(items: List<Media>) {
        if (items.isEmpty()) return
        startTransfer(if (items.size == 1) "Saving to this phone" else "Saving ${items.size} items", items) {
            var before = 0L
            for (item in items) {
                saveOne(item) { progress(before + it) }
                before += item.size
            }
            withContext(Dispatchers.Main) {
                message = if (items.size == 1) "Saved to ${if (items[0].isVideo) "Movies" else "Pictures"}/JustViewer"
                else "Saved ${items.size} items to Pictures/JustViewer"
            }
        }
    }

    fun cancelTransfer() {
        transferJob?.cancel()
    }

    private var lastProgress = 0L

    private fun progress(done: Long) {
        val now = System.currentTimeMillis()
        if (now - lastProgress > 120) {
            lastProgress = now
            transferDone = done
        }
    }

    private fun startTransfer(label: String, items: List<Media>, work: suspend () -> Unit) {
        transferJob?.cancel()
        transferJob = viewModelScope.launch {
            transferLabel = label
            transferDone = 0
            transferTotal = items.sumOf { it.size.coerceAtLeast(0) }
            try {
                withContext(Dispatchers.IO) { work() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Couldn't download from Google Drive."
            } finally {
                transferLabel = null
            }
        }
    }

    private suspend fun saveOne(item: Media, onBytes: (Long) -> Unit) {
        val resolver = app.contentResolver
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        fun values(dir: String) = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName(item.name))
            put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/JustViewer")
            put(MediaStore.MediaColumns.DATE_TAKEN, item.takenAt)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (item.isVideo) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
        val uri = runCatching { resolver.insert(collection, values(if (item.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES)) }.getOrNull()
            // Formats the gallery collections refuse (some RAW files) go to Downloads instead.
            ?: resolver.insert(MediaStore.Downloads.getContentUri(volume), values(Environment.DIRECTORY_DOWNLOADS))
            ?: throw IOException("Couldn't create a file on this phone.")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Couldn't write to this phone.")).use { drive.download(item, it, onBytes) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun safeName(name: String) = name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "photo" }

    private companion object {
        const val STALE_MS = 60 * 60 * 1000L
    }
}
