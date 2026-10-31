@file:OptIn(ExperimentalMaterial3Api::class)

package com.justdataplease.justviewer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.justdataplease.justviewer.billing.RemoveAds

/** Pay once to switch the ads off; or, once paid, a thank-you. */
@Composable
fun RemoveAdsScreen(removeAds: RemoveAds, onBack: () -> Unit) {
    val activity = LocalContext.current.findActivity()
    val owned by removeAds.owned.collectAsStateWithLifecycle()
    val price by removeAds.price.collectAsStateWithLifecycle()
    val status by removeAds.status.collectAsStateWithLifecycle()
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(removeAds) { removeAds.connect() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Remove ads") },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.Favorite, null, Modifier.size(56.dp), tint = ColorSchemeAccent)
                Spacer(Modifier.height(12.dp))
                Text(if (owned) "No more ads. Thank you." else "Pay once. No more ads.", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (owned) "Ads are gone for good, on every phone with this Google account."
                    else "JustPhotoViewer stays free. Remove ads switches them off for good.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

            if (!owned) {
                Spacer(Modifier.height(20.dp))
                Surface(shape = PanelShape, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Once", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                        Text(price ?: "–", style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Benefit("No ads, no full-screen breaks")
                Benefit("Every feature stays the same")
                Benefit("Back on any phone with your Google account")
                Benefit("No subscription")
            }

            Spacer(Modifier.height(28.dp))
            if (!owned) {
                val ready = price != null && status != RemoveAds.Status.Pending
                Button(
                    onClick = { if (!ready || !removeAds.buy(activity)) note = "Google Play can't take the payment right now. Check your connection and try again." },
                    enabled = ready,
                    shape = ControlShape,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) { Text(if (price != null) "Remove ads · $price" else "Remove ads") }
                TextButton(
                    onClick = {
                        note = "Checking with Google Play…"
                        removeAds.refresh { owns -> note = if (owns) "Restored. The ads are gone." else "No purchase found for this Google account." }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Restore purchase", color = ColorSchemeAccent) }
            }
            val message = when {
                note != null -> note
                owned -> null
                status == RemoveAds.Status.Pending -> "Your payment is pending. The ads go as soon as Google Play confirms it."
                status == RemoveAds.Status.Unavailable -> "Google Play isn't reachable on this phone right now."
                else -> null
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) }
            Text(
                "Paid through Google Play, shown in your currency.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 24.dp),
            )
        }
    }
}

@Composable
private fun Benefit(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Check, null, Modifier.size(22.dp), tint = ColorSchemeAccent)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

fun Context.findActivity(): Activity {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    error("No activity")
}
