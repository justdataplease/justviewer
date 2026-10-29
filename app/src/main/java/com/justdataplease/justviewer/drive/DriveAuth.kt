package com.justdataplease.justviewer.drive

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.tasks.await
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.TimeUnit

sealed interface AuthStep {
    data class Granted(val email: String?) : AuthStep
    data class NeedsConsent(val intent: PendingIntent) : AuthStep
    data class Failed(val message: String) : AuthStep
}

/**
 * Read-only Google Drive access through Google Play services' authorization client. Google matches the
 * request to an Android OAuth client by package name and signing certificate, so no client id is embedded.
 */
class DriveAuth(private val context: Context) {
    private val client = Identity.getAuthorizationClient(context)

    /** The Google account in use, or null to let Google ask. */
    @Volatile var account: String? = null

    /** True once Google wants the user to confirm again; background calls then stop until they reconnect. */
    @Volatile var needsConsent = false
        private set

    @Volatile private var token: String? = null
    @Volatile private var tokenTime = 0L

    private fun request(): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DRIVE_READONLY), Scope("email"), Scope("profile")))
        .apply { account?.let { setAccount(Account(it, "com.google")) } }
        .build()

    suspend fun authorize(): AuthStep = try {
        accept(client.authorize(request()).await())
    } catch (e: ApiException) {
        AuthStep.Failed(describe(e))
    } catch (e: Exception) {
        AuthStep.Failed(e.message ?: "Couldn't reach Google.")
    }

    fun fromConsent(data: Intent?): AuthStep = try {
        accept(client.getAuthorizationResultFromIntent(data))
    } catch (e: ApiException) {
        AuthStep.Failed(describe(e))
    }

    private fun accept(result: AuthorizationResult): AuthStep {
        if (result.hasResolution()) {
            needsConsent = true
            return result.pendingIntent?.let { AuthStep.NeedsConsent(it) } ?: AuthStep.Failed("Google asked for confirmation but gave no screen.")
        }
        val granted = result.grantedScopes.orEmpty()
        val fresh = result.accessToken
        if (fresh == null || DRIVE_READONLY !in granted) return AuthStep.Failed("Google Drive access wasn't granted.")
        token = fresh
        tokenTime = System.currentTimeMillis()
        needsConsent = false
        val email = result.toGoogleSignInAccount()?.email
        if (email != null) account = email
        return AuthStep.Granted(email)
    }

    /** A valid token for network threads, refreshed silently when it is old; null when consent is needed. */
    fun currentToken(): String? {
        token?.takeIf { System.currentTimeMillis() - tokenTime < TOKEN_AGE_MS }?.let { return it }
        return refresh(stale = null)
    }

    /** Drops a token that Drive rejected and fetches a new one. Never call on the main thread. */
    @Synchronized
    fun refresh(stale: String?): String? {
        if (stale != null && stale == token) {
            runCatching { GoogleAuthUtil.clearToken(context, stale) }
            token = null
        }
        token?.takeIf { System.currentTimeMillis() - tokenTime < TOKEN_AGE_MS }?.let { return it }
        if (needsConsent) return null
        val result = runCatching { Tasks.await(client.authorize(request()), 30, TimeUnit.SECONDS) }.getOrNull() ?: return null
        if (result.hasResolution()) {
            needsConsent = true
            return null
        }
        token = result.accessToken
        tokenTime = System.currentTimeMillis()
        return token
    }

    /** Forgets the token on this phone; the caller revokes the grant with Google. */
    fun signOut(): String? {
        val old = token
        old?.let { runCatching { GoogleAuthUtil.clearToken(context, it) } }
        token = null
        account = null
        needsConsent = false
        return old
    }

    private fun describe(e: ApiException): String = when (e.statusCode) {
        CommonStatusCodes.CANCELED -> "Sign-in was cancelled."
        CommonStatusCodes.NETWORK_ERROR -> "No connection to Google. Check your internet and try again."
        CommonStatusCodes.DEVELOPER_ERROR ->
            "This copy of JustViewer isn't registered with Google yet (error 10). Its Android OAuth client is missing in Google Cloud."
        else -> e.message ?: "Google sign-in failed (${e.statusCode})."
    }

    companion object {
        const val DRIVE_READONLY = "https://www.googleapis.com/auth/drive.readonly"
        private const val TOKEN_AGE_MS = 45 * 60 * 1000L
    }
}

/** Adds the Drive token to Google API and thumbnail requests, and retries once with a fresh token on 401. */
class AuthInterceptor(private val auth: DriveAuth) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host
        if (host != "www.googleapis.com" && !host.endsWith(".googleusercontent.com")) return chain.proceed(request)
        val token = auth.currentToken() ?: return chain.proceed(request)
        val response = chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
        if (response.code != 401) return response
        response.close()
        val fresh = auth.refresh(stale = token) ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $fresh").build())
    }
}
