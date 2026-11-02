package com.justdataplease.justviewer.drive

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import com.justdataplease.justviewer.data.OwnClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.channels.ServerSocketChannel
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** What Google gave the person's own client. */
data class OwnGrant(
    val accessToken: String,
    val refreshToken: String?,
    val scopes: Set<String>,
    val email: String?,
    val name: String?,
    val picture: String?,
)

/** Google no longer accepts the stored refresh token: access was removed, or the project's test sign-in expired. */
class OwnSignInExpired : IOException("Sign in again with your Google Cloud project.")

/**
 * Sign-in through the person's own Google Cloud project, with a Desktop app client: Google's OAuth flow for installed
 * apps. The browser shows Google's consent screen and returns to a one-time server on 127.0.0.1, and the code is
 * exchanged with PKCE. Google then gives access to their project, never to JustPhotoViewer's.
 */
class OwnClientAuth(private val context: Context) {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    /** Opens Google's consent screen in the browser and waits for the answer (cancelling the coroutine gives up). */
    suspend fun signIn(client: OwnClient, scopes: List<String>, account: String?): OwnGrant {
        val server = ServerSocketChannel.open().bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        return server.use {
            val redirect = "http://127.0.0.1:${server.socket().localPort}"
            val verifier = random(48)
            val state = random(16)
            val url = HttpUrl.Builder().scheme("https").host("accounts.google.com").addPathSegments("o/oauth2/v2/auth")
                .addQueryParameter("client_id", client.id)
                .addQueryParameter("redirect_uri", redirect)
                .addQueryParameter("response_type", "code")
                .addQueryParameter("scope", scopes.joinToString(" "))
                .addQueryParameter("code_challenge", challenge(verifier))
                .addQueryParameter("code_challenge_method", "S256")
                .addQueryParameter("state", state)
                // A refresh token every time, so the access lasts after this sign-in.
                .addQueryParameter("access_type", "offline")
                .addQueryParameter("prompt", "consent")
                .addQueryParameter("include_granted_scopes", "true")
                .apply { account?.let { addQueryParameter("login_hint", it) } }
                .build()
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toString())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            // The channel is interruptible: cancelling the coroutine (or the timeout) unblocks accept().
            val code = withTimeoutOrNull(SIGN_IN_MS) { runInterruptible(Dispatchers.IO) { awaitCode(server, state) } }
                ?: throw IOException("Sign-in took too long. Try again.")
            runInterruptible(Dispatchers.IO) {
                val json = post(
                    FormBody.Builder()
                        .add("code", code)
                        .add("client_id", client.id)
                        .add("client_secret", client.secret)
                        .add("redirect_uri", redirect)
                        .add("grant_type", "authorization_code")
                        .add("code_verifier", verifier)
                        .build(),
                )
                val idToken = json.optString("id_token").ifEmpty { null }?.let(::claims)
                OwnGrant(
                    accessToken = json.getString("access_token"),
                    refreshToken = json.optString("refresh_token").ifEmpty { null },
                    scopes = json.optString("scope").split(' ').filter { it.isNotEmpty() }.toSet(),
                    email = idToken?.optString("email")?.ifEmpty { null },
                    name = idToken?.optString("name")?.ifEmpty { null },
                    picture = idToken?.optString("picture")?.ifEmpty { null },
                )
            }
        }
    }

    /** A new access token from [refreshToken]; null when Google can't be reached. Never call on the main thread. */
    fun refresh(client: OwnClient, refreshToken: String): String? = try {
        post(
            FormBody.Builder()
                .add("client_id", client.id)
                .add("client_secret", client.secret)
                .add("refresh_token", refreshToken)
                .add("grant_type", "refresh_token")
                .build(),
        ).getString("access_token")
    } catch (e: OwnSignInExpired) {
        throw e
    } catch (_: IOException) {
        null
    }

    /** Accepts browser connections until one brings Google's answer, and tells the browser to go back to the app. */
    private fun awaitCode(server: ServerSocketChannel, state: String): String {
        while (true) {
            server.accept().socket().use { socket ->
                val line = socket.getInputStream().bufferedReader().readLine().orEmpty()
                val target = line.split(' ').getOrNull(1).orEmpty()
                val query = "http://127.0.0.1$target".toHttpUrlOrNull()
                val code = query?.queryParameter("code")
                val error = query?.queryParameter("error")
                val out = socket.getOutputStream()
                if (code == null && error == null) {
                    out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray())
                    return@use
                }
                val ok = code != null && query.queryParameter("state") == state
                val body = page(if (ok) "Signed in" else "Sign-in didn't finish", if (ok) "Go back to JustPhotoViewer." else "Go back to JustPhotoViewer and try again.")
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(body)
                out.flush()
                when {
                    error == "access_denied" -> throw IOException("Sign-in was cancelled.")
                    error != null -> throw IOException("Google refused the sign-in ($error). Check the client ID and that it's a Desktop app client.")
                    !ok -> throw IOException("Google's answer didn't match this sign-in. Try again.")
                    else -> return code
                }
            }
        }
    }

    private fun page(title: String, text: String): ByteArray {
        val back = "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;package=${context.packageName};end"
        return """
            <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>JustPhotoViewer</title></head>
            <body style="font-family:sans-serif;text-align:center;padding:48px 24px;color:#1c1b1f">
            <h2>$title</h2><p>$text</p>
            <p><a href="$back" style="display:inline-block;margin-top:12px;padding:14px 28px;border-radius:14px;background:#1c1b1f;color:#fff;text-decoration:none">Open JustPhotoViewer</a></p>
            </body></html>
        """.trimIndent().toByteArray()
    }

    private fun post(form: FormBody): JSONObject {
        http.newCall(Request.Builder().url(TOKEN_URL).post(form).build()).execute().use { response ->
            val json = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrDefault(JSONObject())
            if (response.isSuccessful) return json
            throw when (json.optString("error")) {
                "invalid_grant" -> OwnSignInExpired()
                "invalid_client", "unauthorized_client" ->
                    IOException("Google doesn't accept this client ID and secret. Copy them again from your project's Desktop app client.")
                else -> IOException(json.optString("error_description").ifEmpty { "Google sign-in failed (${response.code})." })
            }
        }
    }

    /** The claims of Google's ID token (its middle part); the token came straight from Google over TLS. */
    private fun claims(token: String): JSONObject? = runCatching {
        JSONObject(String(Base64.decode(token.split('.')[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)))
    }.getOrNull()

    private fun random(bytes: Int): String =
        Base64.encodeToString(ByteArray(bytes).also { SecureRandom().nextBytes(it) }, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun challenge(verifier: String): String = Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
    )

    companion object {
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private const val SIGN_IN_MS = 10 * 60 * 1000L

        /** Desktop app client IDs look like "123-abc.apps.googleusercontent.com". */
        fun looksLikeClientId(id: String) = Regex("""[0-9]+-[a-z0-9]+\.apps\.googleusercontent\.com""").matches(id.trim())
    }
}
