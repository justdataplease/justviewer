package com.justdataplease.justviewer.drive

import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.drive.DriveScanTest.FakeDrive
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.TimeZone
import kotlin.random.Random

/** After the first read only Drive's changes are asked for; the library must come out as if all of it had been read. */
class DriveChangesTest {
    private val drive = FakeDrive(pageSize = 7, wait = 0)
    private var account: String? = "me@example.com"
    private val api = DriveApi(OkHttpClient.Builder().addInterceptor(drive).build(), retryWait = 1) { account }
    private val root = FolderRef("root", "Root")

    private fun scan(subfolders: Boolean = true) = runBlocking { api.scan(root, subfolders) {} }
    private fun update(known: LibraryIndex) = runBlocking { api.update(known) }
    private fun file(id: String) = drive.files.single { it.getString("id") == id }

    private fun change(id: String, edit: JSONObject.() -> Unit) {
        file(id).edit()
        drive.changes += id
    }

    private fun JSONObject.moveTo(parent: String) = put("parents", JSONArray().put(parent))

    private fun assertSameLibrary(whole: LibraryIndex, changed: LibraryIndex) {
        assertEquals(whole.items.sortedBy { it.id }, changed.items.sortedBy { it.id })
        assertEquals(whole.folders, changed.folders)
    }

    private fun smallTree() {
        drive.photo("p0", "root")
        for (i in 1..3) {
            drive.folder("f$i", "root")
            drive.photo("p$i", "f$i")
        }
        drive.folder("outside", "elsewhere")
        drive.folder("inner", "outside")
        drive.photo("old1", "outside")
        drive.photo("old2", "inner")
    }

    @Test fun nothingNewIsOneRequestAndTheSameLibrary() {
        smallTree()
        val first = scan()
        val listed = drive.requests.size

        val next = update(first)!!

        assertSame(first.items, next.items)
        assertSame(first.folders, next.folders)
        assertEquals(1, drive.changePages.get())
        assertEquals(listed, drive.requests.size)
        assertTrue(next.scannedAt >= first.scannedAt)
    }

    @Test fun onlyAFolderThatCameInIsListed() {
        smallTree()
        val first = scan()
        drive.photo("new", "f1")
        drive.changes += "new"
        change("outside") { moveTo("root") }
        change("f2") { moveTo("elsewhere") }
        change("f3") { put("name", "Renamed") }
        drive.files.removeAll { it.getString("id") == "p0" }
        drive.changes += "p0"
        val listed = drive.requests.size

        val next = update(first)!!

        // The folder moved in and the one inside it.
        assertEquals(2, drive.requests.size - listed)
        assertEquals(setOf("new", "old1", "old2", "p1", "p3"), next.items.map { it.id }.toSet())
        assertEquals("Renamed", next.folders.getValue("f3").name)
        assertSameLibrary(scan(), next)
    }

    @Test fun manyRandomChangesEndLikeAWholeRead() {
        for (subfolders in listOf(true, false)) {
            val random = Random(7)
            smallTree()
            var known = scan(subfolders)
            var made = 0
            repeat(300) { round ->
                repeat(random.nextInt(1, 6)) {
                    val folders = drive.files.filter { it.getString("mimeType") == DriveJson.FOLDER_MIME }.map { it.getString("id") }
                    val parent = (folders + "root" + "elsewhere").random(random)
                    val any = drive.files.random(random).getString("id")
                    when (random.nextInt(7)) {
                        0 -> "x${made++}".let { drive.photo(it, parent); drive.changes += it }
                        1 -> "d${made++}".let { drive.folder(it, parent); drive.changes += it }
                        2 -> if (drive.files.size > 8) { drive.files.removeAll { it.getString("id") == any }; drive.changes += any }
                        3 -> change(any) { put("name", "n${made++}.jpg") }
                        4 -> change(any) { put("trashed", !optBoolean("trashed")) }
                        // Drive doesn't let a folder go into itself.
                        else -> if (generateSequence(parent) { p -> drive.files.find { it.getString("id") == p }?.getJSONArray("parents")?.getString(0) }
                                .none { it == any }) change(any) { moveTo(parent) }
                    }
                }
                val next = update(known)
                assertNotNull("round $round", next)
                assertSameLibrary(scan(subfolders), next!!)
                known = next
            }
            drive.files.clear()
            drive.changes.clear()
        }
    }

    @Test fun lookingAtAPhotoChangesNothing() {
        smallTree()
        change("p1") { put("thumbnailLink", "https://lh3.googleusercontent.com/old=s220") }
        val first = scan()
        change("p1") { put("thumbnailLink", "https://lh3.googleusercontent.com/new=s220") }

        assertSame(first.items, update(first)!!.items)
    }

    @Test fun aNewUploadIsAskedAgainUntilDriveHasReadIt() {
        smallTree()
        val first = scan()
        drive.photo("upload", "f1")
        file("upload").put("createdTime", Instant.now().toString())
        drive.changes += "upload"
        val second = update(first)!!
        assertEquals(0, second.items.single { it.id == "upload" }.width)

        // Drive has read the picture since, and doesn't list that as a change.
        file("upload").put("thumbnailLink", "https://lh3.googleusercontent.com/t=s220")
            .put("imageMediaMetadata", JSONObject().put("width", 40).put("height", 30).put("time", "2020:02:03 04:05:06"))
        val third = update(second)!!
        assertEquals(40, third.items.single { it.id == "upload" }.width)
        assertSameLibrary(scan(), third)

        val listed = drive.requests.size
        assertSame(third.items, update(third)!!.items)
        assertEquals(listed, drive.requests.size)
    }

    @Test fun aLateCheckStillAsksAgainForAnUnfinishedUpload() {
        smallTree()
        val uploaded = Instant.now().minusSeconds(3 * 24 * 3600)
        drive.photo("upload", "f1")
        file("upload").put("createdTime", uploaded.toString())
        // Read a minute after the upload, and not again for three days.
        val first = scan().copy(scannedAt = uploaded.toEpochMilli() + 60_000)
        file("upload").put("thumbnailLink", "https://lh3.googleusercontent.com/t=s220").put("imageMediaMetadata", JSONObject().put("width", 40))

        assertEquals(40, update(first)!!.items.single { it.id == "upload" }.width)
    }

    @Test fun aReplacedPhotoIsAskedAgainAndABusyAnswerDoesNotUseUpItsTurn() {
        smallTree()
        val first = scan()
        // An old photo saved over: only its modified date is new, and Drive hasn't read it yet.
        change("p1") { put("modifiedTime", Instant.now().toString()) }
        val asked = ArrayList<String>()
        drive.failing = { _, _, q -> (" or modifiedTime >= '" in q).also { if (it) asked += q } }

        val busy = update(first)!!
        assertTrue(asked.isNotEmpty())
        assertTrue(busy.scannedAt <= first.scannedAt + 60 * 60 * 1000L)
        assertTrue(busy.cursor != first.cursor)

        drive.failing = { _, _, _ -> false }
        file("p1").put("thumbnailLink", "https://lh3.googleusercontent.com/t=s220").put("imageMediaMetadata", JSONObject().put("width", 40))
        val next = update(busy)!!
        assertEquals(40, next.items.single { it.id == "p1" }.width)
        assertTrue(next.scannedAt > first.scannedAt)
    }

    @Test fun unfinishedUploadsDriveCannotAnswerTogetherAreAskedFolderByFolder() {
        smallTree()
        val first = scan()
        for (i in 1..3) change("p$i") { put("modifiedTime", Instant.now().toString()) }
        val early = update(first)!!
        for (i in 1..3) file("p$i").put("imageMediaMetadata", JSONObject().put("width", 40))
        drive.failing = { parents, _, q -> parents > 1 && " or modifiedTime >= '" in q }

        assertEquals(3, update(early)!!.items.count { it.width == 40 })
    }

    @Test fun oneFailingFolderDoesNotKeepTheOtherUploadsUnfinished() {
        smallTree()
        val first = scan()
        for (i in 1..3) change("p$i") { put("modifiedTime", Instant.now().toString()) }
        val early = update(first)!!.let { it.copy(scannedAt = it.scannedAt - 5 * 60 * 60 * 1000L) }
        for (i in 1..3) file("p$i").put("imageMediaMetadata", JSONObject().put("width", 40))
        drive.failing = { _, _, q -> "'f2' in parents" in q && " or modifiedTime >= '" in q }

        val next = update(early)!!
        assertEquals(listOf("p1", "p3"), next.items.filter { it.width == 40 }.map { it.id }.sorted())
        assertEquals(early.scannedAt + 60 * 60 * 1000L, next.scannedAt)
        drive.failing = { _, _, _ -> false }
        assertEquals(3, update(next)!!.items.count { it.width == 40 })
    }

    @Test fun anUnfinishedUploadDriveNeverAnswersIsLeftAfterADay() {
        smallTree()
        val uploaded = Instant.now().minusSeconds(3 * 24 * 3600)
        drive.photo("upload", "f1")
        file("upload").put("createdTime", uploaded.toString())
        var now = scan().copy(scannedAt = uploaded.toEpochMilli() + 60_000)
        var asked = 0
        drive.failing = { _, _, q -> (" or modifiedTime >= '" in q).also { if (it) asked++ } }

        var checks = 0
        do {
            val before = asked
            now = update(now)!!
            checks++
        } while (asked > before && checks < 100)
        assertTrue("$checks", checks in 20..30)
        assertTrue(now.scannedAt > uploaded.toEpochMilli() + 2 * 24 * 3600 * 1000L)
    }

    @Test fun inAnotherTimeZonePhotosAreReadAgainButMusicIsNot() {
        val home = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Athens"))
            smallTree()
            val photos = scan()
            val music = runBlocking { api.scanMusic(root) {} }
            assertNotNull(update(photos))
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            assertNull(update(photos))
            assertNotNull(runBlocking { api.updateMusic(music) })
        } finally {
            TimeZone.setDefault(home)
        }
    }

    @Test fun changesDriveKeepsFailingOnAreAskedForInSmallerPages() {
        smallTree()
        val first = scan()
        drive.mostChanges = 100
        for (i in 1..20) "n$i".let { drive.photo(it, "f1"); drive.changes += it }

        assertSameLibrary(scan(), update(first)!!)
    }

    @Test fun aPhotoWhoseFolderCannotBeSeenIsGone() {
        smallTree()
        val first = scan()
        change("p1") { remove("parents") }
        change("f2") { remove("parents") }

        assertEquals(setOf("p0", "p3"), update(first)!!.items.map { it.id }.toSet())
    }

    @Test fun aTrashedFolderAboveTheLibraryIsNoticed() {
        smallTree()
        val first = scan()
        change("inner") { put("trashed", true) }
        assertSame(first.items, update(first)!!.items)
        drive.rootTrashed = true
        change("outside") { put("trashed", true) }
        assertNull(update(first))
        // No place in the changes to go on from: what comes back with the folder wouldn't be named.
        assertNull(scan().cursor)
    }

    @Test fun readsTheWholeFolderWhenChangesCannotBeTrusted() {
        smallTree()
        val first = scan()
        drive.knowsTokens = false
        assertNull(update(first))
        drive.knowsTokens = true
        account = "other@example.com"
        assertNull(update(first))
        account = null
        assertNull(update(first))
        assertNull(scan().cursor)
        // Somebody else's folder: this account's list may not name every change in it.
        account = "me@example.com"
        drive.owned = false
        assertNull(scan().cursor)
    }

    @Test fun aStarredSongKeepsItsTagsAndANewOneDoesNot() {
        fun song(id: String, version: String, sum: String?) {
            drive.files.removeAll { it.getString("id") == id }
            drive.files += JSONObject().put("id", id).put("name", "$id.mp3").put("mimeType", "audio/mpeg").put("size", "9")
                .put("version", version).putOpt("md5Checksum", sum).put("parents", JSONArray().put("root"))
            drive.changes += id
        }
        song("a", "1", "aa")
        song("b", "1", "bb")
        val first = runBlocking { api.scanMusic(root) {} }
        assertEquals(setOf("a:aa", "b:bb"), first.files.map { it.key }.toSet())

        song("a", "2", "aa")
        assertSame(first.files, runBlocking { api.updateMusic(first) }!!.files)
        song("b", "2", "b2")
        assertEquals(setOf("a:aa", "b:b2"), runBlocking { api.updateMusic(first) }!!.files.map { it.key }.toSet())

        // Read by an older version of the app: the song keeps its key while Drive's version is the same.
        val older = first.copy(files = first.files.map { if (it.id == "a") it.copy(version = "2") else it.copy(version = "1") })
        assertEquals(setOf("a:2", "b:b2"), runBlocking { api.scanMusic(root, older) {} }.files.map { it.key }.toSet())
    }

    @Test fun aThumbnailLinkThatRanOutIsReplacedOnce() {
        val asked = ArrayList<String>()
        val google = Interceptor { chain ->
            val url = chain.request().url
            asked += url.toString()
            val (code, body) = when {
                url.encodedPath.endsWith("/files/p1") -> 200 to """{"thumbnailLink":"https://lh3.googleusercontent.com/new=s220"}"""
                url.encodedPath.endsWith("/files/gone") -> 404 to "{}"
                url.encodedPath.startsWith("/new") -> 200 to "picture"
                else -> 403 to ""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody("text/plain".toMediaType())).build()
        }
        val http = OkHttpClient.Builder().addInterceptor(FreshThumbnails()).addInterceptor(google).build()
        fun load(id: String, px: Int, link: String = "old-$id") = http.newCall(
            Request.Builder().url("https://lh3.googleusercontent.com/$link=s$px")
                .tag(DriveThumb::class.java, DriveThumb("https://lh3.googleusercontent.com/$link=s220", id, px)).build(),
        ).execute().use { it.code to if (it.isSuccessful) it.body!!.string() else "" }

        assertEquals(200 to "picture", load("p1", 384))
        assertEquals("https://lh3.googleusercontent.com/new=s384", asked.last())
        asked.clear()
        assertEquals(200 to "picture", load("p1", 1280))
        assertEquals(listOf("https://lh3.googleusercontent.com/new=s1280"), asked)
        assertEquals(403 to "", load("gone", 384))
        // The photo was replaced in Drive and a check brought its newer link: that one counts.
        asked.clear()
        assertEquals(200 to "picture", load("p1", 384, link = "newer"))
        assertEquals(listOf("https://lh3.googleusercontent.com/newer=s384"), asked)
    }
}
