package com.justdataplease.justviewer

import android.content.ActivityNotFoundException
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.justdataplease.justviewer.ads.Ads
import com.justdataplease.justviewer.billing.RemoveAds
import com.justdataplease.justviewer.ui.AlbumScreen
import com.justdataplease.justviewer.ui.ColorSchemeAccent
import com.justdataplease.justviewer.ui.FolderPickerScreen
import com.justdataplease.justviewer.ui.HomeScreen
import com.justdataplease.justviewer.ui.OwnProjectScreen
import com.justdataplease.justviewer.ui.RemoveAdsScreen
import com.justdataplease.justviewer.ui.SettingsScreen
import com.justdataplease.justviewer.ui.SharedLinkScreen
import com.justdataplease.justviewer.ui.ViewerScreen
import com.justdataplease.justviewer.ui.ViewerTheme
import com.justdataplease.justviewer.ui.WelcomeScreen
import com.justdataplease.justviewer.ui.findActivity
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private lateinit var removeAds: RemoveAds

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        removeAds = RemoveAds(this, services.prefs)
        removeAds.connect()
        // Ads for the free version; none once Remove ads is confirmed
        // (and back again only if Play reports it refunded).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                removeAds.owned.collect { owned -> Ads.start(this@MainActivity, adsRemoved = owned) }
            }
        }
        // adb shell am start -n com.justdataplease.justviewer/.MainActivity --ez demo true
        if (savedInstanceState == null && intent?.getBooleanExtra("demo", false) == true && !vm.demo) vm.startDemo()
        setContent { ViewerTheme { App(vm, removeAds, onExit = ::finish) } }
    }

    override fun onResume() {
        super.onResume()
        // A purchase made or refunded elsewhere shows up here.
        removeAds.refresh()
        vm.onResumed()
    }

    override fun onDestroy() {
        // Each activity (a theme change makes a new one) connects its own.
        removeAds.endConnection()
        super.onDestroy()
    }
}

@Composable
private fun App(vm: AppViewModel, removeAds: RemoveAds, onExit: () -> Unit) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val adsRemoved by removeAds.owned.collectAsStateWithLifecycle()
    val adCards by Ads.cards.collectAsStateWithLifecycle()
    val adChoices by Ads.privacyOptions.collectAsStateWithLifecycle()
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

    // Closing a photo or leaving an album is the natural break for a full-screen ad (at most one per five minutes).
    val shown = remember { arrayOf<Route?>(null) }
    LaunchedEffect(vm.route) {
        val from = shown[0]
        shown[0] = vm.route
        val to = vm.route
        if ((from is Route.Viewer && to !is Route.Viewer) || (from is Route.AlbumView && to is Route.Home)) Ads.atBreak(activity)
    }

    // A Surface, not a plain background, so text without its own colour follows the theme (the welcome title was black in dark mode).
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.fillMaxSize()) {
        val route = vm.route
        key(vm.routes.size, route::class) {
            when (route) {
                Route.Welcome -> WelcomeScreen(vm)
                Route.Home -> HomeScreen(
                    vm,
                    ad = if (adsRemoved) null else adCards.firstOrNull(),
                    onRemoveAds = { vm.push(Route.RemoveAds) },
                )
                is Route.Picker -> FolderPickerScreen(vm, route.firstRun, route.cloudStorage) { if (!vm.back()) onExit() }
                is Route.AlbumView -> AlbumScreen(vm, route)
                Route.Settings -> SettingsScreen(
                    vm,
                    adsRemoved = adsRemoved,
                    adChoices = adChoices,
                    onRemoveAds = { vm.push(Route.RemoveAds) },
                    onAdChoices = { Ads.showPrivacyOptions(activity) },
                )
                Route.RemoveAds -> RemoveAdsScreen(removeAds) { vm.back() }
                Route.SharedLink -> SharedLinkScreen(vm)
                Route.OwnProject -> OwnProjectScreen(vm)
                is Route.Viewer -> ViewerScreen(vm, route.items, route.start, route.slideshow) { vm.closeViewer(it) }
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
                        if (total > 0) "${Formatter.formatShortFileSize(context, vm.transferDone)} of ${Formatter.formatShortFileSize(context, total)} from Google Drive"
                        else "Downloading from Google Drive",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = { TextButton(onClick = vm::cancelTransfer) { Text("Cancel") } },
        )
    }
}
