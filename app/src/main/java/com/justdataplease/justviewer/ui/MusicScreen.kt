@file:OptIn(ExperimentalMaterial3Api::class)

package com.justdataplease.justviewer.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.justdataplease.justviewer.Route
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.music.MusicLibrary
import com.justdataplease.justviewer.music.MusicState
import com.justdataplease.justviewer.music.Song
import com.justdataplease.justviewer.music.readEmbeddedCover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MusicScreen(vm: AppViewModel) {
    val music = vm.music
    val root = music.root
    val library = music.library
    var folderId by remember(root?.id) { mutableStateOf(root?.id) }
    val positions = remember(root?.id) { mutableMapOf<String, LazyListState>() }
    val folder = library?.index?.folders[folderId] ?: library?.index?.folders[root?.id]
    var choose by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var search by remember(folder?.id) { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) music.selectTree(uri)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { music.load() }
    fun back() {
        when {
            expanded -> expanded = false
            search != null -> search = null
            folder?.parentId != null -> folderId = folder.parentId
            else -> vm.back()
        }
    }
    BackHandler { back() }
    val song = music.playback.current
    if (expanded && song != null) {
        NowPlaying(music, song, vm.showLyrics) { expanded = false }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(folder?.name ?: root?.name ?: "Music", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (root != null) {
                            val source = when {
                                root.isGcs -> "Cloud Storage"
                                root.id.startsWith("content://") -> "On device"
                                else -> "Google Drive"
                            }
                            Text(source,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                actions = {
                    if (root != null) {
                        if (library != null) IconButton(onClick = { search = if (search == null) "" else null }) {
                            Icon(Icons.Outlined.Search, "Search music")
                        }
                        IconButton(onClick = music::refresh, enabled = !music.scanning) { Icon(Icons.Outlined.Refresh, "Refresh music") }
                        IconButton(onClick = { choose = true }) { Icon(Icons.Outlined.FolderOpen, "Change music folder") }
                    }
                },
            )
        },
        bottomBar = {
            if (song != null) Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Box(Modifier.navigationBarsPadding()) { MiniPlayer(music, song) { expanded = true } }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (music.scanning) {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = ColorSchemeAccent)
                Text(when {
                    music.found == 0 -> "Reading music folders…"
                    else -> "${music.found} tracks found"
                },
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
            }
            music.error?.let {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    if (root != null) {
                        if (!root.id.startsWith("content://") && vm.signInExpired) TextButton(onClick = vm::reconnect) { Text("Reconnect") }
                        else TextButton(onClick = music::refresh) { Text("Retry") }
                    }
                }
            }
            if (root == null) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Text("Choose a music folder", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(8.dp))
                    Text("Tap a folder to open it. Play all and Shuffle include its subfolders.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(22.dp))
                    MusicSources(vm, { picker.launch(null) }, {})
                }
            } else if (library != null && folder != null) {
                if (search != null) OutlinedTextField(
                    value = search.orEmpty(), onValueChange = { search = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    placeholder = { Text("Track, artist or album") },
                    trailingIcon = { IconButton(onClick = { search = null }) { Icon(Icons.Outlined.Close, "Close search") } },
                )
                if (folder.parentId != null && search == null) {
                    val path = remember(library, folder.id) { library.path(folder.id) }
                    Breadcrumbs(path) { folderId = path[it].id }
                }
                key(folder.id) {
                    val state = if (search.isNullOrBlank()) positions.getOrPut(folder.id) { LazyListState() }
                        else rememberLazyListState()
                    MusicFolder(music, library, folder.id, search.orEmpty().trim(), state,
                        onFolder = { search = null; folderId = it }, onChoose = { choose = true }, onPlaying = { expanded = true })
                }
            }
        }
    }
    if (choose) ModalBottomSheet(onDismissRequest = { choose = false }) {
        Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
            Text("Change music folder", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(14.dp))
            MusicSources(vm, { picker.launch(null) }, { choose = false })
            if (root != null && !root.id.startsWith("content://")) {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Read cloud tags", style = MaterialTheme.typography.titleSmall)
                        Text("Read details for visible tracks on unmetered connections. Tags are also saved during playback.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = music.details, onCheckedChange = music::changeDetails)
                }
            }
            // Also in Settings, which people who only play music never see.
            LyricsSwitch(vm)
            TextButton(onClick = { choose = false; forget = true }) { Text("Forget folder and clear music cache") }
            Spacer(Modifier.height(12.dp))
        }
    }
    if (forget) AlertDialog(
        onDismissRequest = { forget = false },
        title = { Text("Forget music folder?") },
        text = { Text("Playback will stop. The saved music list, tags and cached audio will be removed from this phone. Your files stay where they are.") },
        confirmButton = { TextButton(onClick = { forget = false; music.forget() }) { Text("Forget") } },
        dismissButton = { TextButton(onClick = { forget = false }) { Text("Cancel") } },
    )
}

@Composable
private fun MusicSources(vm: AppViewModel, local: () -> Unit, close: () -> Unit) {
    @Composable fun Choice(icon: ImageVector, label: String, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable { close(); onClick() }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = ColorSchemeAccent)
            Spacer(Modifier.width(16.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
    Surface(shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            Choice(Icons.Outlined.PhoneAndroid, "This device", local)
            if (!vm.demo) {
                Choice(Icons.Outlined.Folder, "Google Drive") { vm.push(Route.Picker(firstRun = false, music = true)) }
                Choice(Icons.Outlined.Cloud, "Cloud Storage") { vm.push(Route.Picker(firstRun = false, cloudStorage = true, music = true)) }
            }
            Choice(Icons.Outlined.Link, "Shared link") { vm.push(Route.SharedLink) }
        }
    }
    Spacer(Modifier.height(16.dp))
    Text("The app remembers your folder and tags. It reads cloud tags on unmetered connections and caches up to 512 MB of streamed audio. Your files stay read-only.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MusicFolder(
    music: MusicState, library: MusicLibrary, id: String, query: String, state: LazyListState,
    onFolder: (String) -> Unit, onChoose: () -> Unit, onPlaying: () -> Unit,
) {
    val all = library.playlist(id)
    val tracks = if (query.isBlank()) library.tracks(id) else all.filter {
        val tags = music.tags[it.file.key]
        listOfNotNull(it.file.name, tags?.title, tags?.artist, tags?.album).any { value -> value.contains(query, true) }
    }
    val queue = if (query.isBlank()) all else tracks
    val folders = if (query.isBlank()) library.folders(id) else emptyList()
    if (tracks.isEmpty() && folders.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.LibraryMusic, null, Modifier.size(56.dp), tint = ColorSchemeAccent)
            Text(if (query.isBlank()) "No music here" else "No matching tracks", style = MaterialTheme.typography.titleMedium)
            if (query.isBlank() && id == library.root.id) TextButton(onClick = onChoose) { Text("Choose another folder") }
        }
        return
    }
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
            if (queue.size > tracks.size) Text(
                "${countLabel(queue.size)} including subfolders", Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(folders, key = { "folder:${it.id}" }) { child ->
            val subfolders = library.folders(child.id).size
            val direct = library.tracks(child.id).size
            val subtitle = listOfNotNull(
                if (subfolders > 0) "$subfolders folder${if (subfolders == 1) "" else "s"}" else null,
                if (direct > 0) countLabel(direct) else null,
            ).joinToString(" · ").ifEmpty { "No tracks" }
            FolderRow(FolderRef(child.id, child.name), Icons.Outlined.Folder, subtitle) { onFolder(child.id) }
            HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (tracks.isNotEmpty()) item {
            Text(countLabel(tracks.size) + if (query.isBlank()) " in this folder" else " found",
                Modifier.padding(start = 18.dp, top = 14.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
        }
        itemsIndexed(tracks, key = { _, song -> song.file.key }) { i, song ->
            LaunchedEffect(library, song.file.key, music.details) { music.readDetails(song) }
            SongRow(music, song) {
                music.playback.play(tracks, i)
                onPlaying()
            }
        }
    }
}

private fun countLabel(n: Int) = if (n == 1) "1 track" else "$n tracks"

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
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
