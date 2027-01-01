package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.music.MusicLibrary
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class DriveScanTest {

    /** A Drive tree served from memory: answers "in parents" queries, pages after [pageSize] files or the asked page size. */
    internal class FakeDrive(private val pageSize: Int = 20, private val wait: Long = 30) : Interceptor {
        val files = ArrayList<JSONObject>()
        val busyOnce = Collections.synchronizedSet(HashSet<String>())
        private val inFlight = AtomicInteger()
        val mostAtOnce = AtomicInteger()

        /** Requests answered with Drive's 500 "Internal Error" every time: (folders asked, page size, query). */
        var failing: (parents: Int, page: Int, q: String) -> Boolean = { _, _, _ -> false }
        val failures = AtomicInteger()

        /** Every request: (folders asked, page size). */
        val requests = Collections.synchronizedList(ArrayList<Pair<Int, Int>>())

        /** Drive's list of changes: only what was touched itself, so nothing about the files in a moved folder. */
        val changes = ArrayList<String>()
        var owned = true
        var knowsTokens = true
        /** Folders above the root that are in the trash, and with them everything below. */
        var rootTrashed = false
        /** Asked for more changes than this at once, Drive answers 500. */
        var mostChanges = 1000
        val changePages = AtomicInteger()

        fun folder(id: String, parent: String) {
            files += JSONObject().put("id", id).put("name", id).put("mimeType", DriveJson.FOLDER_MIME).put("parents", JSONArray().put(parent))
        }

        fun photo(id: String, parent: String) {
            files += JSONObject().put("id", id).put("name", "$id.jpg").put("mimeType", "image/jpeg").put("parents", JSONArray().put(parent))
                .put("createdTime", "2024-05-01T10:20:30Z").put("modifiedTime", "2024-05-01T10:20:30Z")
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val url = chain.request().url
            val path = url.encodedPath.substringAfter("/drive/v3")
            when {
                path == "/changes/startPageToken" -> return respond(chain, 200, JSONObject().put("startPageToken", "${changes.size}").toString())
                path == "/changes" -> return changesFrom(chain, url.queryParameter("pageToken")!!.toInt())
                path != "/files" -> return respond(chain, 200, JSONObject().put("ownedByMe", owned).put("trashed", rootTrashed).toString())
            }
            val q = url.queryParameter("q").orEmpty()
            val now = inFlight.incrementAndGet()
            mostAtOnce.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            try {
                Thread.sleep(wait)
                if (busyOnce.remove(q)) return respond(chain, 503, """{"error":{"code":503,"message":"Backend Error"}}""")
                val parents = Regex("'([^']+)' in parents").findAll(q).map { it.groupValues[1] }.toSet()
                val askedPage = url.queryParameter("pageSize")?.toInt() ?: 1000
                val size = minOf(pageSize, askedPage)
                requests += parents.size to askedPage
                if (failing(parents.size, askedPage, q)) {
                    failures.incrementAndGet()
                    return respond(
                        chain, 500,
                        """{"error":{"code":500,"message":"Internal Error","errors":[{"domain":"global","reason":"internalError","message":"Internal Error"}]}}""",
                    )
                }
                val folders = "mimeType" !in q || DriveJson.FOLDER_MIME in q
                val matching = files.filter {
                    !it.optBoolean("trashed") && it.optJSONArray("parents")?.getString(0) in parents && (folders || it.getString("mimeType") != DriveJson.FOLDER_MIME)
                }
                val from = url.queryParameter("pageToken")?.toInt() ?: 0
                val page = matching.drop(from).take(size)
                val body = JSONObject().put("files", JSONArray(page))
                if (from + size < matching.size) body.put("nextPageToken", (from + size).toString())
                return respond(chain, 200, body.toString())
            } finally {
                inFlight.decrementAndGet()
            }
        }

        private fun changesFrom(chain: Interceptor.Chain, from: Int): Response {
            changePages.incrementAndGet()
            if (!knowsTokens) return respond(chain, 400, "{}")
            if (chain.request().url.queryParameter("pageSize")!!.toInt() > mostChanges) return respond(chain, 500, "{}")
            val page = changes.drop(from).take(pageSize).map { id ->
                JSONObject().put("fileId", id).putOpt("file", files.find { it.getString("id") == id })
            }
            val body = JSONObject().put("changes", JSONArray(page))
            if (from + pageSize < changes.size) body.put("nextPageToken", "${from + pageSize}") else body.put("newStartPageToken", "${changes.size}")
            return respond(chain, 200, body.toString())
        }

        private fun respond(chain: Interceptor.Chain, code: Int, body: String) = Response.Builder()
            .request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    /** 62 photos: one in the root, two in each of 30 folders (more than one request's worth), one a level deeper. */
    private fun tree(drive: FakeDrive) {
        drive.photo("p0", "root")
        for (i in 1..30) {
            drive.folder("f$i", "root")
            drive.photo("p$i-a", "f$i")
            drive.photo("p$i-b", "f$i")
        }
        drive.folder("g1", "f1")
        drive.photo("deep", "g1")
    }

    @Test fun scansEveryLevelInParallel() {
        val drive = FakeDrive()
        tree(drive)
        val api = DriveApi(OkHttpClient.Builder().addInterceptor(drive).build())
        val progress = ArrayList<LibraryIndex>()

        val index = runBlocking { api.scan(FolderRef("root", "Root"), includeSubfolders = true) { progress += it } }

        assertEquals(62, index.items.size)
        assertEquals(32, index.folders.size)
        assertEquals("f1", index.folders.getValue("g1").parentId)
        assertEquals("g1", index.items.single { it.id == "deep" }.folderId)
        assertEquals("f7", index.items.single { it.id == "p7-b" }.folderId)
        assertTrue(index.complete)
        assertTrue(drive.mostAtOnce.get() in 2..4)
        // Each page reports what was found so far, undated.
        assertTrue(progress.isNotEmpty() && progress.none { it.complete })
        assertEquals(progress.map { it.items.size }.sorted(), progress.map { it.items.size })
        assertEquals(62, progress.last().items.size)
    }

    @Test fun musicScanTraversesPagedDriveTreeWithoutPhotoFilter() {
        val drive = FakeDrive(pageSize = 1)
        drive.folder("band", "root")
        drive.folder("disc", "band")
        fun add(id: String, name: String, parent: String, type: String) {
            drive.files += JSONObject().put("id", id).put("name", name).put("mimeType", type)
                .put("version", "14").put("parents", JSONArray().put(parent))
        }
        add("art", "cover.png", "band", "image/png")
        add("track", "music.flac", "disc", "application/octet-stream")
        add("lyric", "music.srt", "disc", "application/x-subrip")
        add("ignore", "other.mov", "disc", "video/quicktime")
        drive.failing = { _, _, q -> assertFalse(q.contains("mimeType")); false }
        val api = DriveApi(OkHttpClient.Builder().addInterceptor(drive).build())
        val result = runBlocking { api.scanMusic(FolderRef("root", "Music")) {} }
        val library = MusicLibrary(result, emptyMap())
        assertEquals("band", library.folders("root").single().id)
        assertEquals("disc", library.folders("band").single().id)
        assertTrue(library.tracks("root").isEmpty())
        assertTrue(library.tracks("band").isEmpty())
        val song = library.tracks("disc").single()
        assertEquals(song, library.playlist("band").single())
        assertEquals("track:14", song.file.key)
        assertEquals("art", song.cover?.id)
        assertEquals("lyric", song.lyrics?.id)
        assertEquals(3, result.files.size)
    }

    @Test fun aMusicFolderDriveFailsOnLeavesTheRest() {
        val drive = FakeDrive()
        for (name in listOf("good", "bad")) {
            drive.folder(name, "root")
            drive.files += JSONObject().put("id", "$name-track").put("name", "$name.mp3").put("mimeType", "audio/mpeg")
                .put("parents", JSONArray().put(name))
        }
        drive.failing = { _, _, q -> "'bad' in parents" in q }
        val api = DriveApi(OkHttpClient.Builder().addInterceptor(drive).build(), retryWait = 1)

        val result = runBlocking { api.scanMusic(FolderRef("root", "Music")) {} }

        assertEquals(listOf("good-track"), result.files.map { it.id })
        assertEquals(setOf("root", "good", "bad"), result.folders.keys)
        assertEquals(0L, result.scannedAt)
    }

    @Test fun busyPageIsAskedAgain() {
        val drive = FakeDrive()
        drive.photo("p1", "root")
        drive.busyOnce += DriveJson.childrenQuery(listOf("root"), withFolders = true)
        val api = DriveApi(OkHttpClient.Builder().addInterceptor(drive).build())

        val index = runBlocking { api.scan(FolderRef("root", "Root"), includeSubfolders = true) {} }

        assertEquals(listOf("p1"), index.items.map { it.id })
        assertTrue(drive.busyOnce.isEmpty())
    }

    @Test fun requestsDriveKeepsFailingOnAreMadeSmaller() {
        val drive = FakeDrive()
        tree(drive)
        // "Internal Error" for more than 4 folders at once or pages over 250, however often they're asked.
        drive.failing = { parents, page, _ -> parents > 4 || page > 250 }
        val api = DriveApi(OkHttpClient.Builder().addInterceptor(drive).build(), retryWait = 1)

        val index = runBlocking { api.scan(FolderRef("root", "Root"), includeSubfolders = true) {} }

        assertEquals(62, index.items.size)
        assertEquals("g1", index.items.single { it.id == "deep" }.folderId)
        assertTrue(index.complete)
        // Each failing request is asked twice, then made smaller; the rest of the read stays small.
        assertTrue(drive.failures.get() <= 12)
        assertEquals(1 to 100, drive.requests.last())
    }

    @Test fun aFolderDriveAlwaysFailsOnIsLeftOut() {
        val drive = FakeDrive()
        tree(drive)
        drive.failing = { _, _, q -> "'f3' in parents" in q }
        val api = DriveApi(OkHttpClient.Builder().addInterceptor(drive).build(), retryWait = 1)
        val progress = ArrayList<LibraryIndex>()

        try {
            runBlocking { api.scan(FolderRef("root", "Root"), includeSubfolders = true) { progress += it } }
            fail()
        } catch (e: PartlyRead) {
            assertEquals(1, e.folders)
            assertEquals("Google Drive couldn't read 1 folder (error 500). Retry later.", e.message)
        }
        // Every other folder was read, down to the deepest.
        assertEquals(60, progress.last().items.size)
        assertTrue(progress.last().items.none { it.folderId == "f3" })
        assertTrue(progress.last().items.any { it.id == "deep" })
    }

    @Test fun aRootDriveAlwaysFailsOnSaysSo() {
        val drive = FakeDrive()
        drive.photo("p1", "root")
        drive.failing = { _, _, _ -> true }
        val api = DriveApi(OkHttpClient.Builder().addInterceptor(drive).build(), retryWait = 1)

        try {
            runBlocking { api.scan(FolderRef("root", "Root"), includeSubfolders = true) {} }
            fail()
        } catch (e: DriveException) {
            assertEquals(500, e.code)
            assertEquals("Google Drive had a problem on its side (error 500). Try again in a few minutes.", e.message)
        }
        // Pages of 1000 and 250 twice each, then 100 for the whole wait.
        assertEquals(listOf(1000, 1000, 250, 250, 100, 100, 100, 100, 100, 100), drive.requests.map { it.second })
    }

    @Test fun retriesWhileBusyOrSlow() {
        var calls = 0
        val result = runBlocking {
            retrying(tries = 3, firstWait = 1) {
                calls++
                when (calls) {
                    1 -> throw DriveException(503, "Backend Error")
                    2 -> throw SocketTimeoutException()
                    else -> "ok"
                }
            }
        }
        assertEquals("ok", result)
        assertEquals(3, calls)
    }

    @Test fun refusalsAndLastFailuresAreNotRetried() {
        var calls = 0
        try {
            runBlocking { retrying(tries = 3, firstWait = 1) { calls++; throw DriveException(404, "Not found") } }
            fail()
        } catch (e: DriveException) {
            assertEquals(404, e.code)
        }
        assertEquals(1, calls)

        calls = 0
        try {
            runBlocking { retrying(tries = 3, firstWait = 1) { calls++; throw SocketTimeoutException() } }
            fail()
        } catch (_: SocketTimeoutException) {
        }
        assertEquals(3, calls)
    }

    @Test fun rateLimitsCountAsBusy() {
        val limited = """{"error":{"code":403,"errors":[{"reason":"userRateLimitExceeded"}],"message":"User rate limit exceeded."}}"""
        val denied = """{"error":{"code":403,"errors":[{"reason":"insufficientFilePermissions"}]}}"""
        assertTrue(DriveJson.busy(403, limited))
        assertTrue(DriveJson.busy(429, null))
        assertTrue(DriveJson.busy(500, null))
        assertFalse(DriveJson.busy(403, denied))
        assertFalse(DriveJson.busy(404, null))
    }
}
