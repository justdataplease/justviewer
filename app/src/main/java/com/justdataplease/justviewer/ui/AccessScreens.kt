@file:OptIn(ExperimentalMaterial3Api::class)

package com.justdataplease.justviewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.justdataplease.justviewer.AppViewModel

private const val SHARE_HELP = "https://support.google.com/drive/answer/2494822"
private const val PUBLIC_BUCKET_HELP = "https://cloud.google.com/storage/docs/access-control/making-data-public"

/** Opens a Drive folder shared with "Anyone with the link", or a public bucket, without signing in. */
@Composable
fun SharedLinkScreen(vm: AppViewModel) {
    var link by rememberSaveable { mutableStateOf("") }
    // The gallery opens behind the keyboard otherwise.
    val keyboard = LocalSoftwareKeyboardController.current
    val open = { keyboard?.hide(); vm.openLink(link) }
    GuideScaffold(vm, "Open a shared link") {
        Text(
            "See a folder without signing in. JustPhotoViewer gets no access to your Google account.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = link,
            onValueChange = { link = it; vm.linkError = null },
            label = { Text("Drive folder link or gs:// path") },
            singleLine = true,
            isError = vm.linkError != null,
            supportingText = vm.linkError?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { open() }),
            shape = ControlShape,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        WideButton(if (vm.openingLink) null else "Open", enabled = link.isNotBlank() && !vm.openingLink, onClick = open)

        GuideTitle("Google Drive")
        Panel {
            Step(1, "In Google Drive, open the folder's ⋮ menu › Share › Share.")
            Step(2, "Under General access, pick Anyone with the link.")
            Step(3, "Tap Copy link and paste it above.")
            HelpLink("How sharing works", SHARE_HELP)
        }
        GuideTitle("Cloud Storage")
        Panel {
            Step(1, "In the Cloud Console, open the bucket › Permissions › Grant access.")
            Step(2, "Add allUsers with the role Storage Object Viewer.")
            Step(3, "Paste gs://bucket/folder above.")
            HelpLink("Making data public", PUBLIC_BUCKET_HELP)
        }
        Note("Anyone with the link can access these files. To keep a folder private, sign in instead.")
    }
}

/** Signing in through a Google Cloud project the person owns, with their own Desktop app client. */
@Composable
fun OwnProjectScreen(vm: AppViewModel) {
    var id by rememberSaveable { mutableStateOf(vm.ownClient?.id.orEmpty()) }
    var secret by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    GuideScaffold(vm, "Your own Google Cloud project") {
        Text(
            "Sign in through a Google Cloud project you own. Google then gives access to your project, not to JustPhotoViewer's. About 5 minutes, once.",
            style = MaterialTheme.typography.bodyLarge,
        )
        GuideTitle("In Google Cloud")
        Panel {
            Step(1, "Create a project.", "Create project" to "https://console.cloud.google.com/projectcreate")
            Step(2, "Turn on the Google Drive API. For Cloud Storage, also the Cloud Resource Manager API.",
                "Drive API" to "https://console.cloud.google.com/apis/library/drive.googleapis.com",
                "Resource Manager API" to "https://console.cloud.google.com/apis/library/cloudresourcemanager.googleapis.com")
            Step(3, "Open Google Auth Platform › Get started: any app name, your email, audience External.",
                "Get started" to "https://console.cloud.google.com/auth/overview")
            Step(4, "Audience › Publish app, or sign-in ends after 7 days. Google then shows an \"unverified app\" notice once; it's your own app.",
                "Audience" to "https://console.cloud.google.com/auth/audience")
            Step(5, "Clients › Create client › Desktop app. Copy the client ID and the client secret.",
                "Create client" to "https://console.cloud.google.com/auth/clients/create")
        }
        GuideTitle("Paste here")
        Panel {
            OutlinedTextField(
                value = id,
                onValueChange = { id = it; error = null },
                label = { Text("Client ID") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                shape = ControlShape,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = secret,
                onValueChange = { secret = it; error = null },
                label = { Text("Client secret") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                shape = ControlShape,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            WideButton(if (vm.connecting) null else "Save and sign in", enabled = id.isNotBlank() && secret.isNotBlank() && !vm.connecting) {
                error = vm.useOwnClient(id, secret)
            }
            vm.authError?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            if (vm.ownClient != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = vm::stopOwnClient, enabled = !vm.connecting) { Text("Stop using my project", color = ColorSchemeAccent) }
            }
        }
        Note("Sign-in opens in your browser. When it says you're signed in, come back here. The secret stays on this phone.")
    }
}

@Composable
private fun GuideScaffold(vm: AppViewModel, title: String, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text(title) },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).navigationBarsPadding(),
        ) {
            Spacer(Modifier.height(4.dp))
            content()
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Step(n: Int, text: String, vararg links: Pair<String, String>) {
    val uriHandler = LocalUriHandler.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(26.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text("$n", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            // Plain links, flush with the step's text.
            if (links.isNotEmpty()) Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                links.forEach { (label, url) ->
                    Text(
                        "$label ↗",
                        style = MaterialTheme.typography.labelLarge,
                        color = ColorSchemeAccent,
                        modifier = Modifier.clickable { runCatching { uriHandler.openUri(url) } }.padding(vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
private fun HelpLink(label: String, url: String) {
    val uriHandler = LocalUriHandler.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) { Text("$label ↗", color = ColorSchemeAccent) }
    }
}

@Composable
private fun Note(text: String) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, start = 4.dp, end = 4.dp)) {
        Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The screens' main button; a null label shows a spinner. */
@Composable
private fun WideButton(label: String?, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        if (label == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        else Text(label)
    }
}
