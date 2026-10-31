package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.DateSource
import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.IndexCodec
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Thumbs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveJsonTest {
    private val photo = JSONObject(
        """
        {"id":"p1","name":"IMG_20190714_152133.jpg","mimeType":"image/jpeg","parents":["f1"],
         "createdTime":"2024-05-01T10:20:30.123Z","modifiedTime":"2024-05-01T10:20:31Z","size":"3456789",
         "thumbnailLink":"https://lh3.googleusercontent.com/drive-storage/abc=s220",
         "webViewLink":"https://drive.google.com/file/d/p1/view",
         "imageMediaMetadata":{"width":4032,"height":3024,"time":"2019:07:14 15:21:33","cameraMake":"Google",
           "cameraModel":"Pixel 8","exposureTime":0.008,"aperture":1.7,"isoSpeed":50,"focalLength":6.9,
           "location":{"latitude":37.1,"longitude":25.38}}}
        """.trimIndent(),
    )

    @Test fun parsesPhotoMetadata() {
        val m = DriveJson.parseMedia(photo, "f1")!!
        assertEquals("p1", m.id)
        assertEquals(DateSource.Camera, m.dateSource)
        assertEquals(3456789L, m.size)
        assertEquals(4032, m.width)
        assertEquals("Google Pixel 8", m.camera)
        assertEquals(1.7f, m.aperture!!, 0.001f)
        assertEquals(50, m.iso)
        assertEquals(37.1, m.latitude!!, 1e-9)
        assertTrue(m.hasLocation)
    }

    @Test fun parsesVideoAndSkipsOtherFiles() {
        val video = JSONObject("""{"id":"v1","name":"clip.mp4","mimeType":"video/mp4","createdTime":"2024-05-01T10:20:30Z","videoMediaMetadata":{"width":1920,"height":1080,"durationMillis":"42000"}}""")
        val m = DriveJson.parseMedia(video, null)!!
        assertTrue(m.isVideo)
        assertEquals(42000L, m.durationMs)
        assertEquals(1920, m.width)
        assertEquals(DateSource.Drive, m.dateSource)
        assertNull(DriveJson.parseMedia(JSONObject("""{"id":"d","name":"notes","mimeType":"application/pdf"}"""), null))
    }

    @Test fun queriesQuoteIds() {
        assertEquals("'it\\'s' in parents", "${DriveJson.quote("it's")} in parents")
        val q = DriveJson.childrenQuery(listOf("a", "b"), withFolders = true)
        assertTrue(q.startsWith("('a' in parents or 'b' in parents) and trashed = false and (mimeType = 'application/vnd.google-apps.folder'"))
    }

    @Test fun errorMessages() {
        val disabled = """{"error":{"code":403,"message":"Google Drive API has not been used in project 1 before or it is disabled.","errors":[{"reason":"accessNotConfigured"}]}}"""
        assertTrue(DriveJson.errorMessage(403, disabled).contains("Drive API isn't switched on"))
        assertTrue(DriveJson.errorMessage(401, null).contains("Reconnect"))
    }

    @Test fun thumbnailSizes() {
        assertEquals("https://lh3.googleusercontent.com/drive-storage/abc=s512", Thumbs.sized("https://lh3.googleusercontent.com/drive-storage/abc=s220", 512))
        assertEquals("https://docs.google.com/feeds/vt?gd=true&id=x&sz=s512&v=1", Thumbs.sized("https://docs.google.com/feeds/vt?gd=true&id=x&sz=s220&v=1", 512))
        assertEquals(384, Thumbs.gridPx(360))
        assertEquals(768, Thumbs.gridPx(2000))
    }

    @Test fun cacheRoundTrip() {
        val m = DriveJson.parseMedia(photo, "f1")!!
        val index = LibraryIndex(FolderRef("root", "Photos", "drive1"), true, listOf(m), mapOf("f1" to DriveFolder("f1", "Trip", "root")), 123L)
        val back = IndexCodec.decode(IndexCodec.encode(index))!!
        assertEquals(index, back)
    }

    @Test
    fun networkFailuresReadAsSuch() {
        val offline = java.net.UnknownHostException("Unable to resolve host \"storage.googleapis.com\": No address associated with hostname")
        assertEquals("No internet connection. Check it and try again.", offline.readable("Couldn't open this folder."))
        assertEquals("Google didn't answer in time. Try again.", java.net.SocketTimeoutException("timeout").readable("x"))
        assertEquals("No access to this folder.", DriveException(403, "No access to this folder.").readable("x"))
        assertEquals("Couldn't open this folder.", RuntimeException().readable("Couldn't open this folder."))
    }
}
