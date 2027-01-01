@file:OptIn(ExperimentalFoundationApi::class)

package com.justdataplease.justviewer.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.justdataplease.justviewer.MediaImages
import com.justdataplease.justviewer.data.GridEntry
import com.justdataplease.justviewer.data.GridLevels
import com.justdataplease.justviewer.data.Library
import com.justdataplease.justviewer.data.Media
import com.justdataplease.justviewer.data.Memory
import com.justdataplease.justviewer.data.Thumbs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.time.LocalDate

/**
 * The Google Photos-style grid: date headers, pinch to change density, long-press and drag to select,
 * and a fast-scroll thumb that shows the month while dragging.
 */
@Composable
fun PhotoGrid(
    items: List<Media>,
    level: Int,
    onZoom: (Int) -> Unit,
    selection: Set<String>,
    onSelection: (Set<String>) -> Unit,
    favorites: Set<String>,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    top: (@Composable () -> Unit)? = null,
    revealId: String? = null,
    onRevealed: () -> Unit = {},
) {
    val byMonth = GridLevels.byMonth(level)
    val columns = GridLevels.columns[GridLevels.clamp(level)]
    // Built synchronously (and cached) so a hoisted grid state finds its rows when the screen comes back.
    val entries = remember(items, byMonth, EntryCache.day) { EntryCache.get(items, byMonth) }
    val offset = if (top != null) 1 else 0

    // Back from the viewer: make sure the last photo seen is on screen.
    LaunchedEffect(revealId, entries) {
        val id = revealId ?: return@LaunchedEffect
        val i = entries.indexOfFirst { it.key == id }
        if (i >= 0 && state.layoutInfo.visibleItemsInfo.none { it.key == id }) state.scrollToItem(i + offset)
        onRevealed()
    }
    val selecting = selection.isNotEmpty()
    val scope = rememberCoroutineScope()
    val currentSelection by rememberUpdatedState(selection)
    val currentEntries by rememberUpdatedState(entries)
    val currentOnSelection by rememberUpdatedState(onSelection)

    // Keep the same photo at the top when the density changes the headers.
    var anchorKey by remember { mutableStateOf<String?>(null) }
    val zoom by rememberUpdatedState<(Int) -> Unit> { delta ->
        anchorKey = state.layoutInfo.visibleItemsInfo.firstOrNull { (it.key as? String)?.startsWith("h:") == false && it.key != "top" }?.key as? String
        onZoom(delta)
    }
    LaunchedEffect(entries) {
        val key = anchorKey ?: return@LaunchedEffect
        anchorKey = null
        val i = entries.indexOfFirst { it.key == key }
        if (i >= 0) state.scrollToItem(i + offset)
    }

    var autoScroll by remember { mutableFloatStateOf(0f) }
    var dragPoint by remember { mutableStateOf<Offset?>(null) }
    var dragAnchor by remember { mutableIntStateOf(-1) }
    var dragBase by remember { mutableStateOf(emptySet<String>()) }

    fun cellAt(point: Offset): GridEntry.Cell? {
        val info = state.layoutInfo.visibleItemsInfo.firstOrNull {
            point.x >= it.offset.x && point.x < it.offset.x + it.size.width && point.y >= it.offset.y && point.y < it.offset.y + it.size.height
        } ?: return null
        return currentEntries.getOrNull(info.index - offset) as? GridEntry.Cell
    }

    fun extendSelection(point: Offset) {
        val cell = cellAt(point) ?: return
        if (dragAnchor < 0) return
        val range = minOf(dragAnchor, cell.position)..maxOf(dragAnchor, cell.position)
        currentOnSelection(dragBase + range.mapNotNull { items.getOrNull(it)?.id })
    }

    LaunchedEffect(autoScroll) {
        if (autoScroll == 0f) return@LaunchedEffect
        while (isActive) {
            state.scrollBy(autoScroll)
            dragPoint?.let(::extendSelection)
            delay(16)
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val cellPx = Thumbs.gridPx((constraints.maxWidth / columns.toFloat()).roundToInt())
        val edgePx = with(density) { 72.dp.toPx() }
        val heightPx = constraints.maxHeight.toFloat()
        SideEffect { MediaImages.gridPx = cellPx }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { pinchSteps { zoom(it) } }
                .pointerInput(items, heightPx) {
                    longPressDrag(
                        onStart = { p ->
                            // The cell's own long-click gives the haptic tick and selects it too.
                            val cell = cellAt(p)
                            if (cell != null) {
                                dragAnchor = cell.position
                                dragBase = currentSelection
                                dragPoint = p
                                currentOnSelection(currentSelection + cell.item.id)
                            }
                            cell != null
                        },
                        onMove = { p ->
                            dragPoint = p
                            extendSelection(p)
                            autoScroll = when {
                                p.y < edgePx -> -(edgePx - p.y) / 3f
                                p.y > heightPx - edgePx -> (p.y - (heightPx - edgePx)) / 3f
                                else -> 0f
                            }
                        },
                        onEnd = {
                            dragAnchor = -1
                            dragPoint = null
                            autoScroll = 0f
                        },
                    )
                },
        ) {
            if (top != null) item(key = "top", span = { GridItemSpan(maxLineSpan) }, contentType = "top") { top() }
            items(
                count = entries.size,
                key = { entries[it].key },
                span = { if (entries[it] is GridEntry.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                contentType = { if (entries[it] is GridEntry.Header) 0 else 1 },
            ) { i ->
                when (val entry = entries[i]) {
                    is GridEntry.Header -> {
                        val ids = remember(entry, items) { (entry.first..entry.last).mapNotNull { items.getOrNull(it)?.id } }
                        DateHeader(
                            title = entry.title,
                            large = byMonth,
                            selecting = selecting,
                            allSelected = selecting && ids.all { it in selection },
                            onToggle = {
                                onSelection(if (ids.all { it in selection }) selection - ids.toSet() else selection + ids)
                            },
                        )
                    }
                    is GridEntry.Cell -> MediaCell(
                        item = entry.item,
                        px = cellPx,
                        selecting = selecting,
                        selected = entry.item.id in selection,
                        favorite = entry.item.id in favorites,
                        compact = columns >= 6,
                        onClick = {
                            if (selecting) {
                                val id = entry.item.id
                                onSelection(if (id in selection) selection - id else selection + id)
                            } else onOpen(entry.position)
                        },
                        onLongClick = { onSelection(selection + entry.item.id) },
                    )
                }
            }
            item(key = "end", span = { GridItemSpan(maxLineSpan) }, contentType = "end") { Spacer(Modifier.height(24.dp)) }
        }

        FastScroller(
            state = state,
            label = { gridIndex ->
                when (val e = currentEntries.getOrNull(gridIndex - offset)) {
                    is GridEntry.Cell -> Library.scrollLabel(e.item.takenAt)
                    is GridEntry.Header -> items.getOrNull(e.first)?.let { Library.scrollLabel(it.takenAt) }
                    null -> null
                }
            },
            onScrollTo = { index -> scope.launch { state.scrollToItem(index) } },
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

/** Remembers the last few row lists by list identity; the timeline's list object survives screen changes. */
internal object EntryCache {
    private val cache = ArrayList<Triple<List<Media>, Boolean, List<GridEntry>>>()

    /** The day the rows were made for, as they say "Today" and "Yesterday". */
    var day: LocalDate by mutableStateOf(LocalDate.now())
        private set

    /** A new timeline with its rows, made off the main thread. Everything kept for the library before it goes. */
    fun start(items: List<Media>, byMonth: Boolean, entries: List<GridEntry>) {
        cache.clear()
        cache += Triple(items, byMonth, entries)
        day = LocalDate.now()
    }

    fun get(items: List<Media>, byMonth: Boolean): List<GridEntry> {
        cache.firstOrNull { it.first === items && it.second == byMonth }?.let { return it.third }
        val entries = Library.gridEntries(items, byMonth)
        cache.add(0, Triple(items, byMonth, entries))
        while (cache.size > 6) cache.removeAt(cache.lastIndex)
        return entries
    }
}

/** Fires one step per pinch of about a third in or out; consumes two-finger gestures before the grid scrolls. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.pinchSteps(onStep: (Int) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var scale = 1f
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) {
                scale *= event.calculateZoom()
                event.changes.forEach { it.consume() }
                if (scale > 1.35f) {
                    onStep(-1)
                    scale = 1f
                } else if (scale < 0.74f) {
                    onStep(1)
                    scale = 1f
                }
            }
        } while (event.changes.any { it.pressed })
    }
}

/**
 * Long press, then drag to select a range. Runs in the Initial pass and consumes the drag, so neither the
 * grid nor the photo under the finger reacts once selection has started.
 */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.longPressDrag(
    onStart: (Offset) -> Boolean,
    onMove: (Offset) -> Unit,
    onEnd: () -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val cancelled = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                if (!change.pressed || event.changes.size > 1 || change.isConsumed) return@withTimeoutOrNull true
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull true
            }
            @Suppress("UNREACHABLE_CODE")
            true
        }
        if (cancelled == true) return@awaitEachGesture
        if (!onStart(down.position)) return@awaitEachGesture
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                event.changes.forEach { it.consume() }
                if (!change.pressed) break
                onMove(change.position)
            }
        } finally {
            onEnd()
        }
    }
}

@Composable
private fun DateHeader(title: String, large: Boolean, selecting: Boolean, allSelected: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = if (large) 20.dp else 14.dp, bottom = 6.dp).height(36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selecting) IconButton(onClick = onToggle) {
            Icon(
                if (allSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = if (allSelected) "Deselect $title" else "Select $title",
                tint = if (allSelected) ColorSchemeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun MediaCell(
    item: Media,
    px: Int,
    selecting: Boolean,
    selected: Boolean,
    favorite: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val inset by animateDpAsState(if (selected) 10.dp else 0.dp, label = "inset")
    val corner by animateDpAsState(if (selected) 14.dp else 0.dp, label = "corner")
    // A new read brings new thumbnail links; the old ones stop working after some hours.
    val request = remember(item.id, item.modifiedAt, item.thumbnailLink, px) { MediaImages.thumb(context, item, px) }
    Box(
        Modifier
            .aspectRatio(1f)
            .padding(1.dp)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select"),
    ) {
        Box(Modifier.fillMaxSize().padding(inset).clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            AsyncImage(model = request, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (item.isVideo && item.thumbnailLink == null && !item.isGcs) {
                Icon(Icons.Outlined.Movie, null, Modifier.align(Alignment.Center), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.isVideo && !compact) {
                Box(Modifier.fillMaxWidth().height(30.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent))))
                Row(Modifier.align(Alignment.TopEnd).padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Cloud Storage doesn't know a video's length.
                    if (item.durationMs > 0) {
                        Text(formatDuration(item.durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.width(3.dp))
                    }
                    Icon(Icons.Filled.PlayCircle, null, Modifier.size(16.dp), tint = Color.White)
                }
            } else if (item.isVideo) {
                Icon(Icons.Filled.PlayCircle, null, Modifier.align(Alignment.TopEnd).padding(3.dp).size(12.dp), tint = Color.White)
            }
            if (favorite && !selecting) {
                Icon(Icons.Filled.Favorite, "Favorite", Modifier.align(Alignment.BottomStart).padding(5.dp).size(if (compact) 11.dp else 15.dp), tint = Color.White)
            }
        }
        if (selecting) {
            Box(Modifier.align(Alignment.TopStart).padding(5.dp).size(if (compact) 16.dp else 22.dp)) {
                if (selected) {
                    Box(Modifier.fillMaxSize().padding(2.dp).background(Color.White, CircleShape))
                    Icon(Icons.Filled.CheckCircle, "Selected", Modifier.fillMaxSize(), tint = ColorSchemeAccent)
                } else {
                    // A faint backing keeps the white ring visible on white photos and screenshots.
                    Box(Modifier.fillMaxSize().padding(2.dp).background(Color.Black.copy(alpha = 0.22f), CircleShape))
                    Icon(Icons.Outlined.RadioButtonUnchecked, "Not selected", Modifier.fillMaxSize(), tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun FastScroller(state: LazyGridState, label: (Int) -> String?, onScrollTo: (Int) -> Unit, modifier: Modifier = Modifier) {
    // The layout changes with every scrolled frame, these numbers hardly ever.
    val counts by remember(state) { derivedStateOf { state.layoutInfo.let { it.totalItemsCount to it.visibleItemsInfo.size } } }
    val (total, shown) = counts
    if (total < 60) return
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val visible = dragging || state.isScrollInProgress
    val alpha by animateFloatAsState(
        if (visible) 1f else 0f,
        animationSpec = if (visible) tween(150) else tween(500, delayMillis = 1200),
        label = "scroller",
    )
    val span = (total - shown).coerceAtLeast(1)
    val fraction = if (dragging) dragFraction else (state.firstVisibleItemIndex.toFloat() / span).coerceIn(0f, 1f)
    BoxWithConstraints(modifier.fillMaxHeight().width(140.dp)) {
        val density = LocalDensity.current
        val thumbH = with(density) { 44.dp.toPx() }
        val track = (constraints.maxHeight - thumbH).coerceAtLeast(1f)
        val y = (fraction * track).roundToInt()
        if (dragging) {
            label((dragFraction * (total - 1)).roundToInt())?.let { text ->
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).offset { IntOffset(-with(density) { 52.dp.roundToPx() }, y) },
                    shape = ControlShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 4.dp,
                ) { Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) }
            }
        }
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, y) }
                .padding(end = 4.dp)
                .size(width = 36.dp, height = 44.dp)
                .alpha(alpha)
                .then(
                    if (alpha > 0.05f || dragging) Modifier.pointerInput(total, track) {
                        detectVerticalDragGestures(
                            onDragStart = { dragging = true; dragFraction = fraction },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                        ) { change, dy ->
                            change.consume()
                            dragFraction = (dragFraction + dy / track).coerceIn(0f, 1f)
                            onScrollTo((dragFraction * (total - 1)).roundToInt())
                        }
                    } else Modifier,
                ),
            shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp, topEnd = 8.dp, bottomEnd = 8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 3.dp,
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.UnfoldMore, "Scroll by date", Modifier.size(20.dp)) }
        }
    }
}

/** "On this day" cards above the Photos grid. */
@Composable
fun MemoriesRow(memories: List<Memory>, onOpen: (Memory) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(memories, key = { it.yearsAgo }) { memory ->
                val cover = memory.items.first()
                val request = remember(cover) { MediaImages.thumb(context, cover, 384) }
                Box(
                    Modifier
                        .size(width = 112.dp, height = 150.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .combinedClickable(onClick = { onOpen(memory) }),
                ) {
                    AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    Box(
                        Modifier.fillMaxWidth().height(70.dp).align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)))),
                    )
                    Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                        Text(if (memory.yearsAgo == 1) "1 year ago" else "${memory.yearsAgo} years ago", color = Color.White, style = MaterialTheme.typography.labelLarge)
                        Text("On this day", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
