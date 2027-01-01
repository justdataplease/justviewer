package com.justdataplease.justviewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class LibraryTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 10, 29)

    private fun media(id: String, day: LocalDate, folder: String = "root", name: String = "IMG_$id.jpg", hour: Int = 12) = Media(
        id = id, name = name, mimeType = if (name.endsWith(".mp4")) "video/mp4" else "image/jpeg", folderId = folder,
        takenAt = LocalDateTime.of(day.year, day.month, day.dayOfMonth, hour, 0).atZone(zone).toInstant().toEpochMilli(),
        dateSource = DateSource.Camera, createdAt = 0, modifiedAt = 0, size = 1, width = 4000, height = 3000, durationMs = 0,
        thumbnailLink = null, webViewLink = null, description = null, cameraMake = "Google", cameraModel = "Pixel 8",
        aperture = null, exposureTime = null, iso = null, focalLength = null, latitude = null, longitude = null,
    )

    private val index = LibraryIndex(
        root = FolderRef("root", "Camera uploads"),
        includeSubfolders = true,
        items = listOf(
            media("a", today),
            media("b", today, hour = 9),
            media("c", today.minusDays(1), folder = "trips"),
            media("d", LocalDate.of(2025, 10, 29), folder = "naxos"),
            media("e", LocalDate.of(2023, 10, 29), folder = "naxos", name = "Screenshot_20231029-120000.png"),
            media("f", LocalDate.of(2024, 3, 3), folder = "naxos", name = "VID_20240303_120000.mp4"),
        ),
        folders = mapOf(
            "root" to DriveFolder("root", "Camera uploads", null),
            "trips" to DriveFolder("trips", "Trips", "root"),
            "naxos" to DriveFolder("naxos", "Naxos", "trips"),
        ),
        scannedAt = 0,
    )

    @Test fun dayHeadersGroupConsecutiveDays() {
        val entries = Library.gridEntries(Library.newestFirst(index.items), byMonth = false, zone = zone, today = today, locale = Locale.US)
        val headers = entries.filterIsInstance<GridEntry.Header>().map { it.title }
        assertEquals(listOf("Today", "Yesterday", "Wed, Oct 29, 2025", "Sun, Mar 3, 2024", "Sun, Oct 29, 2023"), headers)
        val first = entries.first() as GridEntry.Header
        assertEquals(0..1, first.first..first.last)
    }

    @Test fun monthHeaders() {
        val entries = Library.gridEntries(Library.newestFirst(index.items), byMonth = true, zone = zone, today = today, locale = Locale.US)
        assertEquals(listOf("October", "October 2025", "March 2024", "October 2023"), entries.filterIsInstance<GridEntry.Header>().map { it.title })
        assertEquals(index.items.size, entries.count { it is GridEntry.Cell })
    }

    @Test fun albumsAreFoldersWithTheirPath() {
        val albums = Library.albums(index)
        assertEquals(listOf("Trips", "Naxos"), albums.map { it.title })
        assertEquals("Trips", albums.first { it.folderId == "naxos" }.path)
        assertEquals(3, albums.first { it.folderId == "naxos" }.count)
        assertTrue(Library.albums(index, archived = setOf("c")).none { it.folderId == "trips" })
    }

    @Test fun coversOfTheMusicFolderAreNotPhotos() {
        fun picture(id: String, folder: String, name: String) =
            media(id, today, folder, name).copy(cameraMake = null, cameraModel = null)
        val mixed = index.copy(
            items = index.items + listOf(
                picture("c1", "album", "cover.jpg"), picture("c2", "album", "AlbumArtSmall.jpg"), picture("c3", "cd1", "Back To Black.png"),
                picture("c4", "live", "folder.jpg"), picture("c5", "live", "concert.jpg"), picture("c6", "trips", "cover.jpg"),
            ),
            folders = index.folders + listOf(
                DriveFolder("music", "Music", "root"), DriveFolder("album", "Back To Black", "music"),
                DriveFolder("cd1", "CD1", "album"), DriveFolder("live", "Live", "music"),
            ).associateBy { it.id },
        )
        fun hidden(music: String?, favorites: Set<String> = emptySet()) =
            (mixed.items - Library.withoutCovers(mixed, music, favorites).items.toSet()).map { it.id }

        // A folder that also holds an ordinary photo stays whole, and nothing outside the music folder is touched.
        assertEquals(listOf("c1", "c2", "c3"), hidden("music"))
        assertEquals(listOf("c1", "c3"), hidden("music", favorites = setOf("c2")))
        assertTrue(hidden(null).isEmpty() && hidden("root").isEmpty() && hidden("content://music").isEmpty())
        assertEquals(listOf("Trips", "Live", "Naxos"), Library.albums(Library.withoutCovers(mixed, "music")).map { it.title }.sortedBy { listOf("Trips", "Live", "Naxos").indexOf(it) })
    }

    @Test fun onThisDaySkipsScreenshotsAndThisYear() {
        val memories = Library.onThisDay(index.items, zone, today)
        assertEquals(listOf(1), memories.map { it.yearsAgo })
        assertEquals(listOf("d"), memories.single().items.map { it.id })
    }

    @Test fun searchMatchesEveryWord() {
        val corpus = index.items.map { it to Library.searchText(it, index, zone, Locale.US) }
        assertEquals(listOf("d", "e", "f"), Library.search(corpus, "naxos", emptySet(), Locale.US).map { it.id })
        assertEquals(listOf("f"), Library.search(corpus, "Naxos videos", emptySet(), Locale.US).map { it.id })
        assertEquals(listOf("e"), Library.search(corpus, "screenshots 2023", emptySet(), Locale.US).map { it.id })
        assertEquals(listOf("a"), Library.search(corpus, "favorites pixel", setOf("a"), Locale.US).map { it.id })
        assertEquals(listOf("d"), Library.search(corpus, "october 2025", emptySet(), Locale.US).map { it.id })
    }

    @Test fun cameraNameAvoidsRepeatingTheMaker() {
        assertEquals("Google Pixel 8", media("x", today).camera)
        assertEquals("Canon EOS R5", media("x", today).copy(cameraMake = "Canon", cameraModel = "Canon EOS R5").camera)
    }
}
