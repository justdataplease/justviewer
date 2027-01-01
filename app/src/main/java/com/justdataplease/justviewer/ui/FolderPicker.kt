@file:OptIn(ExperimentalMaterial3Api::class)

package com.justdataplease.justviewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderShared
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.justdataplease.justviewer.AppViewModel
import com.justdataplease.justviewer.Route
import com.justdataplease.justviewer.MediaImages
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.drive.FolderLocation
import com.justdataplease.justviewer.drive.FolderPreview
import com.justdataplease.justviewer.drive.readable
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.justdataplease.justviewer.drive.Access
import com.justdataplease.justviewer.gcs.Gcs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Source(val label: String, val icon: ImageVector) {
    Recent("Recent", Icons.Outlined.History),
    MyDrive("My Drive", Icons.Outlined.Folder),
    Cloud("Cloud Storage", Icons.Outlined.Cloud),
    Shared("Shared with me", Icons.Outlined.FolderShared),
    Drives("Shared drives", Icons.Outlined.Storage);

    val isDrive: Boolean get() = this == MyDrive || this == Shared || this == Drives
}

private sealed interface Listing {
    data object Loading : Listing
    data class Ready(val folders: List<FolderRef>) : Listing
    data class Failed(val message: String) : Listing

    /** Nothing to list yet: Drive isn't connected, or the account's Cloud projects can't be listed. */
    data object Idle : Listing
}

/** Browse Google Drive or Cloud Storage and pick the folder the gallery shows. */
@Composable
fun FolderPickerScreen(vm: AppViewModel, firstRun: Boolean, cloudStorage: Boolean, music: Boolean, onBack: () -> Unit) {
    val open = if (music) vm::openMusicFolder else vm::openFolder
    // Recent folders belong to the gallery.
    val recents = if (music) emptyList() else vm.recentFolders
    val driveReady = vm.driveAllowed || vm.demo
    var source by remember {
        mutableStateOf(
            when {
                cloudStorage -> Source.Cloud
                recents.isNotEmpty() && !firstRun -> Source.Recent
                !driveReady && vm.storageAllowed -> Source.Cloud
                else -> Source.MyDrive
            },
        )
    }
    val path = remember { mutableStateListOf<FolderRef>() }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var listing by remember { mutableStateOf<Listing>(Listing.Loading) }
    var preview by remember { mutableStateOf<FolderPreview?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // Lists already read while the picker is open, so going back is instant; failures are never kept.
    val cache = remember { HashMap<FolderLocation, List<FolderRef>>() }
    val previews = remember { HashMap<String, FolderPreview>() }
    val current = path.lastOrNull()
    val recentTop = source == Source.Recent && current == null && submitted.isBlank()

    /** Removes a recent folder; once none are left the Recent tab goes and the picker moves on. */
    fun forget(f: FolderRef) {
        vm.forgetFolder(f)
        if (source == Source.Recent && vm.recentFolders.isEmpty()) source = if (!driveReady && vm.storageAllowed) Source.Cloud else Source.MyDrive
    }

    // My Drive's root is the top of its list; elsewhere the top is the list of folders with no path.
    val atTop = path.isEmpty() || (path.size == 1 && source == Source.MyDrive)
    BackHandler(enabled = searching || !atTop || !firstRun) {
        when {
            searching -> { searching = false; submitted = ""; query = "" }
            !atTop -> path.removeAt(path.lastIndex)
            else -> onBack()
        }
    }

    LaunchedEffect(source, current, submitted, reload, driveReady, vm.storageAllowed, vm.projectsAllowed) {
        listing = Listing.Loading
        preview = null
        listing = try {
            val location = when {
                submitted.isNotBlank() -> FolderLocation.Search(submitted)
                current?.isProject == true -> FolderLocation.Buckets(Gcs.projectId(current))
                current != null -> FolderLocation.Children(current)
                source == Source.Recent -> null
                source.isDrive && !driveReady -> {
                    listing = Listing.Idle
                    return@LaunchedEffect
                }
                source == Source.MyDrive -> {
                    path.add(vm.drive.myDrive())
                    return@LaunchedEffect
                }
                source == Source.Shared -> FolderLocation.SharedWithMe
                source == Source.Drives -> FolderLocation.SharedDrives
                vm.projectsAllowed || vm.demo -> FolderLocation.Projects
                else -> {
                    listing = Listing.Idle
                    return@LaunchedEffect
                }
            }
            Listing.Ready(
                if (location == null) recents
                else cache[location] ?: withContext(Dispatchers.IO) { vm.sourceOf(location).folders(location) }.also { cache[location] = it },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Listing.Failed(e.readable("Couldn't open this folder."))
        }
        if (!music && current != null && !current.isProject && submitted.isBlank()) {
            preview = previews[current.id]
                ?: runCatching { withContext(Dispatchers.IO) { vm.sourceOf(current).preview(current) } }.getOrNull()?.also { previews[current.id] = it }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (!firstRun || !atTop || searching) IconButton(onClick = {
                        when {
                            searching -> { searching = false; submitted = ""; query = "" }
                            !atTop -> path.removeAt(path.lastIndex)
                            else -> onBack()
                        }
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                title = {
                    if (searching) {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search folder names") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { submitted = query.trim() }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else Column {
                        Text(if (music) "Music folder" else "Choose a folder", style = MaterialTheme.typography.titleLarge)
                        Text(
                            if (music) "Pick the folder that holds your music" else "Open the gallery or browse music here",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (searching) IconButton(onClick = { query = ""; submitted = "" }) { Icon(Icons.Outlined.Close, "Clear") }
                    else if (source.isDrive && driveReady) IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "Search folders") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                    val openable = current != null && !current.isProject && submitted.isBlank()
                    if (!music && !vm.demo) TextButton(
                        onClick = { if (openable) vm.openMusicFolder(current) else vm.push(Route.Music) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (openable) "Use this folder for music" else "Music folders") }
                    Button(
                        onClick = { current?.let(open) },
                        enabled = openable,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = ControlShape,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Text(
                            when {
                                openable && music -> "Use “${current.name}” for music"
                                openable -> "Open “${current.name}”"
                                current?.isProject == true -> "Pick a bucket"
                                else -> "Pick a folder"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!searching) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Source.entries.filter { it != Source.Recent || recents.isNotEmpty() }.forEach { s ->
                        FilterChip(
                            selected = source == s && (path.size <= 1 || s == Source.Cloud),
                            onClick = {
                                source = s
                                path.clear()
                            },
                            label = { Text(s.label) },
                            leadingIcon = { Icon(s.icon, null, Modifier.size(18.dp)) },
                        )
                    }
                }
                if (path.isNotEmpty()) Breadcrumbs(path) { i -> while (path.size > i + 1) path.removeAt(path.lastIndex) }
            }
            if (source == Source.Cloud && current == null && !searching) {
                CloudHome(
                    vm = vm,
                    recents = recents.filter { it.isGcs },
                    projects = listing,
                    onOpen = open,
                    onPath = { p ->
                        path.clear()
                        path += Gcs.Path(p.bucket, "").ref()
                        var prefix = ""
                        p.prefix.trimEnd('/').split('/').filter { it.isNotEmpty() }.forEach { segment ->
                            prefix += "$segment/"
                            path += Gcs.Path(p.bucket, prefix).ref()
                        }
                    },
                    onProject = { path += it },
                    onRetry = { reload++ },
                )
                return@Column
            }
            preview?.takeIf { it.items.isNotEmpty() }?.let { PreviewStrip(it) }
            when (val l = listing) {
                Listing.Loading -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                Listing.Idle -> if (source.isDrive) ConnectDrive(vm)
                is Listing.Failed -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(l.message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { reload++ }, shape = ControlShape, modifier = Modifier.weight(1f).height(48.dp)) { Text("Try again") }
                        if ((current?.isGcs == true || current?.isProject == true) && !vm.storageAllowed) {
                            Button(
                                onClick = { vm.connect(Access.Storage) },
                                enabled = !vm.connecting,
                                shape = ControlShape,
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) { Text("Allow access") }
                        }
                    }
                }
                // The recent list is read live so removing a folder shows at once.
                is Listing.Ready -> if (recentTop && recents.isEmpty() || !recentTop && l.folders.isEmpty()) {
                    Text(
                        when {
                            submitted.isNotBlank() -> "No folders named like “$submitted”."
                            current?.isProject == true -> "No buckets in “${current.name}” that your account can see."
                            current != null -> if (music) "No subfolders. Open this folder to find its tracks." else "No subfolders. Open this folder to see what's inside."
                            source == Source.Drives -> "You aren't a member of any shared drives."
                            else -> "No folders here."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(if (recentTop) recents else l.folders, key = { it.id }) { f ->
                        val icon = when {
                            f.isGcs && (current == null || current.isProject) -> Icons.Outlined.Cloud
                            source == Source.Drives && current == null -> Icons.Outlined.Storage
                            else -> Icons.Outlined.Folder
                        }
                        FolderRow(
                            f, icon,
                            subtitle = if (f.isGcs && current == null) f.id.trimEnd('/') else null,
                            onRemove = if (recentTop) ({ forget(f) }) else null,
                        ) {
                            if (submitted.isNotBlank()) {
                                searching = false
                                submitted = ""
                                query = ""
                                source = Source.MyDrive
                                path.clear()
                            }
                            if (recentTop) {
                                open(f)
                            } else path.add(f)
                        }
                        HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

/**
 * Cloud Storage has no single tree to start from: type a bucket or path, or go through the account's projects to
 * their buckets. Recently opened buckets and folders are below.
 */
@Composable
private fun CloudHome(
    vm: AppViewModel,
    recents: List<FolderRef>,
    projects: Listing,
    onOpen: (FolderRef) -> Unit,
    onPath: (Gcs.Path) -> Unit,
    onProject: (FolderRef) -> Unit,
    onRetry: () -> Unit,
) {
    val signedIn = vm.storageAllowed || vm.demo
    val listable = vm.projectsAllowed || vm.demo
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
        item {
            GoField(
                label = "Bucket or path",
                placeholder = "gs://my-bucket/photos",
                hint = "Or paste a Cloud Console link. Public buckets open without signing in.",
                invalid = "Enter a bucket, like my-photos or gs://my-photos/2024",
                parse = Gcs::parse,
                onGo = onPath,
            )
        }
        if (!signedIn) item {
            AccessCard(
                vm,
                title = "See your projects and buckets",
                text = "Allow read-only Cloud Storage access for your Google account. DriveViewer never changes your files.",
                action = "Allow Cloud Storage",
            )
        } else {
            item { SectionTitle("Projects") }
            if (!listable) item {
                AccessCard(
                    vm,
                    title = "List your projects",
                    text = "Allow DriveViewer to see your Google Cloud project names, or enter a project ID below.",
                    action = "Show my projects",
                )
            }
            when (projects) {
                Listing.Loading -> item {
                    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
                }
                is Listing.Failed -> item {
                    Note("Couldn't list your projects. ${projects.message}", action = "Try again", onAction = onRetry)
                }
                is Listing.Ready -> if (projects.folders.isEmpty()) item {
                    Note("Your account can't see any projects. Enter a project ID instead.")
                } else items(projects.folders, key = { it.id }) { p ->
                    FolderRow(p, Icons.Outlined.AccountTree, subtitle = Gcs.projectId(p).takeIf { it != p.name }) { onProject(p) }
                    HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
                Listing.Idle -> Unit
            }
            // Typed in when there is no list; a list already has every project the account can see.
            if (!listable || projects is Listing.Failed || (projects as? Listing.Ready)?.folders?.isEmpty() == true) item {
                GoField(
                    label = "Project ID",
                    placeholder = "my-project",
                    hint = "Shows the project's buckets",
                    invalid = "Enter a project ID, like my-project-123",
                    parse = Gcs::parseProject,
                    onGo = { id ->
                        vm.rememberProject(id)
                        onProject(Gcs.projectRef(id))
                    },
                    initial = vm.gcsProject,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (recents.isNotEmpty()) {
            item { SectionTitle("Recent") }
            items(recents, key = { "recent:" + it.id }) { f ->
                FolderRow(f, Icons.Outlined.Cloud, subtitle = f.id.trimEnd('/'), onRemove = { vm.forgetFolder(f) }) { onOpen(f) }
                HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/** A one-line field with a go arrow, used for both the bucket path and the project ID. */
@Composable
private fun <T : Any> GoField(
    label: String,
    placeholder: String,
    hint: String,
    invalid: String,
    parse: (String) -> T?,
    onGo: (T) -> Unit,
    modifier: Modifier = Modifier,
    initial: String = "",
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    var wrong by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val go: () -> Unit = {
        val parsed = parse(text)
        if (parsed == null) wrong = true
        else {
            keyboard?.hide()
            onGo(parsed)
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; wrong = false },
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        isError = wrong,
        supportingText = { Text(if (wrong) invalid else hint) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onGo = { go() }),
        trailingIcon = { IconButton(onClick = go, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Go") } },
        shape = ControlShape,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
}

/** Asks for the Google permission that shows more of Cloud Storage. */
@Composable
private fun AccessCard(vm: AppViewModel, title: String, text: String, action: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = ControlShape,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { vm.connect(Access.Storage) },
                enabled = !vm.connecting,
                shape = ControlShape,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(action) }
            vm.authError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Note(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(action, color = ColorSchemeAccent) }
    }
}

@Composable
private fun ConnectDrive(vm: AppViewModel) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "Connect Google Drive to browse your Drive folders. DriveViewer only reads them.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        Button(onClick = { vm.connect(Access.Drive) }, enabled = !vm.connecting, shape = ControlShape) { Text("Connect Google Drive") }
        vm.authError?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun Breadcrumbs(path: List<FolderRef>, onPick: (Int) -> Unit) {
    LazyRow(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        // Each crumb pads its text by 6 dp, so the first lines up with the rows below at 16 dp.
        contentPadding = PaddingValues(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(path.size) { i ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (i > 0) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    path[i].name,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (i == path.lastIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onPick(i) }.padding(horizontal = 6.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun PreviewStrip(preview: FolderPreview) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            if (preview.hasMore) "${preview.items.size}+ photos and videos in this folder" else "${preview.items.size} in this folder",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(preview.items, key = { it.id }) { item ->
                val request = remember(item.id) { MediaImages.thumb(context, item, 256) }
                AsyncImage(
                    request, item.name, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun FolderRow(folder: FolderRef, icon: ImageVector, subtitle: String? = null, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(folder.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // Recent rows end in a remove button, centred where other rows have their arrow.
        if (onRemove != null) IconButton(onClick = onRemove, modifier = Modifier.size(40.dp).offset(x = 8.dp)) {
            Icon(Icons.Outlined.Close, "Remove “${folder.name}” from recent", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } else Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
