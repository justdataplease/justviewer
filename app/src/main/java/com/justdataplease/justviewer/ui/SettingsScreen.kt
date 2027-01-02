@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalCoilApi::class)

package com.justdataplease.justviewer.ui

import android.accounts.AccountManager
import android.app.Activity
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.justdataplease.justviewer.AppViewModel
import com.justdataplease.justviewer.BuildConfig
import com.justdataplease.justviewer.Route
import com.justdataplease.justviewer.drive.Access
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val PRIVACY_POLICY = "https://justdataplease.com/apps/justphotoviewer/privacy.html"

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var cacheBytes by remember { mutableLongStateOf(-1L) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var licenses by remember { mutableStateOf(false) }
    var languages by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) { languages = runCatching { vm.music.translator.downloaded() }.getOrDefault(emptyList()) }
    LaunchedEffect(Unit) { cacheBytes = withContext(Dispatchers.IO) { context.imageLoader.diskCache?.size ?: 0L } }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val name = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (result.resultCode == Activity.RESULT_OK && name != null) vm.switchAccount(name)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Settings") },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()) {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(vm, 48.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(vm.user?.name?.ifBlank { null } ?: if (vm.user == null) "Not signed in" else "Google account", style = MaterialTheme.typography.titleMedium)
                        Text(vm.user?.email ?: "Sign in for photos and music in Google Drive", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (vm.linkMode || vm.user == null) OutlinedButton(onClick = { vm.connect(Access.Drive) }, enabled = !vm.connecting, shape = ControlShape) {
                        Text("Sign in")
                    } else if (!vm.demo) OutlinedButton(
                        onClick = {
                            chooser.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null))
                        },
                        shape = ControlShape,
                    ) { Text("Switch account") }
                    if (vm.user != null) OutlinedButton(onClick = { confirmDisconnect = true }, shape = ControlShape) {
                        Text(if (vm.demo) "Leave sample library" else if (vm.linkMode) "Leave link" else "Disconnect")
                    }
                }
            }

            val folder = vm.folder
            vm.authError?.let { Text(it, Modifier.padding(start = 4.dp, top = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (vm.user != null) SectionTitle("Library")
            if (vm.user != null) Panel {
                SettingRow(
                    if (folder?.isGcs == true) Icons.Outlined.Cloud else Icons.Outlined.Folder,
                    if (folder?.isGcs == true) folder.id.removePrefix("gs://").trimEnd('/') else folder?.name ?: "No folder",
                    if (folder?.isGcs == true) "The Cloud Storage folder this gallery shows" else "The Drive folder this gallery shows",
                    if (folder == null) "Choose" else "Change",
                ) { vm.chooseFolder() }
                SwitchRow(
                    Icons.Outlined.GridView, "Include subfolders",
                    "Show photos from every folder inside it; subfolders also become albums",
                    vm.includeSubfolders, vm::changeIncludeSubfolders,
                )
                val scanned = vm.index?.takeIf { it.complete }?.let { maxOf(it.scannedAt, vm.checkedAt) }
                if (folder != null) SettingRow(
                    Icons.Outlined.Photo,
                    when {
                        vm.reading -> "Reading the folder…"
                        vm.scanning -> "Checking for new photos…"
                        else -> "Check for new photos"
                    },
                    scanned?.let(::lastChecked) ?: when {
                        vm.reading -> "${java.text.NumberFormat.getIntegerInstance().format(vm.scanFound)} found so far"
                        vm.index != null -> "Only part of the folder was read"
                        else -> "Not read yet"
                    },
                    if (vm.scanning) null else "Check",
                ) { vm.refresh() }
                if (vm.storageAllowed || folder?.isGcs == true) SwitchRow(
                    Icons.Outlined.CameraAlt, "Read photo details",
                    if (vm.detailsTotal > 0) "Reading ${vm.detailsDone} of ${vm.detailsTotal} Cloud Storage photos…"
                    else "Dates, cameras and places from Cloud Storage JPEGs, on Wi-Fi: about 96 KB per photo, once",
                    vm.readPhotoDetails, vm::changeReadPhotoDetails,
                )
            }

            SectionTitle("Music")
            Panel { MusicSettings(vm) }

            if (!vm.demo) {
                SectionTitle("Google access")
                Panel {
                    SettingRow(
                        Icons.Outlined.Folder, "Google Drive",
                        if (vm.driveAllowed) "Read-only access allowed" else "Not connected",
                        if (vm.driveAllowed) "" else "Connect",
                    ) { vm.connect(Access.Drive) }
                    SettingRow(
                        Icons.Outlined.Cloud, "Cloud Storage",
                        when {
                            !vm.storageAllowed -> "Only public buckets until you allow access"
                            !vm.projectsAllowed -> "Read-only access allowed, without your project list"
                            else -> "Read-only access allowed, with your project list"
                        },
                        if (vm.storageAllowed && vm.projectsAllowed) "" else "Allow",
                    ) { vm.connect(Access.Storage) }
                    SettingRow(
                        Icons.Outlined.Key, "Your own Google Cloud project",
                        if (vm.ownClient != null) "Signing in through your project, not DriveViewer's" else "Sign in without giving DriveViewer's project access",
                        if (vm.ownClient != null) "Change" else "Set up",
                    ) { vm.push(Route.OwnProject) }
                    SettingRow(
                        Icons.Outlined.Link, "Shared link",
                        "Open a shared Drive folder or a public bucket, no sign-in",
                        "Open",
                    ) { vm.push(Route.SharedLink()) }
                }
            }

            SectionTitle("On this phone")
            Panel {
                SettingRow(
                    Icons.Outlined.Photo, "Thumbnail cache",
                    if (cacheBytes < 0) "Measuring…" else Formatter.formatShortFileSize(context, cacheBytes) + " of photo previews kept for fast scrolling",
                    "Clear",
                ) {
                    scope.launch {
                        withContext(Dispatchers.IO) { context.imageLoader.diskCache?.clear() }
                        context.imageLoader.memoryCache?.clear()
                        cacheBytes = 0
                        vm.message = "Thumbnail cache cleared"
                    }
                }
                if (languages.isNotEmpty()) SettingRow(
                    Icons.Outlined.Translate, "Languages for lyrics",
                    languages.joinToString { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) } + ", about ${languages.size * 45} MB",
                    "Remove",
                ) {
                    scope.launch {
                        runCatching { vm.music.translator.removeDownloaded() }
                        languages = emptyList()
                    }
                }
                Text(
                    "Favorites (${vm.favorites.size}) and Archive (${vm.archived.size}) are kept on this phone only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 40.dp, top = 4.dp),
                )
            }

            SectionTitle("Privacy")
            Panel {
                Row {
                    Icon(Icons.Outlined.Lock, null, tint = ColorSchemeAccent)
                    Spacer(Modifier.width(16.dp))
                    Text(
                        "DriveViewer asks Google only for read-only access to Drive and Cloud Storage, and for your Cloud project names. It never uploads, changes, moves " +
                            "or deletes your files. Cloud photos and music go straight from Google to this phone. Lyrics are translated on the phone by Google's ML Kit, " +
                            "which sends Google usage figures but never the lyrics.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { runCatching { uriHandler.openUri(PRIVACY_POLICY) } }) { Text("Privacy policy", color = ColorSchemeAccent) }
                }
            }

            SectionTitle("About")
            Panel {
                SettingRow(Icons.Outlined.CheckCircle, "DriveViewer ${BuildConfig.VERSION_NAME}", "with ♥ by justdataplease.com", "Licenses") { licenses = true }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDisconnect) AlertDialog(
        onDismissRequest = { confirmDisconnect = false },
        title = { Text(if (vm.demo) "Leave the sample library?" else if (vm.linkMode) "Leave this shared link?" else "Disconnect your Google account?") },
        text = {
            Text(
                when {
                    vm.demo -> "This also stops playback and clears the music library on this phone."
                    vm.linkMode -> "DriveViewer forgets the link and removes its cached libraries, music, thumbnails, favorites and archive from this phone."
                    else -> "DriveViewer gives back its Google Drive and Cloud Storage access and removes recent folders, cached libraries, music, thumbnails, favorites and archive from this phone. Nothing in Drive or Cloud Storage changes."
                },
            )
        },
        confirmButton = { TextButton(onClick = { confirmDisconnect = false; vm.disconnect() }) { Text(if (vm.demo || vm.linkMode) "Leave" else "Disconnect") } },
        dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } },
    )
    if (licenses) LicensesDialog { licenses = false }
}

@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val font = remember { runCatching { context.assets.open("licenses/albert-sans-OFL.txt").bufferedReader().readText() }.getOrDefault("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open-source licenses") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                listOf(
                    "AndroidX, Jetpack Compose and Media3 (ExoPlayer)" to "Apache License 2.0 · The Android Open Source Project",
                    "Coil" to "Apache License 2.0 · Coil Contributors",
                    "OkHttp" to "Apache License 2.0 · Square, Inc.",
                    "Kotlin and kotlinx.coroutines" to "Apache License 2.0 · JetBrains s.r.o.",
                    "Google Play services Auth" to "Android Software Development Kit License · Google",
                    "ML Kit Translation and Language ID" to "ML Kit Terms of Service · Google",
                    "Albert Sans" to "SIL Open Font License 1.1 · The Albert Sans Project Authors",
                ).forEach { (name, license) ->
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text(license, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                }
                Text("Apache License 2.0: https://www.apache.org/licenses/LICENSE-2.0", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                Text(
                    "Google Translate powers the translation of lyrics: https://cloud.google.com/translate\n\nTHIS SERVICE MAY CONTAIN TRANSLATIONS POWERED BY GOOGLE. " +
                        "GOOGLE DISCLAIMS ALL WARRANTIES RELATED TO THE TRANSLATIONS, EXPRESS OR IMPLIED, INCLUDING ANY WARRANTIES OF ACCURACY, RELIABILITY, " +
                        "AND ANY IMPLIED WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                Text(font, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
internal fun Panel(content: @Composable () -> Unit) {
    Surface(shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, subtitle: String, action: String?, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            action == null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = ColorSchemeAccent)
            action.isNotEmpty() -> TextButton(onClick = onAction) { Text(action, color = ColorSchemeAccent) }
        }
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary))
    }
}

/** Under a minute, Android says "0 minutes ago". */
private fun lastChecked(at: Long): String =
    if (System.currentTimeMillis() - at < DateUtils.MINUTE_IN_MILLIS) "Last checked just now"
    else "Last checked " + DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)

@Composable
private fun MusicSettings(vm: AppViewModel) {
    val music = vm.music
    val folder = music.root
    val device = rememberDevicePicker(vm)
    var choose by remember { mutableStateOf(false) }
    SettingRow(folder?.icon ?: Icons.Outlined.Folder, folder?.name ?: "No folder", "The folder your music is in", if (folder == null) "Choose" else "Change") { choose = true }
    if (folder != null) SettingRow(
        Icons.Outlined.LibraryMusic, if (music.scanning) "Checking for new music…" else "Check for new music",
        // The list is only opened with Music, and so is the time of its last check.
        if (music.checkedAt > 0) lastChecked(music.checkedAt) else "In “${folder.name}” and its subfolders",
        if (music.scanning) null else "Check",
    ) { music.refresh() }
    if (folder != null && !folder.isDevice) SwitchRow(
        Icons.Outlined.MusicNote, "Read track details", "Titles, artists and covers of the tracks on screen, on Wi-Fi. They're also read when a track plays",
        music.details, music::changeDetails,
    )
    SwitchRow(
        Icons.Outlined.Lyrics, "Always show lyrics", "The player opens with the lyrics when a track has them. Off: with the cover",
        vm.showLyrics, vm::changeShowLyrics,
    )
    var languages by remember { mutableStateOf(false) }
    Box {
        SettingRow(
            Icons.Outlined.Translate, "Translate lyrics with Google", "To English or Greek, under each line. It works on the phone itself, also offline",
            vm.lyricsIn?.label ?: "Off",
        ) { languages = true }
        Box(Modifier.align(Alignment.BottomEnd)) { TranslateMenu(vm, languages) { languages = false } }
    }
    if (choose) MusicFolderSheet(vm, device) { choose = false }
}

/** First screen: connect Google Drive. */
@Composable
fun WelcomeScreen(vm: AppViewModel) {
    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            BrandTile(76.dp)
            Spacer(Modifier.height(22.dp))
            Text("DriveViewer", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "Browse your photos and play music by folder.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            Feature(Icons.Outlined.Folder, "Pick a folder or a bucket", "Any Google Drive folder or Cloud Storage path: its photos and videos fill a timeline, its subfolders become albums.")
            Feature(Icons.Outlined.LibraryMusic, "Play music by folder", "Use your device, Drive or Cloud Storage. Shuffle includes every subfolder.")
            Feature(Icons.Outlined.Lock, "Read-only", "DriveViewer never changes, moves or deletes anything in Drive or Cloud Storage.")
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = { vm.connect(Access.Drive) },
                enabled = !vm.connecting,
                shape = ControlShape,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                if (vm.connecting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Text("Connect Google Drive")
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { vm.connect(Access.Storage) },
                enabled = !vm.connecting,
                shape = ControlShape,
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                Icon(Icons.Outlined.Cloud, null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Open Google Cloud Storage")
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { vm.openSection(music = true) }, shape = ControlShape, modifier = Modifier.fillMaxWidth().height(54.dp)) {
                Icon(Icons.Outlined.LibraryMusic, null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Music folders")
            }
            vm.authError?.let {
                Spacer(Modifier.height(14.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            if (vm.ownClient != null) {
                Spacer(Modifier.height(10.dp))
                Text("Signs in through your own Google Cloud project.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(28.dp))
            Text(
                "Rather not give DriveViewer access?",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp),
            )
            Surface(shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
                Column {
                    OptionRow(Icons.Outlined.Link, "Open a shared link", "Drive folder or public bucket, no sign-in") { vm.push(Route.SharedLink()) }
                    HorizontalDivider(Modifier.padding(start = 66.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    OptionRow(Icons.Outlined.Key, "Use your own Google Cloud project", "Access goes to your project, not ours") { vm.push(Route.OwnProject) }
                }
            }
            if (BuildConfig.DEBUG) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = vm::startDemo) { Text("Try with sample photos", color = ColorSchemeAccent) }
            }
        }
    }
}

/** One of the welcome screen's ways in without DriveViewer's Google access. */
@Composable
private fun OptionRow(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(36.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Feature(icon: ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = ColorSchemeAccent) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
