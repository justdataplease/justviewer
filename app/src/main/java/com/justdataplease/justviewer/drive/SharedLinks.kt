package com.justdataplease.justviewer.drive

import android.content.Context
import android.content.pm.PackageManager
import okhttp3.Interceptor
import okhttp3.Response
import java.security.MessageDigest

/** Google Drive folder links, for folders shared with "Anyone with the link". */
object DriveLinks {
    private val FOLDER = Regex("""drive\.google\.com/(?:.*/)?folders/([A-Za-z0-9_-]{10,})""")
    private val OPEN = Regex("""drive\.google\.com/.*[?&]id=([A-Za-z0-9_-]{10,})""")

    /** The folder ID in "drive.google.com/drive/folders/ID…" or "drive.google.com/open?id=ID", or null. */
    fun folderId(input: String): String? {
        val s = input.trim()
        return (FOLDER.find(s) ?: OPEN.find(s))?.groupValues?.get(1)
    }
}

/**
 * Adds JustPhotoViewer's API key to Google Drive requests when Drive isn't signed in, so shared folders open without a
 * Google account. Google only accepts the key for the Drive API and for this app's signing certificates, which the
 * X-Android-Package and X-Android-Cert headers name.
 */
class ApiKeyInterceptor(context: Context, private val key: String, private val signedIn: () -> Boolean) : Interceptor {
    private val pkg = context.packageName
    private val cert = signingSha1(context)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val drive = request.url.host == "www.googleapis.com" && request.url.encodedPath.startsWith("/drive/")
        if (key.isEmpty() || !drive || signedIn() || request.header("Authorization") != null) return chain.proceed(request)
        val keyed = request.newBuilder()
            .url(request.url.newBuilder().setQueryParameter("key", key).build())
            .header("X-Android-Package", pkg)
            .apply { cert?.let { header("X-Android-Cert", it) } }
            .build()
        return chain.proceed(keyed)
    }

    private fun signingSha1(context: Context): String? = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        info.signingInfo?.apkContentsSigners?.firstOrNull()?.let { signer ->
            MessageDigest.getInstance("SHA-1").digest(signer.toByteArray()).joinToString("") { "%02X".format(it) }
        }
    }.getOrNull()
}
