package com.justdataplease.justviewer.music

import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.FolderRef
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MusicLibraryTest {
    private val root = FolderRef("root", "Music", "drive")
    private val folders = listOf(
        DriveFolder("root", "Music", null), DriveFolder("group", "Group", "root"),
        DriveFolder("one", "Album", "group"), DriveFolder("two", "Album", "group"),
        DriveFolder("other", "Other", "root"), DriveFolder("empty", "Empty", "group"),
    ).associateBy { it.id }

    private fun file(folder: String, name: String) =
        MusicFile.from("$folder/$name", name, folder, "7", "application/octet-stream")!!

    private val index = MusicIndex(root, folders, listOf(
        file("root", "Intro.MP3"), file("one", "10. Finale.ogg"), file("one", "2. Song.flac"),
        file("two", "2. Song.flac"), file("other", "End.m4a"), file("one", "2. Song.flac"),
        file("group", "cover.jpg"), file("one", "folder.PNG"), file("one", "10. Finale.webp"),
        file("one", "2. Song.srt"), file("one", "2. Song.LRC"), file("two", "2. Song.en.vtt"),
        file("empty", "cover.jpg"), file("empty", "text.txt"),
    ), 123)

    @Test fun everyParentIsAPlaylistAndTracksOccurOnce() {
        val library = MusicLibrary(index, emptyMap())
        assertEquals(listOf("group","other"), library.folders("root").map { it.id })
        assertEquals(listOf("one", "two", "empty"), library.folders("group").map { it.id })
        assertEquals(listOf("one/2. Song.flac", "one/10. Finale.ogg", "two/2. Song.flac"),
            library.playlist("group").map { it.file.id })
        val shuffled = library.playlist("root").shuffled()
        assertEquals(5, shuffled.size)
        assertEquals(5, shuffled.distinctBy { it.file.id }.size)
        assertTrue(library.playlist("empty").isEmpty())
    }

    @Test fun browseOneLevelEvenWhenAParentHasNoDirectSongs() {
        val library = MusicLibrary(index, emptyMap())
        assertEquals(listOf("Intro.MP3"), library.tracks("root").map { it.file.name })
        assertEquals(listOf("Group", "Other"), library.folders("root").map { it.name })
        assertTrue(library.tracks("group").isEmpty())
        assertEquals(3, library.folders("group").size)
        assertEquals(listOf("root", "group", "one"), library.path("one").map { it.id })
        assertEquals(listOf("one", "one"), library.tracks("one").map { it.file.folderId })
        assertEquals(listOf("two"), library.tracks("two").map { it.file.folderId })
        assertTrue(library.tracks("empty").isEmpty())
        assertEquals(3, library.playlist("group").size)
        assertEquals(5, library.playlist("root").size)
    }

    @Test fun albumsAreTheFoldersThatHoldTracks() {
        val library = MusicLibrary(index, emptyMap())
        // "Group" only has folders and "Empty" only a picture.
        assertEquals(listOf("one", "two", "root", "other"), library.albums.map { it.id })
        assertTrue(library.albums.all { library.tracks(it.id).isNotEmpty() })
    }

    @Test fun searchNeedsEveryWordSomewhere() {
        val library = MusicLibrary(index, emptyMap())
        val tags = mapOf(file("other", "End.m4a").key to Tags("Goodbye", "Étoile Noire", "Last Days"))
        fun found(query: String) = library.search(query, tags).map { it.file.id }
        assertEquals(listOf("one/2. Song.flac", "two/2. Song.flac"), found("song"))
        assertEquals(listOf("other/End.m4a"), found("  noire  GOODBYE "))
        // The folder's name counts too, also together with the file's.
        assertEquals(listOf("one/10. Finale.ogg"), found("album finale"))
        assertTrue(found("goodbye finale").isEmpty())
        // So do the folders above it, but not the one all music is in.
        assertEquals(3, found("group").size)
        assertTrue(found("music").isEmpty())
    }

    @Test fun matchSidecarsByStemInTheirFolderAndInheritCommonCovers() {
        val library = MusicLibrary(index, emptyMap())
        val first = library.playlist("one")
        assertEquals("folder.PNG", first[0].cover?.name)
        assertEquals("10. Finale.webp", first[1].cover?.name)
        assertEquals("2. Song.LRC", first[0].lyrics?.name)
        val second = library.playlist("two").single()
        assertEquals("2. Song.en.vtt", second.lyrics?.name)
        assertEquals("group/cover.jpg", second.cover?.id)
        assertNull(library.playlist("other").first().lyrics)
        assertNull(library.playlist("other").first().cover)
    }

    @Test fun translationsBesideATrackAreFoundByLanguage() {
        fun song(vararg names: String) =
            MusicLibrary(MusicIndex(root, folders, names.map { file("one", it) }, 123), emptyMap()).playlist("one").single()
        val both = song("A.mp3", "A.lrc", "A.en.lrc", "A.en.txt", "a.EL.lrc", "A.cover.txt", "B.en.lrc")
        assertEquals("A.lrc", both.lyrics?.name)
        assertEquals(mapOf("en" to "A.en.lrc", "el" to "a.EL.lrc"), both.translations.mapValues { it.value.name })
        assertEquals(setOf("el", "en"), song("A.mp3", "A.lrc", "A.gr.lrc", "A.en-US.lrc").translations.keys)
        // Without lyrics of its own, the first language stands in for them, and isn't its own translation.
        val alone = song("A.mp3", "A.el.lrc", "A.en.lrc")
        assertEquals("A.el.lrc", alone.lyrics?.name)
        assertEquals(setOf("en"), alone.translations.keys)
        assertTrue(song("A.mp3", "A.lrc").translations.isEmpty())
    }

    @Test fun playlistFolderKeepsItsOwnOrderOnceTagsAreKnown() {
        val names = listOf("001 - A.mp3", "002 - B.mp3", "003 - C.mp3")
        val mix = MusicIndex(root, folders, names.map { file("one", it) }, 123)
        fun order(vararg tags: Tags) =
            MusicLibrary(mix, mix.files.map { it.key }.zip(tags).toMap()).playlist("one").map { it.file.name }
        // Each track has its number on its own album; on one album the tags decide.
        assertEquals(names, order(Tags(album = "X", track = 9), Tags(album = "Y", track = 4, disc = 2), Tags(album = "Z", track = 1)))
        assertEquals(names.reversed(), order(Tags(album = "X", track = 3), Tags(album = "X", track = 2), Tags(album = "X", track = 1)))
        // Only the first tracks of a second disc read so far: the rest don't jump ahead of them.
        assertEquals(names, order(Tags(album = "X", track = 1, disc = 2)))
    }

    @Test fun flacTagsAreReadWithoutTheirLargeCover() {
        fun block(type: Int, size: Int, last: Boolean = false) =
            byteArrayOf((type or if (last) 0x80 else 0).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())
        fun flac(vararg parts: ByteArray) = parts.fold("fLaC".toByteArray()) { all, part -> all + part }
        val info = block(0, 34) + ByteArray(34)
        val comment = block(4, 200) + ByteArray(200)
        val head = flac(info, comment, block(6, 900_000, last = true), ByteArray(5_000))
        val expected = head.copyOf().also { it[4 + 38] = 0x84.toByte() }
        assertArrayEquals(expected, head.copyOf().also { endBeforePicture(it) })
        val padded = flac(info, comment, block(1, 900_000), ByteArray(5_000))
        assertArrayEquals(padded.copyOf().also { it[4 + 38] = 0x84.toByte() }, padded.copyOf().also { endBeforePicture(it) })
        // A cover within the budget is kept; without tags before it, or in another format, nothing changes.
        for (same in listOf(
            flac(info, block(3, 18) + ByteArray(18), block(6, 900_000), ByteArray(99)),
            flac(info, comment, block(6, 9_000, last = true), ByteArray(9_000)), flac(info, block(6, 900_000), ByteArray(99)),
            flac(info, block(4, 200, last = true), ByteArray(300)), "ID3".toByteArray() + ByteArray(50), ByteArray(0),
        )) assertArrayEquals(same, same.copyOf().also { endBeforePicture(it) })
    }

    @Test fun restoreMetadataAndInvalidateChangedFiles() {
        val saved = MusicCodec.decode(MusicCodec.encode(index))
        assertEquals(index, saved)
        val tags = Tags("Title", "Artist", "Album", 89500, 1, 1, embeddedCover = true)
        assertEquals(tags, MusicCodec.tags(JSONObject(MusicCodec.encode(tags).toString())))
        val last = file("one", "10. Finale.ogg")
        val other = file("one", "2. Song.flac").key to tags.copy(track = 2)
        assertEquals(last, MusicLibrary(saved, mapOf(last.key to tags, other)).playlist("one").first().file)
        assertNotEquals(last.key, last.copy(version = "8").key)
        assertNotEquals(last, MusicLibrary(saved, mapOf(last.copy(version = "8").key to tags, other)).playlist("one").first().file)
    }

    @Test fun resumeQueueKeepsOrderAndOnlySeeksWhenTheSameFileIsPresent() {
        val library = MusicLibrary(index, emptyMap())
        val list = library.playlist(root.id).reversed()
        val keys = list.map { it.file.key }
        val saved = listOf("removed") + keys
        assertEquals(SavedQueue(list, 2, 4000), SavedQueue.restore(library, saved, keys[2], 4000))
        assertEquals(SavedQueue(list, 0, 0), SavedQueue.restore(library, saved, "removed", 4000))
        assertNull(SavedQueue.restore(library, listOf("removed"), "removed", 4000))
    }

    @Test fun fileClassificationIsSeparateFromGallery() {
        assertEquals(MusicFile.Kind.Audio, MusicFile.from("id", "track", "f", "v", "audio/mpeg")?.kind)
        assertNull(MusicFile.from("id", "clip.mp4", "f", "v", "video/mp4"))
        assertNull(MusicFile.from("id", "list.m3u", "f", "v", "audio/x-mpegurl"))
    }

    @Test fun randomTagReadsReuseBlocksAndStopAtTheBudget() {
        val fetched = mutableListOf<Pair<Long, Int>>()
        val block = 64 * 1024
        val pages = TagPages(block * 10L + 10) { start, length ->
            fetched.add(start to length)
            ByteArray(length) { (it % 100).toByte() }
        }
        val data = ByteArray(50)
        assertEquals(20, pages.read(25, data, 3, 20))
        assertEquals(25, data[3].toInt())
        assertEquals(50, pages.read(200, data, 0, 50))
        assertEquals(1, fetched.size)
        assertEquals(5, pages.read(block * 10L + 5, data, 0, 50))
        assertEquals(block * 10L to 10, fetched.last())
        assertEquals(-1, pages.read(block * 10L + 10, data, 0, 50))
        for (i in 1..8) pages.read(block * i.toLong(), data, 0, 50)
        assertEquals(4, fetched.size)
        assertTrue(fetched.sumOf { it.second } <= 256 * 1024)
        assertEquals(-1, pages.read(block * 7L, data, 0, 50))
        assertEquals(50, pages.read(0, data, 0, 50))
    }

    @Test fun lrcRepeatsAndOffset() {
        val text = Lyrics.parse("[offset:+100]\n[00:04.25][00:13.6]Test A\n[00:07.003]Test B")
        assertEquals(listOf(4150L, 6903L, 13500L), text.map { it.start })
        assertEquals(-1, Lyrics.active(text, 0))
        assertEquals(1, Lyrics.active(text, 7500))
        assertEquals("Test A", text.last().text)
    }

    @Test fun subtitlesRespectGapsAndPlainTextDoesNotScroll() {
        val srt = Lyrics.parse("\uFEFF1\r\n00:00:01,000 --> 00:00:05,123\r\n<i>First</i>\r\nline\r\n\r\n2\r\n00:00:07,000 --> 00:00:10,000\r\nSecond")
        assertEquals("First\nline", srt[0].text)
        assertEquals(0, Lyrics.active(srt, 5122))
        assertEquals(-1, Lyrics.active(srt, 5123))
        assertEquals(1, Lyrics.active(srt, 7000))
        assertEquals(LyricLine(1250, 5040, "Test"), Lyrics.parse("WEBVTT\n\n00:01.250 --> 00:05.040 align:start\nTest").single())
        assertEquals(-1, Lyrics.active(Lyrics.parse("Plain\ntext"), 5000))
    }

    @Test fun plainLyricsKeepTheGapsBetweenVerses() {
        val plain = Lyrics.parse("\uFEFF\r\nOne\r\n two \r\n\r\nThree\r\n\r\n")
        assertEquals(listOf("One", "two", "", "Three"), plain.map { it.text })
        assertTrue(plain.all { it.start == null })
        assertTrue(Lyrics.parse(" \r\n\r\n").isEmpty())
    }

    @Test fun aTranslationFileGoesUnderTheLinesWithTheSameTime() {
        fun under(lyrics: String, translation: String) = Lyrics.under(Lyrics.parse(lyrics), Lyrics.parse(translation))
        val song = "[00:01.00][00:09.00]Ήλιε μου\n[00:03.00]Oh yeah\n[00:05.00]Έλα\n[00:05.00]Πάμε"
        assertEquals(listOf("My sun", null, "Come", "Let's go", "My sun"),
            under(song, "[00:01.00][00:09.00]My sun\n[00:03.00]Oh yeah\n[00:05.00]Come\n[00:05.00]Let's go"))
        // A line that is missing leaves only its own place empty.
        assertEquals(listOf("My sun", null, "Come", null, null), under(song, "[00:05.00]Come\n[00:01.000]My sun"))
        // Another version of the song, and a file that was never translated.
        assertNull(under(song, "[00:02.00]My sun\n[00:04.00]Come"))
        assertNull(under(song, song))
        assertNull(under(song, "My sun\nOh yeah\nCome\nLet's go\nMy sun"))
        assertNull(under(song, ""))
    }

    @Test fun aPlainTranslationNeedsTheSameLines() {
        fun under(lyrics: String, translation: String) = Lyrics.under(Lyrics.parse(lyrics), Lyrics.parse(translation))
        assertEquals(listOf("One", null, "Two"), under("Ένα\n\nΔύο", "One\n\nTwo\n"))
        assertNull(under("Ένα\n\nΔύο", "One\nTwo"))
    }
}
