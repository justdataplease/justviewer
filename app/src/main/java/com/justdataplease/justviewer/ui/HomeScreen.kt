@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.justdataplease.justviewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.justdataplease.justviewer.AlbumKey
import com.justdataplease.justviewer.AppViewModel
import com.justdataplease.justviewer.MediaImages
import com.justdataplease.justviewer.Route
import com.justdataplease.justviewer.data.Album
import com.justdataplease.justviewer.data.Media
import java.text.NumberFormat

@Composable
fun HomeScreen(vm: AppViewModel) {
    var selection by remember { mutableStateOf(emptySet<String>()) }
    val tabItems = when (vm.tab) {
        0 -> vm.timeline
        2 -> vm.searchResults
        else -> emptyList()
    }
    LaunchedEffect(vm.tab) { selection = emptySet() }
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptySet() }
    BackHandler(enabled = selection.isEmpty() && vm.tab != 0) { vm.openTab(0) }

    Scaffold(
        topBar = {
            Column {
                if (selection.isNotEmpty()) SelectionBar(vm, tabItems, selection, inArchive = false) { selection = it }
                else HomeTopBar(vm)
                PrimaryTabRow(
                    selectedTabIndex = vm.tab,
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = ColorSchemeAccent,
                    indicator = {
                        TabRowDefaults.PrimaryIndicator(
                            Modifier.tabIndicatorOffset(vm.tab, matchContentSize = true), width = Dp.Unspecified, color = ColorSchemeAccent,
                        )
                    },
                    divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) },
                ) {
                    listOf("Photos", "Albums", "Search").forEachIndexed { i, label ->
                        Tab(
                            selected = vm.tab == i, onClick = { vm.openTab(i) }, text = { Text(label) },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            StatusBanner(vm)
            when (vm.tab) {
                0 -> PhotosTab(vm, selection) { selection = it }
                1 -> AlbumsTab(vm)
                else -> SearchTab(vm, selection) { selection = it }
            }
        }
    }
}

private enum class Section(val music: Boolean, val filled: ImageVector, val outlined: ImageVector) {
    Images(false, Icons.Filled.PhotoLibrary, Icons.Outlined.PhotoLibrary),
    Music(true, Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic);

    fun tap(vm: AppViewModel) = if (vm.musicOpen == music) vm.toTop() else vm.openSection(music)
}

/** The two sections; always there, whichever is open. */
@Composable
fun SectionBar(vm: AppViewModel) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Section.entries.forEach {
            val open = vm.musicOpen == it.music
            NavigationBarItem(
                selected = open, onClick = { it.tap(vm) }, label = { Text(it.name) },
                icon = { Icon(if (open) it.filled else it.outlined, null) },
                colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
            )
        }
    }
}

/** [SectionBar] for a low screen: at the side, so it doesn't take a third of the height. */
@Composable
fun SectionRail(vm: AppViewModel) {
    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Section.entries.forEach {
            val open = vm.musicOpen == it.music
            NavigationRailItem(
                selected = open, onClick = { it.tap(vm) }, label = { Text(it.name) },
                icon = { Icon(if (open) it.filled else it.outlined, null) },
                colors = NavigationRailItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
            )
        }
    }
}

@Composable
private fun HomeTopBar(vm: AppViewModel) {
    var menu by remember { mutableStateOf(false) }
    val folder = vm.folder
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandTile(32.dp)
                Spacer(Modifier.width(12.dp))
                Box {
                    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable { menu = true }.padding(horizontal = 4.dp, vertical = 2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(folder?.name ?: "DriveViewer", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Icon(Icons.Outlined.ArrowDropDown, "Switch folder")
                        }
                        Text(librarySummary(vm), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        vm.recentFolders.forEach { f ->
                            DropdownMenuItem(
                                text = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(if (f.isGcs) Icons.Outlined.Cloud else Icons.Outlined.Folder, null) },
                                trailingIcon = {
                                    IconButton(onClick = { vm.forgetFolder(f) }, modifier = Modifier.size(40.dp)) {
                                        Icon(Icons.Outlined.Close, "Remove “${f.name}” from recent", Modifier.size(20.dp))
                                    }
                                },
                                onClick = { menu = false; if (f.id != folder?.id) vm.openFolder(f) },
                            )
                        }
                        if (vm.recentFolders.isNotEmpty()) HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Choose another folder…") },
                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                            onClick = { menu = false; vm.chooseFolder() },
                        )
                    }
                }
            }
        },
        actions = {
            IconButton(onClick = { vm.push(Route.Settings) }) { Avatar(vm) }
        },
    )
}

@Composable
fun Avatar(vm: AppViewModel, size: androidx.compose.ui.unit.Dp = 32.dp) {
    val user = vm.user
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Text(
            (user?.name?.firstOrNull() ?: user?.email?.firstOrNull() ?: 'J').uppercase(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        user?.photoUrl?.let { AsyncImage(it, "Account and settings", contentScale = ContentScale.Crop, modifier = Modifier.size(size)) }
    }
}

private fun librarySummary(vm: AppViewModel): String {
    val nf = NumberFormat.getIntegerInstance()
    return when {
        vm.reading -> "Reading the folder…"
        vm.scanning -> "Checking for new photos…"
        vm.index == null -> if (vm.folder?.isGcs == true) "Cloud Storage" else "Google Drive"
        else -> {
            val videos = vm.timeline.count { it.isVideo }
            val photos = vm.timeline.size - videos
            listOfNotNull(
                if (photos > 0 || videos == 0) "${nf.format(photos)} photo${if (photos == 1) "" else "s"}" else null,
                if (videos > 0) "${nf.format(videos)} video${if (videos == 1) "" else "s"}" else null,
            ).joinToString(" · ")
        }
    }
}

@Composable
private fun StatusBanner(vm: AppViewModel) {
    when {
        vm.needsReconnect -> Banner(
            "Reconnect your Google account to see new photos.", "Reconnect", vm::reconnect,
            MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer,
        )
        vm.scanError != null && vm.index != null -> Banner(
            vm.scanError.orEmpty(), "Retry", vm::refresh,
            MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer,
        )
        vm.reading -> ProgressLine(
            null,
            if (vm.scanFound > 0) "${NumberFormat.getIntegerInstance().format(vm.scanFound)} photos and videos found so far"
            else if (vm.includeSubfolders) "Looking through the folder and its subfolders" else "Looking through the folder",
        )
        vm.scanning && vm.index != null -> LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = ColorSchemeAccent)
        vm.detailsTotal > 0 -> ProgressLine(
            { vm.detailsDone.toFloat() / vm.detailsTotal },
            "Reading photo dates and details · ${vm.detailsDone} of ${vm.detailsTotal}",
        )
    }
}

/** A thin bar with a line of text under it; without [progress] the bar runs without an end. */
@Composable
private fun ProgressLine(progress: (() -> Float)?, text: String) {
    Column(Modifier.fillMaxWidth()) {
        val bar = Modifier.fillMaxWidth().height(2.dp)
        if (progress == null) LinearProgressIndicator(bar, color = ColorSchemeAccent)
        else LinearProgressIndicator(progress = progress, modifier = bar, color = ColorSchemeAccent)
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun Banner(text: String, action: String, onAction: () -> Unit, container: androidx.compose.ui.graphics.Color, content: androidx.compose.ui.graphics.Color) {
    Surface(color = container, contentColor = content, shape = ControlShape, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onAction) { Text(action, color = content) }
        }
    }
}

@Composable
private fun PhotosTab(vm: AppViewModel, selection: Set<String>, onSelection: (Set<String>) -> Unit) {
    val index = vm.index
    val items = vm.timeline
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(vm.scanning) { if (!vm.scanning) pulled = false }
    when {
        index == null && vm.scanError != null -> EmptyState(
            Icons.Outlined.CloudOff, "Couldn't open this folder", vm.scanError.orEmpty(),
            "Try again" to vm::refresh, "Choose another folder" to { vm.chooseFolder(cloudStorage = false) },
        )
        // The bar above shows the read going on; photos fill the grid as they're found.
        vm.reading && items.isEmpty() -> EmptyState(
            Icons.Outlined.PhotoLibrary, "Reading “${vm.folder?.name.orEmpty()}”", "Photos appear here as they're found.",
            null, "Choose another folder" to { vm.chooseFolder() },
        )
        index == null -> LoadingState("Reading “${vm.folder?.name.orEmpty()}”", if (vm.scanFound > 0) "${NumberFormat.getIntegerInstance().format(vm.scanFound)} photos and videos so far" else "Looking through the folder and its subfolders")
        items.isEmpty() -> EmptyState(
            Icons.Outlined.PhotoLibrary, "No photos or videos here",
            if (vm.includeSubfolders) "“${index.root.name}” and its subfolders hold no photos or videos." else "“${index.root.name}” holds no photos or videos. Subfolders are switched off in Settings.",
            "Choose another folder" to { vm.chooseFolder(cloudStorage = false) }, null,
        )
        else -> PullToRefreshBox(isRefreshing = pulled && vm.scanning, onRefresh = { pulled = true; vm.refresh() }, modifier = Modifier.fillMaxSize()) {
            PhotoGrid(
                items = items,
                level = vm.gridLevel,
                onZoom = vm::zoomGrid,
                selection = selection,
                onSelection = onSelection,
                favorites = vm.favorites,
                onOpen = { vm.openViewer(items, it) },
                state = vm.photosGrid,
                top = if (vm.memories.isNotEmpty()) ({
                    MemoriesRow(vm.memories) { m -> vm.openViewer(m.items, 0, slideshow = true) }
                }) else null,
                revealId = vm.revealId,
                onRevealed = { vm.revealId = null },
            )
        }
    }
}

@Composable
private fun AlbumsTab(vm: AppViewModel) {
    val context = LocalContext.current
    if (vm.index == null) {
        EmptyState(
            Icons.Outlined.PhotoAlbum, "No albums yet",
            if (vm.reading) "Albums appear as the folder is read." else vm.scanError ?: "Albums appear once the folder has been read.",
            null, null,
        )
        return
    }
    val smart = listOf(
        Triple(AlbumKey.Favorites, Icons.Outlined.FavoriteBorder, vm.favorites.size),
        Triple(AlbumKey.Videos, Icons.Outlined.VideoLibrary, -1),
        Triple(AlbumKey.Screenshots, Icons.Outlined.Screenshot, -1),
        Triple(AlbumKey.Archive, Icons.Outlined.Archive, vm.archived.size),
    )
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        state = vm.albumsGrid,
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                smart.forEach { (key, icon, _) ->
                    Surface(
                        onClick = { vm.push(Route.AlbumView(key)) },
                        shape = ControlShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(Modifier.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(icon, null, tint = ColorSchemeAccent)
                            Spacer(Modifier.height(4.dp))
                            Text(key.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                if (vm.albums.isEmpty()) "Subfolders with photos appear here as albums." else "Albums",
                style = if (vm.albums.isEmpty()) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                color = if (vm.albums.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp, start = 2.dp),
            )
        }
        items(vm.albums, key = { it.folderId }) { album -> AlbumCard(album, context) { vm.push(Route.AlbumView(AlbumKey.Folder(album.folderId, album.title))) } }
    }
}

@Composable
private fun AlbumCard(album: Album, context: android.content.Context, onClick: () -> Unit) {
    val request = remember(album.cover) { MediaImages.thumb(context, album.cover, 512) }
    Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick)) {
        AsyncImage(
            request, album.title, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Text(album.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 2.dp))
        Text(
            listOfNotNull("${NumberFormat.getIntegerInstance().format(album.count)} item${if (album.count == 1) "" else "s"}", album.path.ifEmpty { null }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun SearchTab(vm: AppViewModel, selection: Set<String>, onSelection: (Set<String>) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TextField(
            value = vm.query,
            onValueChange = vm::search,
            placeholder = { Text("Search your photos", maxLines = 1) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = { if (vm.query.isNotEmpty()) IconButton(onClick = { vm.search("") }) { Icon(Icons.Outlined.Close, "Clear") } },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search(vm.query) }),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )
        if (vm.searchingDrive) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = ColorSchemeAccent)
        when {
            vm.query.isBlank() -> Suggestions(vm)
            vm.searchResults.isEmpty() && !vm.searchingDrive -> EmptyState(
                Icons.Outlined.Search, "No matches", "Try a file name, a folder, a camera, a month or a year.", null, null,
            )
            else -> {
                Text(
                    "${NumberFormat.getIntegerInstance().format(vm.searchResults.size)} result${if (vm.searchResults.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
                PhotoGrid(
                    items = vm.searchResults,
                    level = vm.gridLevel,
                    onZoom = vm::zoomGrid,
                    selection = selection,
                    onSelection = onSelection,
                    favorites = vm.favorites,
                    onOpen = { vm.openViewer(vm.searchResults, it) },
                    state = vm.searchGrid,
                    revealId = vm.revealId,
                    onRevealed = { vm.revealId = null },
                )
            }
        }
    }
}

@Composable
private fun Suggestions(vm: AppViewModel) {
    val s = vm.suggestions
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        val kinds = listOfNotNull(
            "Favorites" to "favorites",
            if (s.hasVideos) "Videos" to "videos" else null,
            if (s.hasScreenshots) "Screenshots" to "screenshots" else null,
            if (s.hasLocations) "With location" to "location" else null,
        )
        SuggestionGroup("Types", kinds) { vm.search(it) }
        if (s.years.isNotEmpty()) SuggestionGroup("Years", s.years.map { (year, count) -> "$year · ${NumberFormat.getIntegerInstance().format(count)}" to year.toString() }) { vm.search(it) }
        if (s.cameras.isNotEmpty()) SuggestionGroup("Cameras", s.cameras.map { it to it }) { vm.search(it) }
        if (s.albums.isNotEmpty()) SuggestionGroup("Albums", s.albums.map { it to it }) { vm.search(it) }
        Spacer(Modifier.height(12.dp))
        if (!vm.demo && !vm.linkMode && vm.folder?.isGcs == false) Text(
            "Search also asks Google Drive, which finds words inside photos and descriptions.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SuggestionGroup(title: String, chips: List<Pair<String, String>>, onPick: (String) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { (label, query) -> AssistChip(onClick = { onPick(query) }, label = { Text(label) }) }
    }
}

/** One album: a folder or a smart album such as Favorites. */
@Composable
fun AlbumScreen(vm: AppViewModel, route: Route.AlbumView) {
    val key = route.album
    val items = remember(key, vm.all, vm.timeline, vm.favorites, vm.archived) { vm.albumItems(key) }
    var selection by remember { mutableStateOf(emptySet<String>()) }
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptySet() }
    Scaffold(
        topBar = {
            if (selection.isNotEmpty()) SelectionBar(vm, items, selection, inArchive = key == AlbumKey.Archive) { selection = it }
            else TopAppBar(
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text(key.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${NumberFormat.getIntegerInstance().format(items.size)} item${if (items.size == 1) "" else "s"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (items.isNotEmpty()) IconButton(onClick = { vm.openViewer(items, 0, slideshow = true) }) { Icon(Icons.Outlined.Slideshow, "Slideshow") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (items.isEmpty()) {
                val (title, body) = when (key) {
                    AlbumKey.Favorites -> "No favorites yet" to "Tap the heart on a photo to keep it here. Favorites stay on this phone; your files aren't changed."
                    AlbumKey.Archive -> "Nothing archived" to "Archived photos leave the Photos tab but stay in their albums. Your files aren't moved."
                    AlbumKey.Videos -> "No videos" to "Videos in this folder will appear here."
                    AlbumKey.Screenshots -> "No screenshots" to "Files named like screenshots appear here."
                    is AlbumKey.Folder -> "Empty album" to "This folder has no photos or videos left."
                }
                EmptyState(Icons.Outlined.PhotoAlbum, title, body, null, null)
            } else PhotoGrid(
                items = items,
                level = vm.gridLevel,
                onZoom = vm::zoomGrid,
                selection = selection,
                onSelection = { selection = it },
                favorites = vm.favorites,
                onOpen = { vm.openViewer(items, it) },
                state = route.grid,
                revealId = vm.revealId,
                onRevealed = { vm.revealId = null },
            )
        }
    }
}

/** Top bar while photos are selected: share, favorite, save, archive. */
@Composable
fun SelectionBar(vm: AppViewModel, items: List<Media>, selection: Set<String>, inArchive: Boolean, onSelection: (Set<String>) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val chosen = items.filter { it.id in selection }
    val allFavorite = chosen.isNotEmpty() && chosen.all { it.id in vm.favorites }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        navigationIcon = { IconButton(onClick = { onSelection(emptySet()) }) { Icon(Icons.Outlined.Close, "Clear selection") } },
        title = { Text("${selection.size} selected") },
        actions = {
            IconButton(onClick = { vm.share(chosen) }) { Icon(Icons.Outlined.Share, "Share") }
            IconButton(onClick = { vm.setFavorite(selection, !allFavorite) }) {
                Icon(if (allFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (allFavorite) "Remove from favorites" else "Add to favorites")
            }
            IconButton(onClick = { vm.save(chosen); onSelection(emptySet()) }) { Icon(Icons.Outlined.CloudDownload, "Save to phone") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Select all") },
                        leadingIcon = { Icon(Icons.Outlined.SelectAll, null) },
                        onClick = { menu = false; onSelection(items.mapTo(HashSet()) { it.id }) },
                    )
                    DropdownMenuItem(
                        text = { Text(if (inArchive) "Unarchive" else "Archive") },
                        leadingIcon = { Icon(if (inArchive) Icons.Outlined.Unarchive else Icons.Outlined.Archive, null) },
                        onClick = { menu = false; vm.setArchived(selection, !inArchive); onSelection(emptySet()) },
                    )
                    DropdownMenuItem(
                        text = { Text("Slideshow") },
                        leadingIcon = { Icon(Icons.Outlined.Slideshow, null) },
                        onClick = { menu = false; vm.openViewer(chosen, 0, slideshow = true); onSelection(emptySet()) },
                    )
                }
            }
        },
    )
}

@Composable
fun LoadingState(title: String, body: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.material3.CircularProgressIndicator(color = ColorSchemeAccent)
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, primary: Pair<String, () -> Unit>?, secondary: Pair<String, () -> Unit>?) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        primary?.let {
            Spacer(Modifier.height(20.dp))
            Button(onClick = it.second, shape = ControlShape) { Text(it.first) }
        }
        secondary?.let {
            Spacer(Modifier.height(if (primary == null) 20.dp else 8.dp))
            OutlinedButton(onClick = it.second, shape = ControlShape) { Text(it.first) }
        }
    }
}
