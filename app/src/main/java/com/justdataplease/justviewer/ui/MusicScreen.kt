@file:OptIn(ExperimentalMaterial3Api::class)

package com.justdataplease.justviewer.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.justdataplease.justviewer.AppViewModel
import com.justdataplease.justviewer.MusicPlace
import com.justdataplease.justviewer.Route
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.music.MusicLibrary
import com.justdataplease.justviewer.music.MusicState
import com.justdataplease.justviewer.music.Song
import com.justdataplease.justviewer.music.readEmbeddedCover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat

@Composable
fun MusicScreen(vm: AppViewModel) {
    val music = vm.music
    val root = music.root
    val library = music.library
    val place = vm.musicPlace(root?.id)
    val device = rememberDevicePicker(vm)
    var choose by remember { mutableStateOf(false) }
    BackHandler(enabled = root != null && vm.musicTab != 0) { vm.openMusicTab(0) }
    MusicScaffold(vm, topBar = {
        Column {
            SectionHeader(
                vm, root, "Music", musicSummary(music), music.recent,
                onOpen = vm::openMusicFolder, onForget = music::forgetFolder, onChoose = { choose = true },
            )
            if (root != null) SectionTabs(listOf("Folders", "Albums", "Search"), vm.musicTab, vm::openMusicTab)
        }
    }) {
        when {
            root == null -> Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text("Choose a music folder", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text("Its subfolders become albums. Play all and Shuffle include them.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                music.error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.height(22.dp))
                MusicSources(vm, device)
            }
            library == null && music.error != null -> EmptyState(
                Icons.Outlined.CloudOff, "Couldn't open this folder", music.error.orEmpty(),
                musicRetry(vm), "Choose another folder" to { choose = true },
            )
            library == null -> EmptyState(
                Icons.Outlined.LibraryMusic, "Reading “${root.name}”", "Tracks appear once the folder has been read.",
                null, "Choose another folder" to { choose = true },
            )
            library.playlist(library.root.id).isEmpty() -> EmptyState(
                Icons.Outlined.LibraryMusic, "No music here", "“${root.name}” and its subfolders hold no tracks.",
                "Choose another folder" to { choose = true }, null,
            )
            vm.musicTab == 0 -> Refreshable(music.scanning, music::refresh) { FolderTracks(vm, library, library.root.id, place.list) }
            vm.musicTab == 1 -> Refreshable(music.scanning, music::refresh) { Albums(vm, library, place.albums) }
            else -> Search(vm, library, place)
        }
    }
    if (choose) MusicFolderSheet(vm, device) { choose = false }
}

/** One folder of the music, with the folders and tracks in it. */
@Composable
fun MusicFolderScreen(vm: AppViewModel, route: Route.MusicFolder) {
    val music = vm.music
    val library = music.library
    val folder = library?.index?.folders?.get(route.id)
    // Gone after a check: nothing to show here any more.
    LaunchedEffect(library, folder) { if (library != null && folder == null) vm.toTop() }
    MusicScaffold(vm, topBar = {
        TopAppBar(
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            title = {
                Column {
                    Text(folder?.name.orEmpty(), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(countLabel(library?.playlist(route.id)?.size ?: 0),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }) {
        if (library != null && folder != null) {
            val path = remember(library, route.id) { library.path(route.id) }
            Breadcrumbs(path) { if (it < path.lastIndex) vm.musicUp(path[it].id) }
            Refreshable(music.scanning, music::refresh) { FolderTracks(vm, library, route.id, route.list) }
        }
    }
}

/** What both have: how the check goes above the list and the small player below it. */
@Composable
private fun MusicScaffold(vm: AppViewModel, topBar: @Composable () -> Unit, content: @Composable () -> Unit) {
    val music = vm.music
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { music.load() }
    Scaffold(
        topBar = topBar,
        bottomBar = { music.playback.current?.let { MiniPlayer(music, it) { vm.push(Route.NowPlaying) } } },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val error = music.error
            when {
                music.scanning && music.library == null -> ProgressLine(
                    null, if (music.found > 0) "${countLabel(music.found)} found so far" else "Looking through the folder and its subfolders",
                )
                music.scanning -> LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = ColorSchemeAccent)
                error != null && music.library != null -> musicRetry(vm).let { (label, retry) -> Banner(error, label, retry) }
            }
            content()
        }
    }
}

private fun musicRetry(vm: AppViewModel): Pair<String, () -> Unit> =
    if (vm.music.root?.isDevice == false && vm.signInExpired) "Reconnect" to vm::reconnect else "Try again" to vm.music::refresh

private fun musicSummary(music: MusicState): String {
    val library = music.library
    return when {
        music.root == null -> "No folder yet"
        library == null -> if (music.scanning) "Reading the folder…" else "Not read yet"
        music.scanning -> "Checking for new music…"
        else -> countLabel(library.playlist(library.root.id).size)
    }
}

/** Android's own folder picker, for music on the phone. */
@Composable
internal fun rememberDevicePicker(vm: AppViewModel): () -> Unit {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.music.device(uri)?.let(vm::openMusicFolder)
    }
    return { picker.launch(null) }
}

/** [device] comes from outside the sheet: the picker's answer arrives when the sheet is gone. */
@Composable
internal fun MusicFolderSheet(vm: AppViewModel, device: () -> Unit, close: () -> Unit) {
    var forget by remember { mutableStateOf(false) }
    if (forget) AlertDialog(
        onDismissRequest = close,
        title = { Text("Forget all music folders?") },
        text = { Text("Playback will stop. The saved music lists, tags, covers and cached audio will be removed from this phone. Your files stay where they are.") },
        confirmButton = { TextButton(onClick = { close(); vm.forgetMusic() }) { Text("Forget") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    ) else ModalBottomSheet(onDismissRequest = close) {
        Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
            Text("Choose a music folder", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(14.dp))
            MusicSources(vm, device, close)
            if (vm.music.root != null) TextButton(onClick = { forget = true }) { Text("Forget all folders and clear the music cache") }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun MusicSources(vm: AppViewModel, device: () -> Unit, close: () -> Unit = {}) {
    @Composable fun Choice(icon: ImageVector, label: String, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable { close(); onClick() }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = ColorSchemeAccent)
            Spacer(Modifier.width(16.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
    Surface(shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            Choice(Icons.Outlined.PhoneAndroid, "This device", device)
            if (!vm.demo) {
                Choice(Icons.Outlined.Folder, "Google Drive") { vm.push(Route.Picker(firstRun = false, music = true)) }
                Choice(Icons.Outlined.Cloud, "Cloud Storage") { vm.push(Route.Picker(firstRun = false, cloudStorage = true, music = true)) }
            }
            Choice(Icons.Outlined.Link, "Shared link") { vm.push(Route.SharedLink(music = true)) }
        }
    }
    Spacer(Modifier.height(16.dp))
    Text("The app remembers your folders and tags, and caches up to 512 MB of streamed audio. Your files stay read-only.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The subfolders and tracks right in folder [id]. Play all and Shuffle go through everything below it. */
@Composable
private fun FolderTracks(vm: AppViewModel, library: MusicLibrary, id: String, state: LazyListState) {
    val tracks = library.tracks(id)
    val all = library.playlist(id)
    if (all.isEmpty() && library.folders(id).isEmpty()) {
        EmptyState(Icons.Outlined.LibraryMusic, "No music here", "This folder holds no tracks.", null, null)
        return
    }
    TrackList(vm, tracks, all, "${countLabel(tracks.size)} in this folder", state) {
        items(library.folders(id), key = { "folder:${it.id}" }) { child ->
            val subfolders = library.folders(child.id).size
            val direct = library.tracks(child.id).size
            val subtitle = listOfNotNull(
                if (subfolders > 0) "$subfolders folder${if (subfolders == 1) "" else "s"}" else null,
                if (direct > 0) countLabel(direct) else null,
            ).joinToString(" · ").ifEmpty { "No tracks" }
            FolderRow(FolderRef(child.id, child.name), Icons.Outlined.Folder, subtitle) { vm.push(Route.MusicFolder(child.id)) }
            HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** [queue] is what Play all plays: the [tracks] in the list, or more. */
@Composable
private fun TrackList(
    vm: AppViewModel, tracks: List<Song>, queue: List<Song>, label: String, state: LazyListState, folders: LazyListScope.() -> Unit = {},
) {
    val music = vm.music
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 16.dp)) {
        if (queue.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { music.playback.play(queue) }, shape = ControlShape, modifier = Modifier.weight(1f).height(48.dp)) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Play all")
                }
                FilledTonalButton(onClick = { music.playback.play(queue.shuffled()) }, shape = ControlShape,
                    modifier = Modifier.weight(1f).height(48.dp)) {
                    Icon(Icons.Filled.Shuffle, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Shuffle")
                }
            }
        }
        folders()
        if (tracks.isNotEmpty()) item {
            Text(label, Modifier.padding(start = 18.dp, top = 14.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
        }
        itemsIndexed(tracks, key = { _, song -> song.file.key }) { i, song ->
            ReadDetails(music, song)
            SongRow(music, song) {
                music.playback.play(tracks, i)
                vm.push(Route.NowPlaying)
            }
        }
    }
}

/** Tags and embedded cover of a track that is on screen. */
@Composable
private fun ReadDetails(music: MusicState, song: Song) =
    LaunchedEffect(music.library, song.file.key, music.details) { music.readDetails(song) }

@Composable
private fun Albums(vm: AppViewModel, library: MusicLibrary, state: LazyGridState) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        state = state,
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(library.albums, key = { it.id }) { album ->
            val tracks = library.tracks(album.id)
            val song = tracks.first()
            val path = remember(library, album.id) { library.path(album.id).drop(1).dropLast(1).joinToString(" / ") { it.name } }
            // Only for the picture in the track itself; the card shows nothing else of its tags.
            if (song.cover == null) ReadDetails(vm.music, song)
            AlbumCard(
                album.name, listOfNotNull(countLabel(tracks.size), path.ifEmpty { null }).joinToString(" · "),
                // The music folder itself is the Folders tab.
                onClick = { if (album.id == library.root.id) vm.openMusicTab(0) else vm.push(Route.MusicFolder(album.id)) },
            ) { Cover(vm.music, song, it) }
        }
    }
}

@Composable
private fun Search(vm: AppViewModel, library: MusicLibrary, place: MusicPlace) {
    val music = vm.music
    Column(Modifier.fillMaxSize()) {
        SearchField(place.query, place::search, "Search your music")
        if (place.query.isBlank()) {
            val artists = remember(library, music.tags.size) {
                music.tags.values.mapNotNull { it.artist }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(16).map { it.key }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (artists.isNotEmpty()) SuggestionGroup("Artists", artists.map { it to it }, place::search)
                val folders = library.folders(library.root.id).take(16)
                if (folders.isNotEmpty()) SuggestionGroup("Folders", folders.map { it.name to it.name }, place::search)
                Spacer(Modifier.height(12.dp))
            }
            return@Column
        }
        val found = remember(library, place.query, music.tags.size) { library.search(place.query, music.tags) }
        if (found.isEmpty()) EmptyState(Icons.Outlined.Search, "No matches", "Try a track, an artist, an album or a folder.", null, null)
        else TrackList(vm, found, found, "${countLabel(found.size)} found", place.results)
    }
}

private fun countLabel(n: Int) = if (n == 1) "1 track" else "${NumberFormat.getIntegerInstance().format(n)} tracks"

@Composable
internal fun SongRow(music: MusicState, song: Song, onClick: () -> Unit) {
    val active = music.playback.current?.file?.key == song.file.key
    val tags = music.tags[song.file.key]
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(music, song, Modifier.size(50.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(tags?.title ?: song.file.stem, style = MaterialTheme.typography.titleSmall,
                color = if (active) ColorSchemeAccent else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.subtitle(music), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(6.dp))
        if (active) Icon(Icons.Filled.GraphicEq, "Current track", Modifier.size(20.dp), tint = ColorSchemeAccent)
        else if (tags != null && tags.duration > 0) Text(formatDuration(tags.duration), style = MaterialTheme.typography.bodySmall)
    }
}

internal fun Song.subtitle(music: MusicState): String {
    val tags = music.tags[file.key]
    return listOfNotNull(tags?.artist, tags?.album).joinToString(" · ").ifBlank {
        music.library?.index?.folders?.get(file.folderId)?.name ?: file.name
    }
}

@Composable
internal fun Cover(music: MusicState, song: Song, modifier: Modifier) {
    val context = LocalContext.current
    val file = song.cover
    val live = if (music.playback.current?.file?.key == song.file.key) music.playback.embeddedArt else null
    val key = song.file.key
    val stored = file == null && live == null && music.tags[key]?.embeddedCover == true
    var cached by remember(key, stored) { mutableStateOf<ByteArray?>(null) }
    if (stored) LaunchedEffect(key) { cached = withContext(Dispatchers.IO) { music.playback.sources.readEmbeddedCover(key) } }
    val model = remember(file, live, cached, key) {
        if (file != null) ImageRequest.Builder(context).data(music.playback.sources.url(file))
            .memoryCacheKey(file.key).diskCacheKey(file.key).build()
        else (live ?: cached)?.let { ImageRequest.Builder(context).data(it).memoryCacheKey("music-art:$key").build() }
    }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.MusicNote, null, Modifier.fillMaxSize(0.42f), tint = ColorSchemeAccent)
        if (model != null) AsyncImage(model, null, imageLoader = music.playback.sources.images,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun MiniPlayer(music: MusicState, song: Song, expand: () -> Unit) {
    val player = music.playback
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, onClick = expand) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(music, song, Modifier.size(48.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(music.tags[song.file.key]?.title ?: song.file.stem, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when {
                    player.failed -> "Playback failed · Tap to retry"
                    player.buffering -> "Buffering…"
                    else -> song.subtitle(music)
                }, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = player::toggle) { PlayIcon(player.playing) }
            IconButton(onClick = player::next, enabled = player.canGoNext) {
                Icon(Icons.Filled.SkipNext, "Next")
            }
            IconButton(onClick = player::stop) { Icon(Icons.Filled.Stop, "Stop playback") }
        }
    }
}

@Composable
internal fun PlayIcon(playing: Boolean) {
    if (playing) Icon(Icons.Filled.Pause, "Pause") else Icon(Icons.Filled.PlayArrow, "Play")
}
