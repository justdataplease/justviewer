package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.Thumbs
import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Goes with a thumbnail request: the link the library has, the Drive file it shows and the size asked for. */
data class DriveThumb(val link: String, val id: String, val px: Int)

/**
 * Drive's thumbnail links last a few hours, and a check that reads only the changes brings no new ones. Asks Drive for a
 * new link when one has run out, for that picture alone; pictures already on the phone never get here.
 */
class FreshThumbnails : Interceptor {
    /** New links by the one they replace, so a newer one from a check is used as it comes. */
    private val links = ConcurrentHashMap<String, String>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val thumb = request.tag(DriveThumb::class.java) ?: return chain.proceed(request)
        fun load(link: String) = chain.proceed(request.newBuilder().url(Thumbs.sized(link, thumb.px)).build())

        val response = links[thumb.link]?.let(::load) ?: chain.proceed(request)
        if (response.code !in 400..499 || response.code == 429) return response
        response.close()
        val ask = request.newBuilder().url("${DriveJson.API}/files/${thumb.id}?fields=thumbnailLink&supportsAllDrives=true").build()
        val link = chain.proceed(ask).use { if (it.isSuccessful) JSONObject(it.body?.string().orEmpty()).optString("thumbnailLink") else "" }
        if (link.isEmpty()) return response
        links[thumb.link] = link
        return load(link)
    }
}
