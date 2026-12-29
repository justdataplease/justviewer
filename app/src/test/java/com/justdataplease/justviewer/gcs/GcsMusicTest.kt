package com.justdataplease.justviewer.gcs

import com.justdataplease.justviewer.music.MusicLibrary
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class GcsMusicTest {
    @Test fun prefixesBecomePlaylistsAndGenerationIdentifiesCachedBytes() {
        val root = Gcs.Path("bucket", "Songs/").ref()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            assertEquals("Songs/", url.queryParameter("prefix"))
            assertNull(url.queryParameter("delimiter"))
            val json = if (url.queryParameter("pageToken") == null)
                """{"nextPageToken":"p2","items":[{"name":"Songs/Group/cover.jpg","generation":"6"},
                    {"name":"Songs/Group/Album/a #1.mp3","generation":"13","contentType":"audio/mpeg"}]}"""
            else """{"items":[{"name":"Songs/Group/Album/a #1.lrc","generation":"22"},{"name":"Songs/Other/","generation":"40"}]}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(json.toResponseBody()).build()
        }.build()
        val api = GcsApi(http)
        val index = runBlocking { api.scanMusic(root) {} }
        val library = MusicLibrary(index, emptyMap())
        assertEquals(listOf("Group", "Other"), library.folders(root.id).map { it.name })
        assertTrue(library.tracks(root.id).isEmpty())
        assertEquals("Album", library.folders("gs://bucket/Songs/Group/").single().name)
        assertTrue(library.tracks("gs://bucket/Songs/Group/").isEmpty())
        val song = library.playlist(root.id).single()
        assertEquals("gs://bucket/Songs/Group/Album/a #1.mp3:13", song.file.key)
        assertEquals("cover.jpg", song.cover?.name)
        assertEquals("a #1.lrc", song.lyrics?.name)
        assertEquals(song, library.playlist("gs://bucket/Songs/Group/").single())
        assertTrue(api.mediaUrl(song.file.id).endsWith("Songs%2FGroup%2FAlbum%2Fa%20%231.mp3?alt=media"))
    }
}
