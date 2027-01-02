@file:OptIn(ExperimentalMaterial3Api::class)

package com.justdataplease.justviewer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.justdataplease.justviewer.AppViewModel
import com.justdataplease.justviewer.R
import com.justdataplease.justviewer.music.LyricLine
import com.justdataplease.justviewer.music.Lyrics
import com.justdataplease.justviewer.music.LyricsIn
import com.justdataplease.justviewer.music.LyricsTranslator
import com.justdataplease.justviewer.music.MusicFile
import com.justdataplease.justviewer.music.MusicState
import com.justdataplease.justviewer.music.Translated
import com.justdataplease.justviewer.online
import com.justdataplease.justviewer.unmetered
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun NowPlaying(vm: AppViewModel, collapse: () -> Unit) {
    val music = vm.music
    val player = music.playback
    val song = player.current
    if (song == null) {
        // Stopped from outside the app.
        LaunchedEffect(Unit) { collapse() }
        return
    }
    val tags = music.tags[song.file.key]
    var queue by remember { mutableStateOf(false) }
    // The button counts until the player is closed; the setting decides how it opens.
    var showLyrics by remember { mutableStateOf(vm.showLyrics) }
    val lyrics = song.lyrics.takeIf { showLyrics }
    // Kept here so turning the phone or a look at the cover doesn't lose the place.
    val lines = remember(song.file.key) { LazyListState() }
    val follow = remember(song.file.key) { mutableStateOf(true) }
    var position by remember(song.file.key) { mutableLongStateOf(player.position()) }
    LaunchedEffect(song.file.key) {
        while (true) {
            position = player.position()
            delay(300)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = collapse) { Icon(Icons.Filled.KeyboardArrowDown, "Minimize") } },
                title = {
                    Column {
                        Text("Now playing", style = MaterialTheme.typography.titleMedium)
                        Text("${player.index + 1} of ${player.queue.size}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    if (lyrics != null) TranslateButton(vm)
                    IconToggleButton(checked = lyrics != null, enabled = song.lyrics != null, onCheckedChange = { showLyrics = it }) {
                        Icon(Icons.Filled.Lyrics, if (song.lyrics != null) "Lyrics" else "No lyrics",
                            tint = if (lyrics != null) ColorSchemeAccent else LocalContentColor.current)
                    }
                    IconButton(onClick = { queue = true }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Play queue") }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val wide = maxWidth > maxHeight
            val media: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier.padding(20.dp), contentAlignment = Alignment.Center) {
                    if (lyrics != null) LyricsView(music, lyrics, song.translations[vm.lyricsIn?.code], vm.lyricsIn, position, lines, follow) {
                        player.seek(it)
                        position = it
                    }
                    else Cover(music, song, Modifier.aspectRatio(1f))
                }
            }
            val controls: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tags?.title ?: song.file.stem, style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text(song.subtitle(music), style = MaterialTheme.typography.bodyLarge, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    if (player.failed) Text("Couldn't play this track. Retry or skip to the next one.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    if (player.buffering) LinearProgressIndicator(Modifier.fillMaxWidth(), color = ColorSchemeAccent)
                    val duration = tags?.duration ?: 0L
                    var dragging by remember(song.file.key) { mutableStateOf<Float?>(null) }
                    val progress = dragging ?: position.toFloat()
                    Slider(
                        value = progress.coerceIn(0f, duration.toFloat()), onValueChange = { dragging = it },
                        onValueChangeFinished = { dragging?.let { player.seek(it.toLong()) }; dragging = null },
                        enabled = duration > 0, valueRange = 0f..maxOf(duration.toFloat(), 1f),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatDuration(progress.toLong()), style = MaterialTheme.typography.labelMedium)
                        Text(if (duration > 0) formatDuration(duration) else "–:––", style = MaterialTheme.typography.labelMedium)
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = player::cycleRepeat) {
                            when (player.repeatMode) {
                                Player.REPEAT_MODE_ONE -> Icon(Icons.Filled.RepeatOne, "Repeat one", tint = ColorSchemeAccent)
                                Player.REPEAT_MODE_ALL -> Icon(Icons.Filled.Repeat, "Repeat all", tint = ColorSchemeAccent)
                                else -> Icon(Icons.Filled.Repeat, "Repeat off", tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                        IconButton(onClick = player::previous) { Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(32.dp)) }
                        FilledIconButton(onClick = player::toggle, modifier = Modifier.size(64.dp)) { PlayIcon(player.playing) }
                        IconButton(onClick = player::next, enabled = player.canGoNext) {
                            Icon(Icons.Filled.SkipNext, "Next", Modifier.size(32.dp))
                        }
                        IconButton(onClick = { player.stop(); collapse() }) {
                            Icon(Icons.Filled.Stop, "Stop playback", Modifier.size(32.dp))
                        }
                    }
                }
            }
            if (wide) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                media(Modifier.weight(1f).fillMaxHeight())
                controls(Modifier.weight(1f))
            } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                media(Modifier.weight(1f).fillMaxWidth())
                controls(Modifier.fillMaxWidth())
            }
        }
    }
    if (queue) ModalBottomSheet(onDismissRequest = { queue = false }) {
        Text("Play queue", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.titleLarge)
        LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = player.index)) {
            itemsIndexed(player.queue, key = { _, it -> it.file.key }) { i, item ->
                SongRow(music, item) { player.select(i); queue = false }
            }
        }
    }
}

@Composable
private fun TranslateButton(vm: AppViewModel) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(Icons.Filled.Translate, "Translate with Google", tint = if (vm.lyricsIn != null) ColorSchemeAccent else LocalContentColor.current)
        }
        TranslateMenu(vm, menu) { menu = false }
    }
}

/** The languages lyrics can be read in; also in Settings. */
@Composable
internal fun TranslateMenu(vm: AppViewModel, open: Boolean, close: () -> Unit) = DropdownMenu(open, close) {
    Text("Translate with Google", Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (language in listOf(null) + LyricsIn.entries) DropdownMenuItem(
        text = { Text(language?.label ?: "Off") },
        trailingIcon = { if (vm.lyricsIn == language) Icon(Icons.Filled.Check, "Selected", tint = ColorSchemeAccent) },
        onClick = { vm.changeLyricsIn(language); close() },
    )
}

@Composable
private fun LyricsView(
    music: MusicState, file: MusicFile, translation: MusicFile?, language: LyricsIn?, position: Long,
    state: LazyListState, following: MutableState<Boolean>, onSeek: (Long) -> Unit,
) {
    val player = music.playback
    var lines by remember(file) { mutableStateOf<List<LyricLine>?>(null) }
    var error by remember(file) { mutableStateOf(false) }
    LaunchedEffect(file) {
        try {
            lines = player.sources.lyrics(file)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
    }
    val text = lines
    // From the file with the translation, which goes before Google's.
    var own by remember(file, translation) { mutableStateOf<List<String?>?>(null) }
    var translated by remember(file, language) { mutableStateOf<Translated?>(null) }
    // Apart from it: the lines stay while another language of the song waits for its download.
    var other by remember(file, language) { mutableStateOf(emptyMap<String, String>()) }
    var tries by remember(file, language) { mutableIntStateOf(0) }
    LaunchedEffect(file, translation, language, text, tries) {
        if (language == null || text.isNullOrEmpty()) return@LaunchedEffect
        if (translation != null) try {
            own = Lyrics.under(text, player.sources.lyrics(translation))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Google's is there when the file can't be read.
        }
        if (own != null) return@LaunchedEffect
        // The line being sung comes first.
        val from = Lyrics.active(text, player.position()).coerceAtLeast(0)
        music.translator.translate(file, text.drop(from) + text.take(from), language).collect {
            translated = it
            if (it is Translated.Ready) other += it.lines
        }
    }
    when {
        error -> Text("Couldn't read ${file.name}")
        text == null -> CircularProgressIndicator()
        text.isEmpty() -> Text("No lyrics in ${file.name}")
        else -> {
            val active = Lyrics.active(text, position)
            val timed = text.first().start != null
            val intro = timed && position < (text.first().start ?: 0)
            // The list follows the song, but leaves the reader alone for a while after a drag.
            val dragged by state.interactionSource.collectIsDraggedAsState()
            var follow by following
            LaunchedEffect(dragged) {
                if (dragged) follow = false
                else if (!follow) {
                    delay(10_000)
                    follow = true
                }
            }
            LaunchedEffect(active, intro, follow) {
                if (follow && (active >= 0 || intro)) state.animateScrollToItem((active - 1).coerceAtLeast(0))
            }
            // Timed lyrics move by themselves, so nobody touches the screen. Plain ones are scrolled by hand.
            KeepScreenOn(timed && player.playing)
            Column {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state) {
                    itemsIndexed(text) { index, line ->
                        val tap = if (line.start == null) Modifier else Modifier.clickable {
                            onSeek(line.start)
                            follow = true
                        }
                        val now = if (index == active) Modifier.semantics { stateDescription = "Current line" } else Modifier
                        val color = when {
                            index == active -> ColorSchemeAccent
                            line.start == null -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Column(Modifier.fillMaxWidth().then(tap).then(now).padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(line.text, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge, color = color)
                            val under = remember(line, other, own) { own.let { if (it != null) it.getOrNull(index) else LyricsTranslator.under(line.text, other) } }
                            if (under != null && language != null) Text(under, textAlign = TextAlign.Center, color = color,
                                style = MaterialTheme.typography.bodyLarge.copy(localeList = LocaleList(language.code)))
                        }
                    }
                }
                if (language != null && own == null) TranslationStatus(translated, other.isNotEmpty(), language) { needed ->
                    music.translator.allow(needed)
                    tries++
                }
            }
        }
    }
}

/** Under the lyrics: what the translation waits for, and whose it is once lines are [shown]. [again] gets the languages to download. */
@Composable
private fun TranslationStatus(state: Translated?, shown: Boolean, language: LyricsIn, again: (List<String>) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (state !is Translated.Ready || !shown) Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun Say(text: String, modifier: Modifier = Modifier) =
                Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (state) {
                null, Translated.Working -> Say("Translating…")
                is Translated.Downloading -> {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = ColorSchemeAccent)
                    Spacer(Modifier.width(10.dp))
                    Say(state.waitingFor?.let { "The download waits for $it…" } ?: "Downloading the language…")
                }
                is Translated.Needs -> {
                    val names = state.languages.joinToString(" and ") { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
                    val data = if (context.online && !context.unmetered) " You're on mobile data." else ""
                    Say("Needs $names, a one-time download of about ${state.languages.size * 35} MB.$data", Modifier.weight(1f))
                    TextButton(onClick = { again(state.languages) }) { Text("Download", color = ColorSchemeAccent) }
                }
                Translated.Unsupported -> Say("Google can't translate the language of these lyrics.")
                Translated.Failed -> {
                    Say("Couldn't translate these lyrics.", Modifier.weight(1f))
                    TextButton(onClick = { again(emptyList()) }) { Text("Try again", color = ColorSchemeAccent) }
                }
                is Translated.Ready -> Say("These lyrics are already in ${language.name}.")
            }
        }
        if (shown) Image(painterResource(R.drawable.google_translate), "Powered by Google Translate", Modifier.padding(vertical = 8.dp))
    }
}
