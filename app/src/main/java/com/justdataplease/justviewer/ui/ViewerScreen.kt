@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.justdataplease.justviewer.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.view.View
import androidx.annotation.OptIn as AndroidOptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.justdataplease.justviewer.AppViewModel
import com.justdataplease.justviewer.MediaImages
import com.justdataplease.justviewer.data.DateSource
import com.justdataplease.justviewer.data.Media
import com.justdataplease.justviewer.services
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun ViewerScreen(vm: AppViewModel, items: List<Media>, start: Int, slideshowAtStart: Boolean, onClose: (lastId: String?) -> Unit) {
    val context = LocalContext.current
    val pager = rememberPagerState(initialPage = start) { items.size }
    var chrome by remember { mutableStateOf(!slideshowAtStart) }
    var zoomed by remember { mutableStateOf(false) }
    var slideshow by remember { mutableStateOf(slideshowAtStart) }
    var dismiss by remember { mutableFloatStateOf(0f) }
    var showInfo by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val current = items.getOrNull(pager.currentPage)
    val close = { onClose(items.getOrNull(pager.currentPage)?.id) }

    BackHandler { close() }
    SystemBars(visible = chrome)
    val player = rememberPlayer(context)
    var videoPlaying by remember { mutableStateOf(false) }
    KeepScreenOn(slideshow || videoPlaying)

    // One player follows the settled page; photos stop it.
    LaunchedEffect(pager, items) {
        snapshotFlow { pager.settledPage }.collect { page ->
            zoomed = false
            val item = items.getOrNull(page)
            if (item != null && item.isVideo) {
                player.setMediaItem(MediaItem.fromUri(vm.mediaUrl(item)))
                player.prepare()
                player.playWhenReady = !slideshow
            } else {
                player.stop()
                player.clearMediaItems()
            }
        }
    }
    LaunchedEffect(slideshow) {
        if (!slideshow) return@LaunchedEffect
        chrome = false
        while (true) {
            delay(4000)
            if (pager.currentPage >= items.lastIndex) {
                slideshow = false
                chrome = true
                break
            }
            try {
                pager.animateScrollToPage(pager.currentPage + 1)
            } catch (_: CancellationException) {
                // A swipe took over; the slideshow goes on from there.
                ensureActive()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 1f - dismiss))) {
        HorizontalPager(
            state = pager,
            userScrollEnabled = !zoomed,
            beyondViewportPageCount = 1,
            key = { items[it].id },
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items[page]
            if (item.isVideo) {
                VideoPage(
                    vm = vm,
                    item = item,
                    player = player,
                    active = pager.settledPage == page,
                    onPlaying = { videoPlaying = it },
                    onChrome = { chrome = it },
                    onTap = { slideshow = false; chrome = !chrome },
                )
            } else {
                ZoomableImage(
                    vm = vm,
                    item = item,
                    onTap = { slideshow = false; chrome = !chrome },
                    onZoomed = { if (page == pager.currentPage) zoomed = it },
                    onDismissProgress = { dismiss = it },
                    onDismiss = close,
                )
            }
        }

        AnimatedVisibility(visible = chrome && current != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            val item = current ?: return@AnimatedVisibility
            Box(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(dateLine(item.takenAt), color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(timeLine(item.takenAt), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = Color.White) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Slideshow") },
                                leadingIcon = { Icon(Icons.Outlined.Slideshow, null) },
                                onClick = { menu = false; slideshow = true },
                            )
                            item.webViewLink?.let { link ->
                                DropdownMenuItem(
                                    text = { Text(if (item.isGcs) "Open in Cloud Console" else "Open in Google Drive") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                                    onClick = { menu = false; openLink(context, link) },
                                )
                                DropdownMenuItem(
                                    text = { Text(if (item.isGcs) "Copy gs:// path" else "Copy Drive link") },
                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                                    onClick = {
                                        menu = false
                                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                            .setPrimaryClip(ClipData.newPlainText(item.name, if (item.isGcs) item.id else link))
                                    },
                                )
                            }
                            val archived = item.id in vm.archived
                            DropdownMenuItem(
                                text = { Text(if (archived) "Unarchive" else "Archive") },
                                leadingIcon = { Icon(if (archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive, null) },
                                onClick = { menu = false; vm.setArchived(listOf(item.id), !archived) },
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = chrome && current != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            val item = current ?: return@AnimatedVisibility
            val favorite = item.id in vm.favorites
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))))
                    .navigationBarsPadding()
                    .padding(top = 18.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ViewerAction(Icons.Outlined.Share, "Share") { vm.share(listOf(item)) }
                ViewerAction(if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, if (favorite) "Favorited" else "Favorite") {
                    vm.setFavorite(listOf(item.id), !favorite)
                }
                ViewerAction(Icons.Outlined.Info, "Info") { showInfo = true }
                ViewerAction(Icons.Outlined.CloudDownload, "Save") { vm.save(listOf(item)) }
            }
        }
    }

    if (showInfo && current != null) {
        ModalBottomSheet(onDismissRequest = { showInfo = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            InfoSheet(vm, current)
        }
    }
}

@Composable
private fun ViewerAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick) { Icon(icon, label, tint = Color.White) }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

/** Pinch and double-tap zoom, pan within the photo, swipe down to close. */
@Composable
private fun ZoomableImage(
    vm: AppViewModel,
    item: Media,
    onTap: () -> Unit,
    onZoomed: (Boolean) -> Unit,
    onDismissProgress: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var content by remember { mutableStateOf(Size.Unspecified) }
    var wantOriginal by remember { mutableStateOf(item.isGif) }
    val currentOnZoomed by rememberUpdatedState(onZoomed)

    LaunchedEffect(scale > 1.01f) { currentOnZoomed(scale > 1.01f) }
    LaunchedEffect(scale) { if (scale > 1.8f) wantOriginal = true }

    // The fitted picture's size on screen, so panning stops at its edges rather than the screen's.
    fun fitted(): Size {
        val b = Size(box.width.toFloat(), box.height.toFloat())
        val c = content
        if (c == Size.Unspecified || c.width <= 0f || c.height <= 0f) return b
        val k = min(b.width / c.width, b.height / c.height)
        return Size(c.width * k, c.height * k)
    }

    fun clamp(o: Offset, s: Float): Offset {
        val f = fitted()
        val maxX = max(0f, (f.width * s - box.width) / 2f)
        val maxY = max(0f, (f.height * s - box.height) / 2f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    fun animateTo(targetScale: Float, targetOffset: Offset) {
        val fromScale = scale
        val fromOffset = offset
        scope.launch {
            animate(0f, 1f) { t, _ ->
                scale = fromScale + (targetScale - fromScale) * t
                offset = fromOffset + (targetOffset - fromOffset) * t
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tap ->
                        if (scale > 1.05f) animateTo(1f, Offset.Zero)
                        else {
                            val target = 2.5f
                            val center = Offset(box.width / 2f, box.height / 2f)
                            animateTo(target, clamp((center - tap) * (target - 1f), target))
                        }
                    },
                )
            }
            .pointerInput(item.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var mode = 0 // 0 undecided, 1 zoom/pan, 2 swipe to close, 3 let the pager have it
                    var moved = Offset.Zero
                    val slop = viewConfiguration.touchSlop
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        val pan = event.calculatePan()
                        if (mode == 0) {
                            moved += pan
                            mode = when {
                                pressed >= 2 -> 1
                                moved.getDistance() < slop -> 0
                                scale > 1.01f -> 1
                                abs(moved.y) > abs(moved.x) * 1.3f -> 2
                                else -> 3
                            }
                        }
                        when (mode) {
                            1 -> {
                                val zoomChange = event.calculateZoom()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val newScale = (scale * zoomChange).coerceIn(1f, 6f)
                                if (centroid != Offset.Unspecified) {
                                    val center = Offset(box.width / 2f, box.height / 2f)
                                    val under = (centroid - center - offset) / scale
                                    offset = clamp(centroid + pan - center - under * newScale, newScale)
                                }
                                scale = newScale
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                            2 -> {
                                dragY += pan.y
                                onDismissProgress((abs(dragY) / (box.height / 2f)).coerceIn(0f, 1f))
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (mode == 2) {
                        if (abs(dragY) > box.height * 0.16f) onDismiss()
                        else scope.launch {
                            val from = dragY
                            animate(from, 0f) { v, _ ->
                                dragY = v
                                onDismissProgress((abs(v) / (box.height / 2f)).coerceIn(0f, 1f))
                            }
                        }
                    }
                    if (mode == 1 && scale < 1.02f) animateTo(1f, Offset.Zero)
                }
            },
    ) {
        val screenPx = max(constraints.maxWidth, constraints.maxHeight)
        val px = when {
            screenPx <= 1280 -> 1280
            screenPx <= 1920 -> 1920
            else -> 2560
        }
        val transform = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offset.x
            translationY = offset.y + dragY
        }
        // The viewer keeps the list it was opened with; the library's copy has the newest thumbnail link.
        val large = remember(item.id, vm.index, px) {
            MediaImages.large(context, vm.newest(item), px, placeholderPx = MediaImages.gridPx)
        }
        AsyncImage(
            model = large,
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = transform,
            onSuccess = { content = it.painter.intrinsicSize },
            // The link has run out and the folder isn't read again yet: the original needs none.
            onError = { wantOriginal = true },
        )
        if (wantOriginal) {
            val original = remember(item.id) { MediaImages.original(context, vm.mediaUrl(item), item, 4096) }
            AsyncImage(model = original, contentDescription = null, contentScale = ContentScale.Fit, modifier = transform)
        }
    }
}


@AndroidOptIn(UnstableApi::class)
@Composable
private fun rememberPlayer(context: Context): ExoPlayer {
    val player = remember {
        val source = DefaultMediaSourceFactory(OkHttpDataSource.Factory(context.services.http))
        ExoPlayer.Builder(context).setMediaSourceFactory(source)
            .setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
            .build().apply { repeatMode = Player.REPEAT_MODE_OFF }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    // Only music plays on in the background; it has the media controls to stop it.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    return player
}

@AndroidOptIn(UnstableApi::class)
@Composable
private fun VideoPage(vm: AppViewModel, item: Media, player: ExoPlayer, active: Boolean, onPlaying: (Boolean) -> Unit, onChrome: (Boolean) -> Unit, onTap: () -> Unit) {
    val context = LocalContext.current
    var error by remember(item.id) { mutableStateOf<String?>(null) }
    DisposableEffect(player, active) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                error = "This video can't be played here."
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = onPlaying(isPlaying)
        }
        if (active) player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            if (active) onPlaying(false)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val thumb = remember(item.id, vm.index) { MediaImages.thumb(context, vm.newest(item), 1280) }
        if (!active || error != null) {
            AsyncImage(thumb, item.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onTap() } })
            if (error == null) Icon(Icons.Filled.PlayCircle, null, Modifier.size(64.dp), tint = Color.White.copy(alpha = 0.9f))
        } else {
            val currentOnChrome by rememberUpdatedState(onChrome)
            AndroidView(
                factory = {
                    PlayerView(it).apply {
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility -> currentOnChrome(visibility == View.VISIBLE) })
                    }
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 64.dp),
            )
        }
        error?.let {
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(it, color = Color.White, style = MaterialTheme.typography.titleSmall)
                item.webViewLink?.let { link -> TextButton(onClick = { openLink(context, link) }) { Text(if (item.isGcs) "Open in Cloud Console" else "Open in Google Drive", color = Coral) } }
            }
        }
    }
}

@Composable
private fun InfoSheet(vm: AppViewModel, photo: Media) {
    val context = LocalContext.current
    // Cloud Storage photos carry no metadata of their own until their EXIF is read.
    var item by remember(photo.id) { mutableStateOf(photo) }
    LaunchedEffect(photo.id) { item = vm.details(photo) }
    val folderPath = vm.folderPathOf(item)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
        Text(fullDate(item.takenAt), style = MaterialTheme.typography.titleLarge)
        Text(
            timeLine(item.takenAt) + when (item.dateSource) {
                DateSource.Camera -> ""
                DateSource.FileName -> " · date from the file name"
                DateSource.Drive -> if (item.isGcs) " · date from the upload" else " · date from Google Drive"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        item.description?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(Modifier.height(16.dp))
        Text("Details", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val dims = if (item.width > 0 && item.height > 0) "${item.width} × ${item.height}" else null
        val megapixels = if (!item.isVideo && item.width > 0) "%.1f MP".format(Locale.getDefault(), item.width * item.height / 1_000_000f) else null
        val duration = if (item.isVideo && item.durationMs > 0) formatDuration(item.durationMs) else null
        InfoRow(
            if (item.isVideo) Icons.Outlined.Movie else Icons.Outlined.Image,
            item.name,
            listOfNotNull(megapixels, dims, duration, item.size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }).joinToString(" · "),
        )
        item.camera?.let { camera ->
            val exposure = item.exposureTime?.let { if (it >= 1f) "%.1fs".format(it) else "1/${(1f / it).roundToInt()}" }
            val settings = listOfNotNull(
                item.aperture?.let { "ƒ/%.1f".format(Locale.US, it) },
                exposure,
                item.focalLength?.let { "%.1f mm".format(Locale.US, it) },
                item.iso?.let { "ISO $it" },
            ).joinToString(" · ")
            InfoRow(Icons.Outlined.CameraAlt, camera, settings)
        }
        if (item.hasLocation) {
            val lat = item.latitude!!
            val lng = item.longitude!!
            InfoRow(Icons.Outlined.Place, "%.5f, %.5f".format(Locale.US, lat, lng), "Open in Maps") {
                val uri = Uri.parse("geo:$lat,$lng?q=$lat,$lng")
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: ActivityNotFoundException) {
                    openLink(context, "https://maps.google.com/?q=$lat,$lng")
                }
            }
        }
        InfoRow(Icons.Outlined.Folder, folderPath.ifEmpty { "Google Drive" }, if (item.isGcs) "In Cloud Storage" else "In Google Drive")
        InfoRow(Icons.Outlined.CalendarMonth, if (item.isGcs) "Uploaded" else "Added to Drive", dateTime(item.createdAt))
    }
}

@Composable
private fun InfoRow(icon: ImageVector, title: String, subtitle: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.pointerInput(Unit) { detectTapGestures { onClick() } } else Modifier)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = if (onClick != null) ColorSchemeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Hides the status and navigation bars while the viewer's controls are hidden. */
@Composable
private fun SystemBars(visible: Boolean) {
    val view = LocalView.current
    // Light screens need dark bar icons back once the black viewer closes.
    val lightApp = !isSystemInDarkTheme()
    DisposableEffect(visible, lightApp) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) controller?.show(WindowInsetsCompat.Type.systemBars()) else controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            controller?.isAppearanceLightStatusBars = lightApp
            controller?.isAppearanceLightNavigationBars = lightApp
        }
    }
}

fun openLink(context: Context, link: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
    } catch (_: ActivityNotFoundException) {
    }
}

private fun zoned(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
private fun dateLine(millis: Long) = zoned(millis).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
private fun fullDate(millis: Long) = zoned(millis).format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault()))
private fun timeLine(millis: Long) = zoned(millis).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
private fun dateTime(millis: Long) = zoned(millis).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
