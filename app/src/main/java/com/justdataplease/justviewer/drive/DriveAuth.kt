package com.justdataplease.justviewer.drive

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import com.justdataplease.justviewer.data.DriveUser
import com.justdataplease.justviewer.data.OwnClient
import com.justdataplease.justviewer.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.TimeUnit

/** What a sign-in is for: each Google permission is asked for the first time it is needed. */
enum class Access { Drive, Storage }

sealed interface AuthStep {
    data class Granted(val email: String?, val user: DriveUser?) : AuthStep
    data class NeedsConsent(val intent: PendingIntent) : AuthStep
    data class Failed(val message: String) : AuthStep
}

/**
 * Read-only Google Drive and Cloud Storage access through Google Play services' authorization client. Google matches
 * the request to an Android OAuth client by package name and signing certificate, so no client id is embedded.
 * With [own] set, sign-in goes through the person's own Google Cloud project instead (see [OwnClientAuth]).
 */
class DriveAuth(private val context: Context, private val prefs: Prefs) {
    private val client = Identity.getAuthorizationClient(context)
    private val ownAuth = OwnClientAuth(context)

    /** The person's own Google Cloud client; null signs in through DriveViewer's project. */
    @Volatile var own: OwnClient? = prefs.ownClient

    /** The Google account in use, or null to let Google ask. */
    @Volatile var account: String? = null

    /** Permissions this account has already given; later requests keep asking for them. */
    @Volatile var drive = false
    @Volatile var storage = false

    /** Seeing the account's Google Cloud projects, asked for together with Cloud Storage. */
    @Volatile var projects = false

    /** True once Google wants the user to confirm again; background calls then stop until they reconnect. */
    var needsConsent by mutableStateOf(false)
        private set

    @Volatile private var token: String? = null
    @Volatile private var tokenTime = 0L

    private fun request(add: Access?): AuthorizationRequest {
        val scopes = mutableListOf(Scope("email"), Scope("profile"))
        if (drive || add == Access.Drive) scopes += Scope(DRIVE_READONLY)
        if (storage || add == Access.Storage) scopes += Scope(STORAGE_READONLY)
        if (projects || add == Access.Storage) scopes += Scope(PROJECTS_READONLY)
        return AuthorizationRequest.builder()
            .setRequestedScopes(scopes)
            .apply { account?.let { setAccount(Account(it, "com.google")) } }
            .build()
    }

    /** Signs in, adding [add] to what the account has already allowed (null just renews access). */
    suspend fun authorize(add: Access? = null): AuthStep {
        own?.let { return authorizeOwn(it, add) }
        return try {
            var result = client.authorize(request(add)).await()
            // Play services can hand back a token it cached before a Disconnect, which Google has already revoked. A
            // Connect tap drops it and asks again, so Google shows its consent screen instead of the first call failing.
            if (add != null && !result.hasResolution()) result.accessToken?.let { cached ->
                withContext(Dispatchers.IO) { runCatching { GoogleAuthUtil.clearToken(context, cached) } }
                result = client.authorize(request(add)).await()
            }
            accept(result, add)
        } catch (e: ApiException) {
            AuthStep.Failed(describe(e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthStep.Failed(e.readable("Couldn't reach Google."))
        }
    }

    /** The own-project sign-in: renewing uses the stored refresh token, anything new opens Google in the browser. */
    private suspend fun authorizeOwn(own: OwnClient, add: Access?): AuthStep {
        if (add == null) {
            val renewed = withContext(Dispatchers.IO) { refresh(stale = null) }
            return when {
                renewed != null -> AuthStep.Granted(account, null)
                needsConsent -> AuthStep.Failed("Sign in again with your Google Cloud project.")
                else -> AuthStep.Failed("Couldn't reach Google.")
            }
        }
        val scopes = buildList {
            addAll(listOf("openid", "email", "profile"))
            if (drive || add == Access.Drive) add(DRIVE_READONLY)
            if (storage || add == Access.Storage) add(STORAGE_READONLY)
            if (projects || add == Access.Storage) add(PROJECTS_READONLY)
        }
        val grant = try {
            ownAuth.signIn(own, scopes, account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return AuthStep.Failed(e.readable("Couldn't sign in with your Google Cloud project."))
        }
        if (DRIVE_READONLY in grant.scopes) drive = true
        if (STORAGE_READONLY in grant.scopes) storage = true
        if (PROJECTS_READONLY in grant.scopes) projects = true
        when (add) {
            Access.Drive -> if (DRIVE_READONLY !in grant.scopes) return AuthStep.Failed("Google Drive access wasn't granted.")
            Access.Storage -> if (STORAGE_READONLY !in grant.scopes) return AuthStep.Failed("Cloud Storage access wasn't granted.")
        }
        token = grant.accessToken
        tokenTime = System.currentTimeMillis()
        needsConsent = false
        grant.refreshToken?.let { prefs.ownRefreshToken = it }
        grant.email?.let { account = it }
        return AuthStep.Granted(grant.email, grant.email?.let { DriveUser(grant.name.orEmpty(), it, grant.picture) })
    }

    fun fromConsent(data: Intent?, add: Access?): AuthStep = try {
        accept(client.getAuthorizationResultFromIntent(data), add)
    } catch (e: ApiException) {
        AuthStep.Failed(describe(e))
    }

    private fun accept(result: AuthorizationResult, add: Access?): AuthStep {
        if (result.hasResolution()) {
            // Asking for a new permission must not stop the access already given from refreshing.
            if (add == null) needsConsent = true
            return result.pendingIntent?.let { AuthStep.NeedsConsent(it) } ?: AuthStep.Failed("Google asked for confirmation but gave no screen.")
        }
        val granted = result.grantedScopes.orEmpty()
        val fresh = result.accessToken ?: return AuthStep.Failed("Google didn't return access.")
        if (DRIVE_READONLY in granted) drive = true
        if (STORAGE_READONLY in granted) storage = true
        if (PROJECTS_READONLY in granted) projects = true
        when (add) {
            Access.Drive -> if (DRIVE_READONLY !in granted) return AuthStep.Failed("Google Drive access wasn't granted.")
            Access.Storage -> if (STORAGE_READONLY !in granted) return AuthStep.Failed("Cloud Storage access wasn't granted.")
            null -> Unit
        }
        token = fresh
        tokenTime = System.currentTimeMillis()
        needsConsent = false
        val signIn = result.toGoogleSignInAccount()
        signIn?.email?.let { account = it }
        val user = signIn?.email?.let { DriveUser(signIn.displayName.orEmpty(), it, signIn.photoUrl?.toString()) }
        return AuthStep.Granted(signIn?.email, user)
    }

    /** A valid token for network threads, refreshed silently when it is old; null before any sign-in or when consent is needed. */
    fun currentToken(): String? {
        if (!drive && !storage) return null
        token?.takeIf { System.currentTimeMillis() - tokenTime < TOKEN_AGE_MS }?.let { return it }
        return refresh(stale = null)
    }

    /** Drops a token that Google rejected and fetches a new one. Never call on the main thread. */
    @Synchronized
    fun refresh(stale: String?): String? {
        val own = own
        if (stale != null && stale == token) {
            if (own == null) runCatching { GoogleAuthUtil.clearToken(context, stale) }
            token = null
        }
        token?.takeIf { System.currentTimeMillis() - tokenTime < TOKEN_AGE_MS }?.let { return it }
        if (needsConsent || (!drive && !storage)) return null
        if (own != null) {
            val refreshToken = prefs.ownRefreshToken ?: run {
                needsConsent = true
                return null
            }
            // A network failure keeps the refresh token for next time; a rejected one needs a new sign-in.
            val fresh = try {
                ownAuth.refresh(own, refreshToken)
            } catch (_: OwnSignInExpired) {
                needsConsent = true
                null
            }
            if (fresh != null) {
                token = fresh
                tokenTime = System.currentTimeMillis()
            }
            return fresh
        }
        val result = runCatching { Tasks.await(client.authorize(request(null)), 30, TimeUnit.SECONDS) }.getOrNull() ?: return null
        if (result.hasResolution()) {
            needsConsent = true
            return null
        }
        token = result.accessToken
        tokenTime = System.currentTimeMillis()
        return token
    }

    /** Forgets the token on this phone; the caller revokes the grant with Google (an own client's refresh token revokes it all). */
    fun signOut(): String? {
        val old = if (own != null) prefs.ownRefreshToken ?: token else token
        if (own == null) old?.let { runCatching { GoogleAuthUtil.clearToken(context, it) } }
        prefs.ownRefreshToken = null
        token = null
        account = null
        drive = false
        storage = false
        projects = false
        needsConsent = false
        return old
    }

    private fun describe(e: ApiException): String = when (e.statusCode) {
        CommonStatusCodes.CANCELED -> "Sign-in was cancelled."
        CommonStatusCodes.NETWORK_ERROR -> "No connection to Google. Check your internet and try again."
        CommonStatusCodes.DEVELOPER_ERROR ->
            "This copy of DriveViewer isn't registered with Google yet (error 10). Its Android OAuth client is missing in Google Cloud."
        else -> e.message ?: "Google sign-in failed (${e.statusCode})."
    }

    companion object {
        const val DRIVE_READONLY = "https://www.googleapis.com/auth/drive.readonly"
        const val STORAGE_READONLY = "https://www.googleapis.com/auth/devstorage.read_only"
        const val PROJECTS_READONLY = "https://www.googleapis.com/auth/cloudplatformprojects.readonly"
        private const val TOKEN_AGE_MS = 45 * 60 * 1000L
    }
}

/**
 * Adds the token to Google API, thumbnail and Cloud Storage requests, and retries once with a fresh token on 401.
 * Cloud Storage only gets it once that access is allowed, so public buckets keep working anonymously.
 */
class AuthInterceptor(private val auth: DriveAuth) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host
        val wanted = when {
            host == "storage.googleapis.com" -> auth.storage
            host == "cloudresourcemanager.googleapis.com" -> auth.projects
            host == "www.googleapis.com" || host.endsWith(".googleusercontent.com") -> auth.drive
            else -> false
        }
        if (!wanted) return chain.proceed(request)
        val token = auth.currentToken() ?: return chain.proceed(request)
        val response = chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
        if (response.code != 401) return response
        response.close()
        val fresh = auth.refresh(stale = token) ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $fresh").build())
    }
}
