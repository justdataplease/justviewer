package com.justdataplease.justviewer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.justdataplease.justviewer.ui.AlbumScreen
import com.justdataplease.justviewer.ui.ColorSchemeAccent
import com.justdataplease.justviewer.ui.FolderPickerScreen
import com.justdataplease.justviewer.ui.HomeScreen
import com.justdataplease.justviewer.ui.MusicFolderScreen
import com.justdataplease.justviewer.ui.MusicScreen
import com.justdataplease.justviewer.ui.NowPlaying
import com.justdataplease.justviewer.music.OPEN_MUSIC
import com.justdataplease.justviewer.ui.OwnProjectScreen
import com.justdataplease.justviewer.ui.SectionBar
import com.justdataplease.justviewer.ui.SectionRail
import com.justdataplease.justviewer.ui.SettingsScreen
import com.justdataplease.justviewer.ui.SharedLinkScreen
import com.justdataplease.justviewer.ui.ViewerScreen
import com.justdataplease.justviewer.ui.ViewerTheme
import com.justdataplease.justviewer.ui.WelcomeScreen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // adb shell am start -n com.justdataplease.justviewer/.MainActivity --ez demo true
        if (savedInstanceState == null && intent?.getBooleanExtra("demo", false) == true && !vm.demo) vm.startDemo()
        // Opened again from the recent apps, the old tap on the player's notification no longer counts.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) openMusic(intent)
        setContent { ViewerTheme { App(vm, onExit = ::finish) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openMusic(intent)
    }

    private fun openMusic(intent: Intent) {
        if (intent.action == OPEN_MUSIC) vm.openPlayer()
    }

    override fun onResume() {
        super.onResume()
        vm.onResumed()
    }
}

@Composable
private fun Screen(vm: AppViewModel, route: Route, onExit: () -> Unit) = when (route) {
    Route.Welcome -> WelcomeScreen(vm)
    Route.Home -> HomeScreen(vm)
    is Route.Picker -> FolderPickerScreen(vm, route.firstRun, route.cloudStorage, route.music) { if (!vm.back()) onExit() }
    Route.Music -> MusicScreen(vm)
    is Route.MusicFolder -> MusicFolderScreen(vm, route)
    Route.NowPlaying -> NowPlaying(vm) { vm.back() }
    is Route.AlbumView -> AlbumScreen(vm, route)
    Route.Settings -> SettingsScreen(vm)
    is Route.SharedLink -> SharedLinkScreen(vm)
    Route.OwnProject -> OwnProjectScreen(vm)
    is Route.Viewer -> ViewerScreen(vm, route) { vm.closeViewer(it) }
}

@Composable
private fun App(vm: AppViewModel, onExit: () -> Unit) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { vm.onConsentResult(it.data) }

    LaunchedEffect(vm.consent) {
        val pending = vm.consent ?: return@LaunchedEffect
        vm.consentShown()
        consent.launch(IntentSenderRequest.Builder(pending).build())
    }
    LaunchedEffect(vm.shareIntent) {
        val intent = vm.shareIntent ?: return@LaunchedEffect
        vm.shareIntent = null
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            vm.message = "No app on this phone can share these files."
        }
    }
    LaunchedEffect(vm.message) {
        val text = vm.message ?: return@LaunchedEffect
        vm.message = null
        snackbar.showSnackbar(text)
    }

    BackHandler(enabled = vm.routes.size > 1) { vm.back() }

    // A Surface, not a plain background, so text without its own colour follows the theme (the welcome title was black in dark mode).
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.fillMaxSize()) {
        val route = vm.route
        // Images and Music stay in place in both sections, beside them on a phone held sideways. A photo, the player,
        // Settings and the pickers get the whole screen.
        val sections = vm.routes.size == 1 || route is Route.AlbumView || route is Route.MusicFolder
        val side = LocalConfiguration.current.screenHeightDp < 480
        val insets = WindowInsets.navigationBars.only(if (side) WindowInsetsSides.Start else WindowInsetsSides.Bottom)
        Row {
            if (sections && side) SectionRail(vm)
            Column(Modifier.weight(1f)) {
                Box(Modifier.weight(1f).then(if (sections) Modifier.consumeWindowInsets(insets) else Modifier)) {
                    key(vm.musicOpen, vm.routes.size, (route as? Route.MusicFolder)?.id ?: route::class) { Screen(vm, route, onExit) }
                }
                if (sections && !side) SectionBar(vm)
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
    } }

    vm.transferLabel?.let { label ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(label) },
            text = {
                Column {
                    val total = vm.transferTotal
                    if (total > 0) LinearProgressIndicator(
                        progress = { (vm.transferDone.toFloat() / total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = ColorSchemeAccent,
                    ) else LinearProgressIndicator(Modifier.fillMaxWidth(), color = ColorSchemeAccent)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (total > 0) "${Formatter.formatShortFileSize(context, vm.transferDone)} of ${Formatter.formatShortFileSize(context, total)}"
                        else "Downloading…",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = { TextButton(onClick = vm::cancelTransfer) { Text("Cancel") } },
        )
    }
}
