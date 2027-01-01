package com.justdataplease.justviewer.data

import com.justdataplease.justviewer.music.MusicLibrary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** A folder shown as an album: the folder's own photos and videos, newest first. */
data class Album(val folderId: String, val title: String, val path: String, val cover: Media, val count: Int)

/** "On this day" photos from one earlier year. */
data class Memory(val yearsAgo: Int, val items: List<Media>)

/** Rows of a photo grid: a date header spanning the line, or one photo. */
sealed interface GridEntry {
    val key: String

    data class Header(override val key: String, val title: String, val first: Int, val last: Int) : GridEntry
    data class Cell(override val key: String, val item: Media, val position: Int) : GridEntry
}

/** Grid zoom levels: columns, and whether headers group by day or by month. */
object GridLevels {
    val columns = intArrayOf(2, 3, 4, 6, 9)
    const val DEFAULT = 1
    fun byMonth(level: Int) = level >= 3
    fun clamp(level: Int) = level.coerceIn(0, columns.size - 1)
}

object Library {

    /**
     * The gallery without the covers in the [music] folder, when that folder lies inside the gallery's. A folder's
     * pictures go only when every one of them is named like a cover, so photos kept beside the music stay.
     */
    fun withoutCovers(index: LibraryIndex, music: String?, favorites: Set<String> = emptySet()): LibraryIndex {
        if (music == null || music == index.root.id || music !in index.folders) return index
        val covers = HashSet<String>()
        for ((folder, media) in index.items.groupBy { it.folderId }) {
            val path = generateSequence(index.folders[folder]) { if (it.id == music) null else index.folders[it.parentId] }.take(32).toList()
            if (path.lastOrNull()?.id != music) continue
            val names = path.map { it.name }
            val pictures = media.filter { !it.isVideo }
            if (pictures.all { MusicLibrary.isCover(it.name, names) }) {
                pictures.filter { it.camera == null && it.id !in favorites }.mapTo(covers) { it.id }
            }
        }
        // Nothing but covers: better shown than an empty gallery.
        return if (covers.isEmpty() || covers.size == index.items.size) index else index.copy(items = index.items.filter { it.id !in covers })
    }

    fun newestFirst(items: List<Media>): List<Media> = items.sortedWith(compareByDescending<Media> { it.takenAt }.thenBy { it.name })

    /** Header + cell rows for [items] (already sorted newest first). */
    fun gridEntries(
        items: List<Media>,
        byMonth: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
        locale: Locale = Locale.getDefault(),
    ): List<GridEntry> {
        val out = ArrayList<GridEntry>(items.size + items.size / 4)
        var i = 0
        while (i < items.size) {
            val day = localDate(items[i].takenAt, zone)
            val group = if (byMonth) day.withDayOfMonth(1) else day
            var j = i
            while (j + 1 < items.size && sameGroup(localDate(items[j + 1].takenAt, zone), group, byMonth)) j++
            val title = if (byMonth) monthTitle(group, today, locale) else dayTitle(group, today, locale)
            out += GridEntry.Header("h:$group", title, i, j)
            for (k in i..j) out += GridEntry.Cell(items[k].id, items[k], k)
            i = j + 1
        }
        return out
    }

    fun dayTitle(day: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String = when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEE, MMM d" else "EEE, MMM d, yyyy", locale))
    }

    fun monthTitle(month: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String =
        if (month.year == today.year) month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        else month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))

    /** Short label for the fast-scroll bubble. */
    fun scrollLabel(millis: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        localDate(millis, zone).format(DateTimeFormatter.ofPattern("LLL yyyy", locale))

    /** Folders that directly hold photos or videos, most recently active first. */
    fun albums(index: LibraryIndex, archived: Set<String> = emptySet()): List<Album> {
        val byFolder = index.items.filter { it.id !in archived && it.folderId != null && it.folderId != index.root.id }.groupBy { it.folderId!! }
        return byFolder.mapNotNull { (folderId, media) ->
            val folder = index.folders[folderId] ?: return@mapNotNull null
            val cover = media.maxBy { it.takenAt }
            Album(folderId, folder.name, folderPath(folder.parentId, index), cover, media.size)
        }.sortedByDescending { it.cover.takenAt }
    }

    /** "Trips / 2023" for a folder's parents below the library root; empty at the top level. */
    fun folderPath(parentId: String?, index: LibraryIndex): String {
        val names = ArrayList<String>()
        var id = parentId
        var guard = 0
        while (id != null && id != index.root.id && guard++ < 32) {
            val folder = index.folders[id] ?: break
            names += folder.name
            id = folder.parentId
        }
        return names.asReversed().joinToString(" / ")
    }

    /** Photos taken on today's date in earlier years, latest year first. */
    fun onThisDay(items: List<Media>, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): List<Memory> =
        items.asSequence()
            .filter { !it.isScreenshot }
            .map { it to localDate(it.takenAt, zone) }
            .filter { (_, d) -> d.year < today.year && d.monthValue == today.monthValue && d.dayOfMonth == today.dayOfMonth }
            .groupBy({ today.year - it.second.year }, { it.first })
            .map { (years, media) -> Memory(years, newestFirst(media).asReversed()) }
            .sortedBy { it.yearsAgo }

    /** Lower-case text each photo can be found by: name, folder path, camera, date words and kind. */
    fun searchText(item: Media, index: LibraryIndex, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val day = localDate(item.takenAt, zone)
        val folder = item.folderId?.let { index.folders[it] }
        return buildString {
            append(item.name).append(' ')
            folder?.let { append(it.name).append(' ').append(folderPath(it.parentId, index)).append(' ') }
            item.camera?.let { append(it).append(' ') }
            item.description?.let { append(it).append(' ') }
            append(day.year).append(' ')
            append(day.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)).append(' ')
            append(day.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)).append(' ')
            append(day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)).append(' ')
            append(if (item.isVideo) "video " else "photo ")
            if (item.isGif) append("gif ")
            if (item.isScreenshot) append("screenshot ")
            if (item.hasLocation) append("location ")
        }.lowercase(locale)
    }

    /** Every word of [query] must appear; "favorites" matches the phone's favorites. */
    fun search(
        corpus: List<Pair<Media, String>>,
        query: String,
        favorites: Set<String>,
        locale: Locale = Locale.getDefault(),
    ): List<Media> {
        val words = query.lowercase(locale).split(Regex("\\s+")).filter { it.isNotBlank() }.map(::singular)
        if (words.isEmpty()) return emptyList()
        val wantFavorites = "favorite" in words || "favourite" in words
        val textWords = words.filter { it != "favorite" && it != "favourite" }
        return corpus.filter { (media, text) ->
            (!wantFavorites || media.id in favorites) && textWords.all { it in text }
        }.map { it.first }
    }

    private fun singular(word: String) = when (word) {
        "videos", "photos", "screenshots", "gifs", "favorites", "favourites" -> word.dropLast(1)
        else -> word
    }

    private fun sameGroup(day: LocalDate, group: LocalDate, byMonth: Boolean) =
        if (byMonth) day.year == group.year && day.month == group.month else day == group

    fun localDate(millis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
}
