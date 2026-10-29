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
import kotlinx.coroutines.CancellationException

private enum class Source(val label: String, val icon: ImageVector) {
    Recent("Recent", Icons.Outlined.History),
    MyDrive("My Drive", Icons.Outlined.Folder),
    Shared("Shared with me", Icons.Outlined.FolderShared),
    Drives("Shared drives", Icons.Outlined.Storage),
}

private sealed interface Listing {
    data object Loading : Listing
    data class Ready(val folders: List<FolderRef>) : Listing
    data class Failed(val message: String) : Listing
}

/** Browse Google Drive and pick the folder the gallery shows. */
@Composable
fun FolderPickerScreen(vm: AppViewModel, firstRun: Boolean, onBack: () -> Unit) {
    val recents = vm.recentFolders
    var source by remember { mutableStateOf(if (recents.isNotEmpty() && !firstRun) Source.Recent else Source.MyDrive) }
    val path = remember { mutableStateListOf<FolderRef>() }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var listing by remember { mutableStateOf<Listing>(Listing.Loading) }
    var preview by remember { mutableStateOf<FolderPreview?>(null) }
    var reload by remember { mutableStateOf(0) }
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

    LaunchedEffect(source, current, submitted, reload) {
        listing = Listing.Loading
        preview = null
        listing = try {
            val location = when {
                submitted.isNotBlank() -> FolderLocation.Search(submitted)
                current != null -> FolderLocation.Children(current)
                source == Source.Recent -> null
                source == Source.MyDrive -> {
                    val root = vm.drive.myDrive()
                    path.add(root)
                    return@LaunchedEffect
                }
                source == Source.Shared -> FolderLocation.SharedWithMe
                else -> FolderLocation.SharedDrives
            }
            Listing.Ready(if (location == null) recents else vm.drive.folders(location))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Listing.Failed(e.message ?: "Couldn't open Google Drive.")
        }
        if (current != null && submitted.isBlank()) {
            preview = runCatching { vm.drive.preview(current) }.getOrNull()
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
                    else IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "Search folders") }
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
                            selected = source == s && path.size <= 1,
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
            preview?.takeIf { it.items.isNotEmpty() }?.let { PreviewStrip(it) }
            when (val l = listing) {
                Listing.Loading -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is Listing.Failed -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(l.message, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { reload++ }) { Text("Try again") }
                }
                is Listing.Ready -> if (l.folders.isEmpty()) {
                    Text(
                        when {
                            submitted.isNotBlank() -> "No folders named like “$submitted”."
                            current != null -> if (preview?.items.isNullOrEmpty()) "This folder is empty." else "No subfolders. Open this folder to see its photos."
                            source == Source.Drives -> "You aren't a member of any shared drives."
                            else -> "No folders here."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(l.folders, key = { it.id }) { f ->
                        FolderRow(f, if (source == Source.Drives && current == null) Icons.Outlined.Storage else Icons.Outlined.Folder) {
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
