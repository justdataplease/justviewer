package com.justdataplease.justviewer

import android.app.Application
import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.pager.PagerState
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
import com.justdataplease.justviewer.data.OwnClient
import com.justdataplease.justviewer.data.isDue
import com.justdataplease.justviewer.data.maxAge
import com.justdataplease.justviewer.drive.Access
import com.justdataplease.justviewer.drive.AuthStep
import com.justdataplease.justviewer.drive.DriveException
import com.justdataplease.justviewer.drive.DriveLinks
import com.justdataplease.justviewer.drive.DriveSource
import com.justdataplease.justviewer.drive.OwnClientAuth
import com.justdataplease.justviewer.drive.PartlyRead
import com.justdataplease.justviewer.gcs.Gcs
import com.justdataplease.justviewer.drive.FolderLocation
import com.justdataplease.justviewer.drive.MediaSource
import com.justdataplease.justviewer.gcs.GcsApi
import com.justdataplease.justviewer.gcs.GcsThumbs
import com.justdataplease.justviewer.gcs.PhotoExif
import com.justdataplease.justviewer.drive.await
import com.justdataplease.justviewer.drive.readable
import com.justdataplease.justviewer.music.LyricsIn
import com.justdataplease.justviewer.ui.EntryCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.NumberFormat
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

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
    /** [cloudStorage] opens the picker on Cloud Storage instead of Google Drive. */
    data class Picker(val firstRun: Boolean, val cloudStorage: Boolean = false, val music: Boolean = false) : Route
    data object Music : Route
    data class MusicFolder(val id: String) : Route {
        val list = LazyListState()
    }
    /** The player in full, over the music folders. */
    data object NowPlaying : Route
    data class AlbumView(val album: AlbumKey) : Route {
        /** Kept with the route so the album keeps its scroll position under the viewer. */
        val grid = LazyGridState()
    }
    data object Settings : Route
    /** A shared Drive folder link or public bucket, opened without signing in. */
    data class SharedLink(val music: Boolean = false) : Route
    /** Signing in through the person's own Google Cloud project. */
    data object OwnProject : Route
    data class Viewer(val items: List<Media>, val start: Int, val slideshow: Boolean = false) : Route {
        /** Kept with the route so the viewer is on the same photo after a look at the music. */
        val pager = PagerState(currentPage = start) { items.size }
    }
}

/** The search and scrolling of the music in [root], kept while Images or the player is open. */
class MusicPlace(val root: String?) {
    val list = LazyListState()
    val albums = LazyGridState()
    var results by mutableStateOf(LazyListState())
        private set
    var query by mutableStateOf("")
        private set

    /** Other results start at their top. */
    fun search(text: String) {
        if (text != query) results = LazyListState()
        query = text
    }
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
    val music get() = services.music

    var demo by mutableStateOf(prefs.demo)
        private set

    /** Showing a shared link without any Google sign-in. */
    var linkMode by mutableStateOf(prefs.linkMode)
        private set
    var linkError by mutableStateOf<String?>(null)
    var openingLink by mutableStateOf(false)
        private set

    /** The person's own Google Cloud client, when sign-in goes through their project. */
    var ownClient by mutableStateOf(prefs.ownClient)
        private set
    val drive: DriveSource get() = if (demo) services.demo else services.driveApi
    val gcs: GcsApi get() = services.gcs

    fun sourceOf(ref: FolderRef): MediaSource = if (ref.isGcs) services.gcs else drive
    fun sourceOf(item: Media): MediaSource = if (item.isGcs) services.gcs else drive
    fun sourceOf(location: FolderLocation): MediaSource = when (location) {
        is FolderLocation.Children -> sourceOf(location.folder)
        // The sample library has one sample project, holding Google's public sample bucket.
        FolderLocation.Projects, is FolderLocation.Buckets -> if (demo) services.demo else services.gcs
        else -> drive
    }
    fun mediaUrl(item: Media): String = sourceOf(item).mediaUrl(item)

    /** Google permissions given so far. */
    var driveAllowed by mutableStateOf(prefs.driveAllowed)
        private set
    var storageAllowed by mutableStateOf(prefs.storageAllowed)
        private set
    var projectsAllowed by mutableStateOf(prefs.projectsAllowed)
        private set
    private var pendingAccess: Access? = null
    var gcsProject by mutableStateOf(prefs.gcsProject)
        private set

    /** Images or Music; the app opens on the one used last. */
    var musicOpen by mutableStateOf(prefs.musicOpen)
        private set

    // Each section keeps its own screens, so it is as it was left after a visit to the other one.
    private val imageRoutes = mutableStateListOf<Route>()
    private val musicRoutes = mutableStateListOf<Route>(Route.Music)
    private val screens get() = if (musicOpen) musicRoutes else imageRoutes
    val routes: List<Route> get() = screens
    val route: Route get() = routes.last()

    /** Photos, Albums or Search, inside Images. */
    var tab by mutableIntStateOf(prefs.tab)
        private set
    /** Folders, Albums or Search, inside Music. */
    var musicTab by mutableIntStateOf(prefs.musicTab)
        private set
    private var lastPlace = MusicPlace(null)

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

    /** The folder is being read for the first time: the library on screen grows as photos are found. */
    var reading by mutableStateOf(false)
        private set
    var includeSubfolders by mutableStateOf(prefs.includeSubfolders)
        private set
    var readPhotoDetails by mutableStateOf(prefs.readPhotoDetails)
        private set
    var showLyrics by mutableStateOf(prefs.showLyrics)
        private set
    /** The language lyrics are translated to, or null for none. */
    var lyricsIn by mutableStateOf(LyricsIn.of(prefs.lyricsIn))
        private set

    /** Progress of reading dates and camera details from Cloud Storage JPEGs. */
    var detailsDone by mutableIntStateOf(0)
        private set
    var detailsTotal by mutableIntStateOf(0)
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
    /** What each photo can be found by; made by the first search. */
    private var corpus: List<Pair<Media, String>>? = null

    /** Google's answer to the last search, with the folder and words it was for. */
    private var driveHits: Pair<String, Set<String>>? = null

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
    private var detailsJob: Job? = null

    /** When the last read ended, also one that failed or left folders out. */
    private var lastRead = 0L

    /** The last check of the open folder that worked, for the screen. Unfinished uploads can hold scannedAt back. */
    var checkedAt by mutableLongStateOf(0L)
        private set
    private var derivedOn: LocalDate? = null

    /** The music folder whose covers the gallery leaves out now. */
    private var coversOf: String? = null

    init {
        when {
            demo -> {
                imageRoutes += Route.Home
                loadLibrary(folder ?: DemoDrive.LIBRARY.also { folder = it }, force = false)
            }
            linkMode && folder != null -> {
                imageRoutes += Route.Home
                loadLibrary(folder!!, force = false)
            }
            prefs.account == null -> imageRoutes += Route.Welcome
            else -> {
                imageRoutes += if (folder == null) Route.Picker(firstRun = true) else Route.Home
                folder?.let { loadLibrary(it, force = false) }
                viewModelScope.launch { onStartupAuth(services.auth.authorize()) }
            }
        }
    }

    // ---- Navigation

    fun openSection(music: Boolean) {
        if (music == musicOpen) return
        musicOpen = music
        prefs.musicOpen = music
        if (!music) coversChanged()
    }

    /** Another music folder, or none: its covers leave the gallery, and the last one's come back. */
    private fun coversChanged() {
        if (prefs.musicFolder?.id != coversOf) derive()
    }

    fun forgetMusic() {
        music.forget()
        musicRoutes.removeAll { it is Route.MusicFolder }
        if (!musicOpen) coversChanged()
    }

    /** The button of the open section closes its albums and folders. */
    fun toTop() {
        while (back()) Unit
    }

    /** A tap on the player's notification: to the music or the player, also out of a folder picker. */
    fun openPlayer() {
        openSection(music = true)
        while (route != Route.NowPlaying && route !is Route.MusicFolder && back()) Unit
    }

    fun openTab(i: Int) {
        tab = i
        prefs.tab = i
    }

    fun openMusicTab(i: Int) {
        musicTab = i
        prefs.musicTab = i
    }

    /** To [id], a folder above the open one. One opened from Albums or Search hasn't been through it. */
    fun musicUp(id: String) {
        if (id == music.root?.id) {
            toTop()
            openMusicTab(0)
            return
        }
        val above = musicRoutes.indexOf(Route.MusicFolder(id))
        while (routes.size > maxOf(above, 0) + 1) back()
        if (above < 0) push(Route.MusicFolder(id))
    }

    /** Where the music in [root] was left; another folder starts at its top. */
    fun musicPlace(root: String?) = lastPlace.takeIf { it.root == root } ?: MusicPlace(root).also { lastPlace = it }

    fun push(route: Route) {
        // A second tap can come before the screen has changed.
        if (route != this.route) screens += route
    }

    fun openMusicFolder(ref: FolderRef) {
        // The picker or link screen it was chosen in is done.
        while (back()) Unit
        lastPlace = MusicPlace(null)
        openSection(music = true)
        // Chosen from Images, a folder of the last music can still be open.
        while (back()) Unit
        openMusicTab(0)
        music.choose(ref)
    }

    /** Returns false when there is nothing to go back to. */
    fun back(): Boolean {
        if (routes.size <= 1) return false
        screens.removeAt(screens.lastIndex)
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

    /** Signs in for [access]: Drive from "Connect Google Drive", Cloud Storage from "Open Google Cloud Storage". */
    fun connect(access: Access = Access.Drive) {
        connecting = true
        authError = null
        pendingAccess = access
        authJob?.cancel()
        authStarted = System.currentTimeMillis()
        authJob = viewModelScope.launch { onAuth(services.auth.authorize(add = access)) }
    }

    private var authJob: Job? = null
    private var authStarted = 0L

    /**
     * Back in the app: an own-project sign-in that the browser didn't finish is given up, so the button works again.
     * Google's answer reaches the app while the browser is still open, so a finished sign-in is already done by now.
     */
    fun onResumed() {
        // The app can stay in memory for days, for one because of the music.
        index?.let {
            // "Today" and "On this day" are made for a date, also when no photo is new.
            if (derivedOn != LocalDate.now()) derive()
            if (scanJob?.isActive != true && isDue(it.scannedAt, it.cursor, lastRead)) refresh()
        }
        val job = authJob ?: return
        if (ownClient == null || !job.isActive || System.currentTimeMillis() - authStarted < 2_000) return
        viewModelScope.launch {
            delay(5_000)
            if (authJob === job && job.isActive) {
                job.cancel()
                connecting = false
                pendingAccess = null
                authError = "Sign-in didn't finish in the browser. Try again."
            }
        }
    }

    // ---- Shared links and the own Google Cloud project

    /** Opens a Drive folder shared with "Anyone with the link", or a public bucket, without signing in. */
    fun openLink(input: String) {
        val forMusic = (route as? Route.SharedLink)?.music == true
        linkError = null
        val driveId = DriveLinks.folderId(input)
        val bucket = if (driveId == null) Gcs.parse(input) else null
        if (driveId == null && bucket == null) {
            linkError = "Paste a Google Drive folder link or a gs:// path."
            return
        }
        openingLink = true
        viewModelScope.launch {
            try {
                val ref = if (driveId != null) {
                    if (BuildConfig.DRIVE_API_KEY.isEmpty() && !driveAllowed) throw IOException("This copy of DriveViewer can't open shared Drive links.")
                    services.driveApi.folderRef(driveId)
                } else {
                    bucket!!.ref().also { services.gcs.folders(FolderLocation.Children(it)) }
                }
                if (forMusic) {
                    if (route == Route.SharedLink(music = true)) openMusicFolder(ref)
                    return@launch
                }
                if (demo) {
                    demo = false
                    prefs.demo = false
                }
                if (prefs.account == null) {
                    linkMode = true
                    prefs.linkMode = true
                    user = DriveUser("Shared link", "No Google sign-in", null)
                    prefs.user = user
                }
                openFolder(ref)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DriveException) {
                linkError = if (driveId != null && (e.code == 403 || e.code == 404)) "This folder isn't shared with \"Anyone with the link\", or the link is wrong."
                else e.readable("Couldn't open this link.")
            } catch (e: Exception) {
                linkError = e.readable("Couldn't open this link.")
            } finally {
                openingLink = false
            }
        }
    }

    /** Another folder: the picker, or the link screen when there is no Google sign-in. */
    fun chooseFolder(cloudStorage: Boolean = folder?.isGcs == true) {
        push(if (linkMode) Route.SharedLink() else Route.Picker(firstRun = false, cloudStorage = cloudStorage))
    }

    /** Signs in through the person's own Google Cloud project from now on; returns what's wrong with the input. */
    fun useOwnClient(id: String, secret: String): String? {
        val client = OwnClient(id.trim(), secret.trim())
        if (!OwnClientAuth.looksLikeClientId(client.id)) return "That isn't a client ID. It ends in .apps.googleusercontent.com."
        if (client.secret.isEmpty()) return "Paste the client secret too."
        switchClient(client)
        return null
    }

    /** Back to signing in through DriveViewer's own project. */
    fun stopOwnClient() = switchClient(null)

    /** Gives back the current access, then signs in again with [client] for what was allowed before. */
    private fun switchClient(client: OwnClient?) {
        val access = usualAccess
        val signedIn = prefs.account != null
        val old = services.auth.signOut()
        viewModelScope.launch { revoke(old) }
        prefs.ownClient = client
        services.auth.own = client
        ownClient = client
        rememberAccess()
        if (client != null || signedIn) connect(access)
    }

    private suspend fun revoke(token: String?) {
        if (token == null || demo) return
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url("https://oauth2.googleapis.com/revoke")
                    .post(FormBody.Builder().add("token", token).build()).build()
                services.http.newCall(request).await().close()
            }
        }
    }

    fun reconnect() {
        val intent = reconnectIntent
        if (intent != null) {
            reconnectIntent = null
            connecting = true
            pendingAccess = null
            consent = intent
        } else connect(usualAccess)
    }

    /** The access this account already gave, for signing in again. */
    private val usualAccess get() = if (!driveAllowed && storageAllowed) Access.Storage else Access.Drive
    val signInExpired get() = needsReconnect || services.auth.needsConsent

    fun consentShown() {
        consent = null
    }

    fun onConsentResult(data: Intent?) {
        onAuth(services.auth.fromConsent(data, pendingAccess))
    }

    /** A different Google account was picked: start over with that account's Drive. */
    fun switchAccount(email: String) {
        if (email == prefs.account) return
        // Music on this device has nothing to do with the account.
        if (music.root?.isDevice != true) musicRoutes.removeAll { it is Route.MusicFolder }
        music.forgetCloud()
        val access = usualAccess
        services.auth.signOut()
        services.auth.account = email
        prefs.account = email
        rememberAccess()
        resetLibrary()
        startOver()
        connect(access)
    }

    private fun rememberAccess() {
        driveAllowed = services.auth.drive
        storageAllowed = services.auth.storage
        projectsAllowed = services.auth.projects
        prefs.driveAllowed = driveAllowed
        prefs.storageAllowed = storageAllowed
        prefs.projectsAllowed = projectsAllowed
    }

    private fun onAuth(step: AuthStep) {
        when (step) {
            is AuthStep.NeedsConsent -> consent = step.intent
            is AuthStep.Failed -> {
                connecting = false
                authError = step.message
            }
            is AuthStep.Granted -> viewModelScope.launch {
                val access = pendingAccess
                pendingAccess = null
                rememberAccess()
                // Drive knows the account's name and picture; a Cloud Storage-only sign-in has Google's sign-in details.
                val fetched = if (services.auth.drive && !demo) runCatching { drive.user() } else Result.success(step.user)
                connecting = false
                fetched.onFailure { authError = it.readable("Couldn't reach Google.") }
                val signedIn = fetched.getOrNull() ?: step.user
                if (signedIn == null && fetched.isFailure) return@launch
                needsReconnect = false
                if (musicOpen && music.error != null) music.refresh()
                if (!demo && signedIn != null) {
                    user = signedIn
                    prefs.user = signedIn
                }
                (step.email ?: signedIn?.email)?.let {
                    prefs.account = it
                    services.auth.account = it
                }
                if (linkMode) {
                    linkMode = false
                    prefs.linkMode = false
                }
                when {
                    // The first sign-in, from Welcome, a screen opened from it (the own-project setup) or the music
                    // picker, which stays open.
                    imageRoutes.first() is Route.Welcome -> {
                        imageRoutes.clear()
                        imageRoutes += if (folder == null) Route.Picker(firstRun = true, cloudStorage = access == Access.Storage) else Route.Home
                        folder?.let { loadLibrary(it, force = true) }
                        // Signed in from the Settings or a picker of Music, which stay open.
                        if (musicOpen) message = "Signed in to Google"
                    }
                    access == null -> folder?.let { refresh() }
                    access == Access.Storage -> message = "Cloud Storage access allowed"
                    else -> message = "Google Drive connected"
                }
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
            // Usually offline, and the cached library still shows; an own project's sign-in may have run out.
            is AuthStep.Failed -> if (services.auth.needsConsent) needsReconnect = true
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun disconnect() {
        forgetMusic()
        val wasDemo = demo
        viewModelScope.launch {
            val token = services.auth.signOut()
            if (!wasDemo) revoke(token)
            withContext(Dispatchers.IO) {
                services.indexStore.clear()
                app.imageLoader.diskCache?.clear()
                File(app.cacheDir, "shared").deleteRecursively()
            }
            app.imageLoader.memoryCache?.clear()
            prefs.clearAccount()
            rememberAccess()
            demo = false
            linkMode = false
            user = null
            needsReconnect = false
            resetLibrary()
            favorites = emptySet()
            archived = emptySet()
            startOver()
        }
    }

    /** To the first screen, also from Settings opened over the music. */
    private fun startOver() {
        while (back()) Unit
        imageRoutes.clear()
        imageRoutes += Route.Welcome
        openSection(music = false)
    }

    fun startDemo() {
        demo = true
        prefs.demo = true
        user = DriveUser("Sample library", "Generated on this phone", null)
        prefs.user = user
        openSection(music = false)
        openFolder(DemoDrive.LIBRARY)
    }

    // ---- Library

    fun openFolder(ref: FolderRef) {
        // Choosing the open folder once more reads all of it again, not only the changes.
        val again = ref.id == folder?.id
        folder = ref
        prefs.folder = ref
        recentFolders = (listOf(ref) + recentFolders.filter { it.id != ref.id }).take(6)
        prefs.recentFolders = recentFolders
        // A read still going belongs to the folder before; what it found so far is kept for that folder.
        scanJob?.cancel()
        scanError = null
        index = null
        checkedAt = 0L
        derive()
        // Chosen in Settings over the music, the photos still have to come to the front.
        if (musicOpen && ((route as? Route.Picker)?.music == false || route == Route.SharedLink(music = false))) {
            while (back()) Unit
            openSection(music = false)
        }
        imageRoutes.clear()
        imageRoutes += Route.Home
        openTab(0)
        loadLibrary(ref, force = again, whole = again)
    }

    private fun loadLibrary(ref: FolderRef, force: Boolean, whole: Boolean = false) {
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { services.indexStore.load(ref.id) }
            if (folder?.id != ref.id) return@launch
            if (cached != null) applyIndex(cached)
            val stale = cached == null || System.currentTimeMillis() - cached.scannedAt > maxAge(cached.cursor) ||
                cached.includeSubfolders != includeSubfolders
            if (force || stale) read(whole) else startDetails()
        }
    }

    fun refresh() = read(whole = false)

    /**
     * Reads the folder in the background; every screen stays usable meanwhile. A folder read for the first time shows
     * its photos as they're found; a library already read stays as it is until the new read is done. Drive is only asked
     * for what changed since then, unless the [whole] folder is wanted.
     */
    private fun read(whole: Boolean) {
        val ref = folder ?: return
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            val job = coroutineContext.job
            scanning = true
            scanError = null
            scanFound = 0
            val shown = index?.takeIf { it.root.id == ref.id && it.includeSubfolders == includeSubfolders }
            val firstRead = shown?.complete != true
            // A part read earlier stays on screen until this read has found more.
            val floor = shown?.items?.size ?: 0
            reading = firstRead
            val soFar = MutableStateFlow<LibraryIndex?>(null)
            val publisher = if (firstRead) launch {
                soFar.filterNotNull().filter { it.items.size > floor }.collect {
                    if (folder?.id == ref.id) applyIndex(it)
                    // The grid rebuilds with each update, so a big library updates less often.
                    delay(PUBLISH_MS + it.items.size / 20)
                }
            } else null
            try {
                detailsJob?.cancelAndJoin()
                // A new read lists Cloud Storage objects afresh; details already read stay with unchanged objects.
                val known = index?.takeIf { it.root.id == ref.id && ref.isGcs }?.items?.filter { it.metadataRead }.orEmpty().associateBy { it.id }
                val updated = shown?.takeIf { it.cursor != null && !whole }?.let { withContext(Dispatchers.IO) { sourceOf(ref).update(it) } }
                // Its place in Drive's changes is of no use any more. Should the whole read fail, it isn't due again in a minute.
                if (updated == null && !whole && shown?.cursor != null) index = shown.copy(cursor = null)
                val scanned = updated ?: withContext(Dispatchers.IO) {
                    sourceOf(ref).scan(ref, includeSubfolders) {
                        scanFound = it.items.size
                        if (firstRead) soFar.value = keepDetails(it, known)
                    }
                }
                publisher?.cancel()
                // Nothing less than the whole is saved from here on, also when another folder is opened now.
                soFar.value = null
                if (folder?.id == ref.id) {
                    val fresh = withContext(Dispatchers.Default) { keepDetails(scanned, known) }
                    val same = shown?.complete == true &&
                        withContext(Dispatchers.Default) { fresh.root == shown.root && fresh.folders == shown.folders && fresh.items == shown.items }
                    // Nothing new: the grid isn't built again and only the time of the check is written.
                    if (same) index = fresh else applyIndex(fresh)
                    checkedAt = System.currentTimeMillis()
                    withContext(NonCancellable + Dispatchers.IO) { if (same) services.indexStore.saveCheck(fresh) else services.indexStore.save(fresh) }
                }
            } catch (e: CancellationException) {
                // Another folder or setting: the part found waits in the cache for the folder's next open. Not after
                // signing out, which empties the recent list.
                val part = soFar.value?.takeIf { it.items.size > floor && recentFolders.any { r -> r.id == ref.id } }
                if (part != null) withContext(NonCancellable + Dispatchers.IO) { services.indexStore.save(part) }
                throw e
            } catch (e: Exception) {
                publisher?.cancel()
                // Photos found before the failure stay on screen and in the cache; the next read starts from them.
                // A read that only missed some folders is as good as the last one, and its thumbnail links are new.
                val enough = if (e is PartlyRead) maxOf(floor, 1) else floor + 1
                val part = soFar.value?.takeIf { it.items.size >= enough && folder?.id == ref.id }
                if (part != null) {
                    applyIndex(part)
                    withContext(Dispatchers.IO) { services.indexStore.save(part) }
                }
                val reason = e.readable("Couldn't read the folder.")
                val kept = index?.takeIf { firstRead && it.root.id == ref.id && !it.complete }?.items?.size ?: 0
                val count = NumberFormat.getIntegerInstance().format(kept)
                scanError = when {
                    kept == 0 -> reason
                    e is PartlyRead -> "Read $count photos and videos. $reason"
                    else -> "Stopped after $count photos and videos. $reason"
                }
                if (services.auth.needsConsent) needsReconnect = true
            } finally {
                // A read cancelled for a new one leaves the flags to it.
                if (scanJob === job) {
                    lastRead = System.currentTimeMillis()
                    scanning = false
                    reading = false
                }
            }
            startDetails()
        }
    }

    private fun keepDetails(fresh: LibraryIndex, known: Map<String, Media>): LibraryIndex =
        if (known.isEmpty()) fresh
        else fresh.copy(items = fresh.items.map { n -> known[n.id]?.takeIf { it.modifiedAt == n.modifiedAt } ?: n })

    private fun needsDetails(item: Media) = item.isGcs && !item.metadataRead && item.mimeType == "image/jpeg"

    fun changeShowLyrics(on: Boolean) {
        showLyrics = on
        prefs.showLyrics = on
    }

    fun changeLyricsIn(language: LyricsIn?) {
        lyricsIn = language
        prefs.lyricsIn = language?.code
    }

    fun changeReadPhotoDetails(on: Boolean) {
        readPhotoDetails = on
        prefs.readPhotoDetails = on
        if (on) startDetails() else {
            detailsJob?.cancel()
            detailsTotal = 0
        }
    }

    /**
     * Reads the first 96 KB of each Cloud Storage JPEG for its camera date, camera, place and embedded thumbnail.
     * Results land in the library in batches, so the timeline doesn't jump with every photo.
     */
    private fun startDetails() {
        detailsJob?.cancel()
        val current = index ?: return
        // About 96 KB per photo adds up; wait for Wi-Fi (the next open or refresh starts it again).
        if (!current.root.isGcs || !readPhotoDetails || !app.unmetered) return
        val musicFolder = prefs.musicFolder?.id
        detailsJob = viewModelScope.launch {
            val job = coroutineContext.job
            val todo = withContext(Dispatchers.Default) { Library.withoutCovers(current, musicFolder).items.filter(::needsDetails) }
            detailsTotal = todo.size
            detailsDone = 0
            if (todo.isEmpty()) return@launch
            val counter = AtomicInteger()
            val results = ConcurrentHashMap<String, Media>()
            val gate = Semaphore(4)
            val flusher = launch {
                while (true) {
                    // Each time the whole library is sorted and written again, so a big one updates less often.
                    delay(20_000 + todo.size * 5L)
                    flushDetails(current.root.id, results)
                }
            }
            try {
                withContext(Dispatchers.Default) {
                    todo.map { item ->
                        launch(Dispatchers.IO) {
                            gate.withPermit {
                                // A failed read is left for next time; a photo without EXIF is marked read.
                                val head = runCatching { if (app.unmetered) services.gcs.head(item) else null }.getOrNull() ?: return@withPermit
                                val details = PhotoExif.read(head)
                                details?.thumbnail?.let { GcsThumbs.store(app.imageLoader, item, it) }
                                results[item.id] = PhotoExif.apply(item, details)
                                detailsDone = counter.incrementAndGet()
                            }
                        }
                    }.joinAll()
                }
            } finally {
                flusher.cancel()
                withContext(NonCancellable) { flushDetails(current.root.id, results) }
                // Another folder's details may be on their way by now.
                if (detailsJob === job) detailsTotal = 0
            }
        }
    }

    private suspend fun flushDetails(rootId: String, results: ConcurrentHashMap<String, Media>) {
        if (results.isEmpty()) return
        val batch = HashMap(results)
        batch.keys.forEach { results.remove(it) }
        val shown = index?.takeIf { it.root.id == rootId }
        // Another folder is open by now: the details go to the saved library. Signing out has deleted that one.
        val current = shown ?: withContext(Dispatchers.IO) { services.indexStore.load(rootId) } ?: return
        val updated = current.copy(items = current.items.map { batch[it.id] ?: it })
        if (shown != null) applyIndex(updated)
        withContext(Dispatchers.IO) { services.indexStore.save(updated) }
    }

    /** The library's copy of a photo. The viewer keeps the list it was opened with, and the library may know more by now. */
    fun newest(item: Media) = index?.items?.firstOrNull { it.id == item.id } ?: item

    /** The photo with its EXIF details, read now if the background pass hasn't reached it (Info sheet). */
    suspend fun details(item: Media): Media {
        if (!needsDetails(item)) return item
        newest(item).let { if (!needsDetails(it)) return it }
        val head = runCatching { services.gcs.head(item) }.getOrNull() ?: return item
        val details = withContext(Dispatchers.Default) { PhotoExif.read(head) }
        val updated = PhotoExif.apply(item, details)
        index?.takeIf { i -> i.items.any { it.id == item.id } }?.let { i ->
            val next = i.copy(items = i.items.map { if (it.id == item.id) updated else it })
            applyIndex(next)
            withContext(Dispatchers.IO) { services.indexStore.save(next) }
        }
        return updated
    }

    fun rememberProject(project: String) {
        gcsProject = project
        prefs.gcsProject = project
    }

    fun changeIncludeSubfolders(on: Boolean) {
        includeSubfolders = on
        prefs.includeSubfolders = on
        refresh()
    }

    /**
     * Takes a Drive folder or Cloud Storage path off the recent list and deletes its cached library. The open folder
     * keeps its cache; it only leaves the list.
     */
    fun forgetFolder(ref: FolderRef) {
        recentFolders = recentFolders.filter { it.id != ref.id }
        prefs.recentFolders = recentFolders
        if (ref.id != folder?.id) viewModelScope.launch(Dispatchers.IO) { services.indexStore.delete(ref.id) }
    }

    private fun applyIndex(value: LibraryIndex) {
        index = value
        derive()
    }

    private fun resetLibrary() {
        scanJob?.cancel()
        detailsJob?.cancel()
        detailsTotal = 0
        folder = null
        prefs.folder = null
        recentFolders = emptyList()
        prefs.recentFolders = recentFolders
        index = null
        checkedAt = 0L
        scanError = null
        derive()
    }

    private fun derive() {
        deriveJob?.cancel()
        val current = index
        if (current == null) {
            all = emptyList(); timeline = emptyList(); albums = emptyList(); memories = emptyList()
            corpus = null; suggestions = SearchSuggestions(); searchResults = emptyList()
            EntryCache.start(emptyList(), false, emptyList())
            return
        }
        derivedOn = LocalDate.now()
        val hidden = archived
        val musicFolder = prefs.musicFolder?.id
        coversOf = musicFolder
        val kept = favorites
        deriveJob = viewModelScope.launch {
            // Published together, so the grid's first frame already has its "On this day" row.
            val photos = withContext(Dispatchers.Default) { Library.withoutCovers(current, musicFolder, kept) }
            val sorted = withContext(Dispatchers.Default) { Library.newestFirst(photos.items) }
            val visible = withContext(Dispatchers.Default) { sorted.filter { it.id !in hidden } }
            val newAlbums = withContext(Dispatchers.Default) { Library.albums(photos, hidden) }
            val newMemories = withContext(Dispatchers.Default) { Library.onThisDay(visible) }
            val byMonth = GridLevels.byMonth(gridLevel)
            EntryCache.start(visible, byMonth, withContext(Dispatchers.Default) { Library.gridEntries(visible, byMonth) })
            all = sorted
            timeline = visible
            albums = newAlbums
            memories = newMemories
            suggestions = withContext(Dispatchers.Default) { suggest(visible, newAlbums) }
            corpus = null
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
        if (item.isGcs) return item.folderId?.trimEnd('/').orEmpty()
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
            driveHits = null
            return
        }
        val root = folder
        searchJob = viewModelScope.launch {
            delay(200)
            val library = index
            val items = all
            val texts = corpus ?: withContext(Dispatchers.Default) {
                library?.let { items.map { item -> item to Library.searchText(item, it) } }.orEmpty()
            }.also { corpus = it }
            val local = withContext(Dispatchers.Default) { Library.search(texts, text, favorites) }
            searchResults = local
            val words = text.trim()
            // Drive's full-text search needs a sign-in; a shared link only has the local search.
            if (demo || linkMode || root == null || words.length < 3) return@launch
            searchingDrive = true
            try {
                // While a folder is being read, each part found searches again; Google is asked once.
                val asked = "${root.id} $words"
                val ids = driveHits?.takeIf { it.first == asked }?.second ?: run {
                    delay(400)
                    sourceOf(root).contentSearch(words, root).also { driveHits = asked to it }
                }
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
                file.outputStream().use { out -> copyOriginal(item, out) { progress(before + it) } }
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
                message = if (items.size == 1) "Saved to ${if (items[0].isVideo) "Movies" else "Pictures"}/DriveViewer"
                else "Saved ${items.size} items to Pictures/DriveViewer"
            }
        }
    }

    /** The original file: from the phone when the viewer already has it, else downloaded. */
    @OptIn(ExperimentalCoilApi::class)
    private suspend fun copyOriginal(item: Media, out: OutputStream, onBytes: (Long) -> Unit) {
        app.imageLoader.diskCache?.openSnapshot(MediaImages.originalKey(item))?.use { kept ->
            val file = kept.data.toFile()
            if (file.length() == item.size) {
                file.inputStream().use { it.copyTo(out) }
                return
            }
        }
        sourceOf(item).download(item, out, onBytes)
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
                message = e.readable("Couldn't download the file.")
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
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/DriveViewer")
            put(MediaStore.MediaColumns.DATE_TAKEN, item.takenAt)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (item.isVideo) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
        val uri = runCatching { resolver.insert(collection, values(if (item.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES)) }.getOrNull()
            // Formats the gallery collections refuse (some RAW files) go to Downloads instead.
            ?: resolver.insert(MediaStore.Downloads.getContentUri(volume), values(Environment.DIRECTORY_DOWNLOADS))
            ?: throw IOException("Couldn't create a file on this phone.")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Couldn't write to this phone.")).use { copyOriginal(item, it, onBytes) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun safeName(name: String) = name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "photo" }

    private companion object {
        const val PUBLISH_MS = 1_500L
    }
}
