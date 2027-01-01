package com.justdataplease.justviewer.gcs

import com.justdataplease.justviewer.data.DateSource
import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.IndexCodec
import com.justdataplease.justviewer.data.LibraryIndex
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GcsTest {
    @Test fun pathsInEveryForm() {
        assertEquals(Gcs.Path("my-photos", ""), Gcs.parse("my-photos"))
        assertEquals(Gcs.Path("my-photos", ""), Gcs.parse("gs://my-photos/"))
        assertEquals(Gcs.Path("my-photos", "2024/summer/"), Gcs.parse(" gs://my-photos/2024/summer "))
        assertEquals(Gcs.Path("my-photos", "2024/"), Gcs.parse("my-photos/2024/"))
        assertEquals(Gcs.Path("my-photos", "Trip 2024/"), Gcs.parse("https://console.cloud.google.com/storage/browser/my-photos/Trip%202024?project=p"))
        assertEquals(Gcs.Path("cloud-samples-data", "vision/"), Gcs.parse("https://storage.googleapis.com/cloud-samples-data/vision"))
        assertNull(Gcs.parse("gs://"))
        assertNull(Gcs.parse("not a bucket"))
        assertNull(Gcs.parse("-bad"))
    }

    @Test fun folderRefs() {
        val p = Gcs.Path("my-photos", "2024/summer/")
        assertEquals("gs://my-photos/2024/summer/", p.id)
        assertEquals("summer", p.name)
        assertEquals("my-photos", Gcs.Path("my-photos", "").name)
        assertTrue(p.ref().isGcs)
    }

    @Test fun projects() {
        assertEquals("my-photos-123", Gcs.parseProject(" My-Photos-123 "))
        assertEquals("example.com:photos", Gcs.parseProject("example.com:photos"))
        assertEquals("justviewer", Gcs.parseProject("https://console.cloud.google.com/storage/browser?project=justviewer&supportedpurview=project"))
        assertNull(Gcs.parseProject("abc"))
        assertNull(Gcs.parseProject("1-starts-with-digit"))
        assertNull(Gcs.parseProject("gs://bucket"))
        val ref = Gcs.projectRef("my-photos-123", "My photos")
        assertTrue(ref.isProject)
        assertFalse(ref.isGcs)
        assertEquals("my-photos-123", Gcs.projectId(ref))
        assertEquals("my-photos-123", Gcs.projectRef("my-photos-123", "").name)
    }

    @Test fun mediaTypes() {
        assertEquals("image/jpeg", Gcs.mediaType("a.jpg", "image/jpeg"))
        assertEquals("image/jpeg", Gcs.mediaType("IMG_1.JPG", "application/octet-stream"))
        assertEquals("video/quicktime", Gcs.mediaType("clip.mov", ""))
        assertEquals("image/png", Gcs.mediaType("x.png", "image/png; charset=binary"))
        assertNull(Gcs.mediaType("notes.txt", "text/plain"))
        assertNull(Gcs.mediaType("logo.svg", "image/svg+xml"))
    }

    @Test fun objectsBecomeMedia() {
        val o = JSONObject(
            """{"name":"trips/naxos/IMG_20190714_152133.jpg","contentType":"application/octet-stream","size":"3456789",
               "timeCreated":"2024-05-01T10:20:30.123Z","updated":"2024-05-02T10:20:30Z"}""",
        )
        val m = Gcs.parseObject(o, "my-photos")!!
        assertEquals("gs://my-photos/trips/naxos/IMG_20190714_152133.jpg", m.id)
        assertEquals("IMG_20190714_152133.jpg", m.name)
        assertEquals("image/jpeg", m.mimeType)
        assertEquals("gs://my-photos/trips/naxos/", m.folderId)
        assertEquals(DateSource.FileName, m.dateSource)
        assertEquals(3456789L, m.size)
        assertTrue(m.isGcs)
        assertTrue(m.webViewLink!!.startsWith("https://console.cloud.google.com/storage/browser/_details/my-photos/trips/naxos/"))
    }

    @Test fun preservedFileTimeBeatsUploadTime() {
        val o = JSONObject(
            """{"name":"DSC_0001.JPG","contentType":"image/jpeg","timeCreated":"2024-05-01T10:20:30Z",
               "metadata":{"goog-reserved-file-mtime":"1563112893"}}""",
        )
        val m = Gcs.parseObject(o, "b-1")!!
        assertEquals(1563112893000L, m.takenAt)
        assertEquals(DateSource.Drive, m.dateSource)
        assertEquals("gs://b-1/", m.folderId)
    }

    @Test fun skipsFolderMarkersAndOtherFiles() {
        assertNull(Gcs.parseObject(JSONObject("""{"name":"vision/","contentType":"application/x-www-form-urlencoded"}"""), "b-1"))
        assertNull(Gcs.parseObject(JSONObject("""{"name":"vision/readme.md","contentType":"text/markdown"}"""), "b-1"))
    }

    @Test fun folderChainsStopAtTheRoot() {
        val folders = LinkedHashMap<String, DriveFolder>()
        folders["gs://b-1/photos/"] = DriveFolder("gs://b-1/photos/", "photos", null)
        Gcs.addFolderChain("gs://b-1/photos/2024/naxos/", "gs://b-1/photos/", folders)
        assertEquals(DriveFolder("gs://b-1/photos/2024/naxos/", "naxos", "gs://b-1/photos/2024/"), folders["gs://b-1/photos/2024/naxos/"])
        assertEquals(DriveFolder("gs://b-1/photos/2024/", "2024", "gs://b-1/photos/"), folders["gs://b-1/photos/2024/"])
        assertEquals(3, folders.size)
    }

    @Test fun errors() {
        val denied = """{"error":{"code":403,"message":"me@example.com does not have storage.objects.list access to the Google Cloud Storage bucket."}}"""
        assertTrue(Gcs.errorMessage(403, denied).contains("Storage Object Viewer"))
        assertTrue(Gcs.errorMessage(401, null).contains("Allow Cloud Storage"))
        assertTrue(Gcs.errorMessage(404, null).contains("doesn't exist"))
        val noList = """{"error":{"code":403,"message":"me@example.com does not have storage.buckets.list access to the Google Cloud project."}}"""
        assertTrue(Gcs.errorMessage(403, noList).contains("list this project's buckets"))
        val anonymous = """{"error":{"code":401,"message":"Anonymous caller does not have storage.buckets.list access to the Google Cloud project."}}"""
        assertTrue(Gcs.errorMessage(401, anonymous).contains("this project's buckets"))
        assertTrue(Gcs.errorMessage(400, """{"error":{"code":400,"message":"Unknown project id: nope-123"}}""").contains("no Google Cloud project"))
        val disabled = """{"error":{"code":403,"message":"Cloud Resource Manager API has not been used in project 787853905112 before or it is disabled.",
            "status":"PERMISSION_DENIED","details":[{"reason":"SERVICE_DISABLED","metadata":{"service":"cloudresourcemanager.googleapis.com"}}]}}"""
        assertTrue(Gcs.errorMessage(403, disabled).contains("Cloud Resource Manager API"))
    }

    @Test fun readDetailsSurviveTheCache() {
        val m = Gcs.parseObject(JSONObject("""{"name":"a.jpg","contentType":"image/jpeg","timeCreated":"2024-05-01T10:20:30Z"}"""), "b-1")!!
            .copy(metadataRead = true, cameraModel = "X100V")
        val index = LibraryIndex(FolderRef("gs://b-1/", "b-1"), true, listOf(m), mapOf("gs://b-1/" to DriveFolder("gs://b-1/", "b-1", null)), 1L, "me 7")
        assertEquals(index, IndexCodec.decode(IndexCodec.encode(index)))
        // A line per photo; libraries saved up to 0.6.1 have it all in one.
        val lines = IndexCodec.encode(index).toList()
        assertEquals(1 + index.items.size, lines.size)
        val old = JSONObject(lines[0]).put("items", JSONArray(lines.drop(1).map { JSONObject(it) })).toString()
        assertEquals(index, IndexCodec.decode(sequenceOf(old)))
        assertNull(IndexCodec.decode(lines.take(2).map { it.dropLast(3) }.asSequence()))
    }
}
