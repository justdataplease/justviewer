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
import com.justdataplease.justviewer.MediaImages
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.drive.FolderLocation
import com.justdataplease.justviewer.drive.FolderPreview
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material3.AssistChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.input.KeyboardType
import com.justdataplease.justviewer.drive.Access
import com.justdataplease.justviewer.gcs.Gcs
import kotlinx.coroutines.CancellationException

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

    /** Nothing to list yet: Drive isn't connected, or no bucket or project has been entered. */
    data object Idle : Listing
}

/** Browse Google Drive or Cloud Storage and pick the folder the gallery shows. */
@Composable
fun FolderPickerScreen(vm: AppViewModel, firstRun: Boolean, cloudStorage: Boolean, onBack: () -> Unit) {
    val recents = vm.recentFolders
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
    var bucketsOf by remember { mutableStateOf<String?>(null) }
    val current = path.lastOrNull()

    // My Drive's root is the top of its list; elsewhere the top is the list of folders with no path.
    val atTop = path.isEmpty() || (path.size == 1 && source == Source.MyDrive)
    BackHandler(enabled = searching || !atTop || !firstRun) {
        when {
            searching -> { searching = false; submitted = ""; query = "" }
            !atTop -> path.removeAt(path.lastIndex)
            else -> onBack()
        }
    }

    LaunchedEffect(source, current, submitted, reload, bucketsOf, driveReady, vm.storageAllowed) {
        listing = Listing.Loading
        preview = null
        listing = try {
            val location = when {
                submitted.isNotBlank() -> FolderLocation.Search(submitted)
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
                else -> bucketsOf?.let { FolderLocation.Buckets(it) } ?: run {
                    listing = Listing.Idle
                    return@LaunchedEffect
                }
            }
            Listing.Ready(if (location == null) recents else vm.sourceOf(location).folders(location))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Listing.Failed(e.message ?: "Couldn't open this folder.")
        }
        if (current != null && submitted.isBlank()) {
            preview = runCatching { vm.sourceOf(current).preview(current) }.getOrNull()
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
                        Text("Choose a folder", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "JustViewer shows its photos and videos, subfolders included",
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
                    Button(
                        onClick = { current?.let(vm::openFolder) },
                        enabled = current != null && submitted.isBlank(),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = ControlShape,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Text(
                            if (current != null && submitted.isBlank()) "Open “${current.name}”" else "Pick a folder",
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
                CloudEntry(
                    vm = vm,
                    onOpen = { p ->
                        path.clear()
                        path += Gcs.Path(p.bucket, "").ref()
                        var prefix = ""
                        p.prefix.trimEnd('/').split('/').filter { it.isNotEmpty() }.forEach { segment ->
                            prefix += "$segment/"
                            path += Gcs.Path(p.bucket, prefix).ref()
                        }
                    },
                    onList = { project ->
                        vm.rememberProject(project)
                        bucketsOf = project
                        reload++
                    },
                )
            }
            preview?.takeIf { it.items.isNotEmpty() }?.let { PreviewStrip(it) }
            when (val l = listing) {
                Listing.Loading -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                Listing.Idle -> if (source.isDrive) ConnectDrive(vm)
                is Listing.Failed -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(l.message, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { reload++ }) { Text("Try again") }
                        if ((source == Source.Cloud || current?.isGcs == true) && !vm.storageAllowed) {
                            Button(onClick = { vm.connect(Access.Storage) }, enabled = !vm.connecting) { Text("Allow Cloud Storage") }
                        }
                    }
                }
                is Listing.Ready -> if (l.folders.isEmpty()) {
                    Text(
                        when {
                            submitted.isNotBlank() -> "No folders named like “$submitted”."
                            current != null -> if (preview?.items.isNullOrEmpty()) "No photos or folders here." else "No subfolders. Open this folder to see its photos."
                            source == Source.Drives -> "You aren't a member of any shared drives."
                            source == Source.Cloud -> "No buckets in project “$bucketsOf” that your account can see."
                            else -> "No folders here."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(l.folders, key = { it.id }) { f ->
                        val icon = when {
                            f.isGcs && (current == null || source == Source.Recent) -> Icons.Outlined.Cloud
                            source == Source.Drives && current == null -> Icons.Outlined.Storage
                            else -> Icons.Outlined.Folder
                        }
                        FolderRow(f, icon) {
                            if (submitted.isNotBlank()) {
                                searching = false
                                submitted = ""
                                query = ""
                                source = Source.MyDrive
                                path.clear()
                            }
                            if (source == Source.Recent && current == null) {
                                vm.openFolder(f)
                            } else path.add(f)
                        }
                        HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

/** Cloud Storage has no folder tree to start from: enter a bucket or path, or list a project's buckets. */
@Composable
private fun CloudEntry(vm: AppViewModel, onOpen: (Gcs.Path) -> Unit, onList: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var project by remember { mutableStateOf(vm.gcsProject) }
    val open = {
        val parsed = Gcs.parse(text)
        if (parsed == null) error = "Enter a bucket, like my-photos or gs://my-photos/2024" else onOpen(parsed)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; error = null },
            label = { Text("Bucket or path") },
            placeholder = { Text("gs://my-bucket/photos") },
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { open() }),
            trailingIcon = { IconButton(onClick = open) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Open") } },
            shape = ControlShape,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = project,
                onValueChange = { project = it },
                label = { Text("Google Cloud project ID") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { if (project.isNotBlank()) onList(project.trim()) }),
                shape = ControlShape,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { if (project.isNotBlank()) onList(project.trim()) }, shape = ControlShape) { Text("List buckets") }
        }
        if (!vm.storageAllowed) {
            Spacer(Modifier.height(12.dp))
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = ControlShape, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                    Text(
                        "Private buckets need read-only Cloud Storage access for your Google account. Public buckets open without it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    TextButton(onClick = { vm.connect(Access.Storage) }, enabled = !vm.connecting) { Text("Allow Cloud Storage", color = ColorSchemeAccent) }
                }
            }
        }
        vm.authError?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        val gcsRecents = vm.recentFolders.filter { it.isGcs }
        if (gcsRecents.isNotEmpty()) {
            Text("Recent", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                gcsRecents.forEach { f ->
                    AssistChip(
                        onClick = { vm.openFolder(f) },
                        label = { Text(f.id.removePrefix("gs://").trimEnd('/'), maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.Cloud, null, Modifier.size(18.dp)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectDrive(vm: AppViewModel) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "Connect Google Drive to browse your Drive folders. JustViewer only reads them.",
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
private fun Breadcrumbs(path: List<FolderRef>, onPick: (Int) -> Unit) {
    LazyRow(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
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
private fun FolderRow(folder: FolderRef, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Text(folder.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
