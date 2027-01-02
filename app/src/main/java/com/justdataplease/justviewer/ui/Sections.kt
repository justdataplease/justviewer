@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.justdataplease.justviewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.justdataplease.justviewer.AppViewModel
import com.justdataplease.justviewer.Route
import com.justdataplease.justviewer.data.FolderRef

// What Images and Music share, so both look and work the same.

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

/** The open folder with a menu of the recent ones, and the way to Settings. */
@Composable
internal fun SectionHeader(
    vm: AppViewModel, folder: FolderRef?, title: String, summary: String, recent: List<FolderRef>,
    onOpen: (FolderRef) -> Unit, onForget: (FolderRef) -> Unit, onChoose: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandTile(32.dp)
                Spacer(Modifier.width(12.dp))
                Box {
                    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable { menu = true }.padding(horizontal = 4.dp, vertical = 2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(folder?.name ?: title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Icon(Icons.Outlined.ArrowDropDown, "Switch folder")
                        }
                        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        recent.forEach { f ->
                            DropdownMenuItem(
                                text = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(f.icon, null) },
                                trailingIcon = {
                                    IconButton(onClick = { onForget(f) }, modifier = Modifier.size(40.dp)) {
                                        Icon(Icons.Outlined.Close, "Remove “${f.name}” from recent", Modifier.size(20.dp))
                                    }
                                },
                                onClick = { menu = false; if (f.id != folder?.id) onOpen(f) },
                            )
                        }
                        if (recent.isNotEmpty()) HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Choose another folder…") },
                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                            onClick = { menu = false; onChoose() },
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

internal val FolderRef.icon get() = if (isGcs) Icons.Outlined.Cloud else if (isDevice) Icons.Outlined.PhoneAndroid else Icons.Outlined.Folder

@Composable
fun Avatar(vm: AppViewModel, size: Dp = 32.dp) {
    val user = vm.user
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        val letter = user?.name?.firstOrNull() ?: user?.email?.firstOrNull()
        if (letter == null) Icon(Icons.Outlined.Settings, "Settings", Modifier.size(size * 0.6f), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        else Text(
            letter.uppercase(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        user?.photoUrl?.let { AsyncImage(it, "Account and settings", contentScale = ContentScale.Crop, modifier = Modifier.size(size)) }
    }
}

@Composable
internal fun SectionTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    PrimaryTabRow(
        selectedTabIndex = selected,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = ColorSchemeAccent,
        indicator = {
            TabRowDefaults.PrimaryIndicator(
                Modifier.tabIndicatorOffset(selected, matchContentSize = true), width = Dp.Unspecified, color = ColorSchemeAccent,
            )
        },
        divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) },
    ) {
        labels.forEachIndexed { i, label ->
            Tab(
                selected = selected == i, onClick = { onSelect(i) }, text = { Text(label) },
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SearchField(query: String, onQuery: (String) -> Unit, placeholder: String) {
    val focus = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text(placeholder, maxLines = 1) },
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, "Clear") } },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onQuery(query); focus.clearFocus() }),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
internal fun SuggestionGroup(title: String, chips: List<Pair<String, String>>, onPick: (String) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { (label, query) -> AssistChip(onClick = { onPick(query) }, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
    }
}

/** An album of photos or music: [cover] draws the picture with the size and corners it is given. */
@Composable
internal fun AlbumCard(title: String, subtitle: String, onClick: () -> Unit, cover: @Composable (Modifier) -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick)) {
        cover(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 2.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
        )
    }
}

/** Pull down to check for changes; a check that started by itself shows only the thin bar. */
@Composable
internal fun Refreshable(busy: Boolean, refresh: () -> Unit, content: @Composable () -> Unit) {
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (!busy) pulled = false }
    PullToRefreshBox(isRefreshing = pulled && busy, onRefresh = { pulled = true; refresh() }, modifier = Modifier.fillMaxSize()) { content() }
}

/** A thin bar with a line of text under it; without [progress] the bar runs without an end. */
@Composable
internal fun ProgressLine(progress: (() -> Float)?, text: String) {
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
internal fun Banner(text: String, action: String, onAction: () -> Unit, error: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val content = if (error) colors.onErrorContainer else colors.onPrimaryContainer
    Surface(
        color = if (error) colors.errorContainer else colors.primaryContainer, contentColor = content,
        shape = ControlShape, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onAction) { Text(action, color = content) }
        }
    }
}
