package com.justdataplease.justviewer.music

import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.FolderRef

data class MusicFile(
    val id: String,
    val name: String,
    val folderId: String,
    val version: String,
    val kind: Kind,
    val size: Long = 0,
) {
    enum class Kind { Audio, Cover, Lyrics }

    val key get() = "$id:$version"
    val stem get() = name.substringBeforeLast('.')
    val extension get() = name.substringAfterLast('.', "").lowercase()

    companion object {
        private val audio = setOf("mp3", "m4a", "m4b", "aac", "flac", "wav", "ogg", "oga", "opus", "amr", "aiff", "alac", "mka")
        private val images = setOf("jpg", "jpeg", "png", "webp", "avif", "heic")
        val lyrics = listOf("lrc", "srt", "vtt", "txt")

        fun from(id: String, name: String, parent: String, version: String, mime: String, size: Long = 0): MusicFile? {
            val ext = name.substringAfterLast('.', "").lowercase()
            val kind = when {
                ext in lyrics -> Kind.Lyrics
                ext in images -> Kind.Cover
                ext in audio || mime.startsWith("audio/", ignoreCase = true) && ext !in setOf("m3u", "m3u8", "pls") -> Kind.Audio
                else -> return null
            }
            return MusicFile(id, name, parent, version, kind, size)
        }
    }
}

data class Tags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val duration: Long = 0,
    val track: Int? = null,
    val disc: Int? = null,
    val embeddedCover: Boolean = false,
)

/** [translations] of the [lyrics] by language code, from files beside the track; see docs/LYRICS-TRANSLATIONS.md. */
data class Song(
    val file: MusicFile, val cover: MusicFile?, val lyrics: MusicFile?,
    val translations: Map<String, MusicFile> = emptyMap(),
)

data class MusicIndex(
    val root: FolderRef,
    val folders: Map<String, DriveFolder>,
    val files: List<MusicFile>,
    val scannedAt: Long = System.currentTimeMillis(),
    /** See [com.justdataplease.justviewer.data.LibraryIndex.cursor]. */
    val cursor: String? = null,
)

/** Keep the directory listing separate from the recursive queue used by Play all and Shuffle. */
class MusicLibrary(val index: MusicIndex, tags: Map<String, Tags>) {
    private val songs = ArrayList<Song>()
    private val ranges = HashMap<String, IntRange>()
    private val direct = HashMap<String, IntRange>()
    /** The names of each folder and those above it, without the root's. */
    private val places = HashMap<String, String>()
    private val children = index.folders.values.groupBy { it.parentId }.mapValues { it.value.sortedWith(folderOrder) }
    val root get() = index.root

    fun playlist(id: String): List<Song> = ranges[id]?.let { songs.subList(it.first, it.last + 1) }.orEmpty()
    fun tracks(id: String): List<Song> = direct[id]?.let { songs.subList(it.first, it.last + 1) }.orEmpty()
    fun folders(id: String) = children[id].orEmpty()

    /** Every folder that holds tracks itself. */
    val albums: List<DriveFolder> by lazy { index.folders.values.filter { it.id in direct }.sortedWith(folderOrder) }

    /** Tracks whose title, artist, album, file name or folders have all the words of [query]. */
    fun search(query: String, tags: Map<String, Tags>): List<Song> {
        val words = query.trim().split(' ').filter { it.isNotEmpty() }
        return songs.filter { song ->
            val t = tags[song.file.key]
            val texts = listOfNotNull(song.file.name, t?.title, t?.artist, t?.album, places[song.file.folderId])
            words.all { word -> texts.any { it.contains(word, true) } }
        }
    }

    fun path(id: String): List<FolderRef> {
        val result = mutableListOf<FolderRef>()
        var folder = index.folders[id]
        while (folder != null && result.size < index.folders.size) {
            result += FolderRef(folder.id, folder.name)
            folder = index.folders[folder.parentId]
        }
        return result.asReversed()
    }

    init {
        val files = index.files.distinctBy { it.id }.groupBy { it.folderId }
        val visited = hashSetOf<String>()
        fun visit(id: String, inherited: MusicFile?, place: String) {
            if (!visited.add(id)) return
            places[id] = place
            val start = songs.size
            val here = files[id].orEmpty().sortedBy { it.name.lowercase() }
            val pictures = here.filter { it.kind == MusicFile.Kind.Cover }
            val art = pictures.associateBy { it.stem.lowercase() }
            val common = coverNames.firstNotNullOfOrNull { art[it] }
                ?: art[index.folders[id]?.name?.lowercase()]
            val audio = here.filter { it.kind == MusicFile.Kind.Audio }
            val fallback = common ?: pictures.singleOrNull()?.takeUnless { pic ->
                audio.any { it.stem.equals(pic.stem, true) }
            }
            val texts = HashMap<String, MusicFile>()
            val translations = HashMap<String, MutableMap<String, MusicFile>>()
            here.filter { it.kind == MusicFile.Kind.Lyrics }.sortedBy { MusicFile.lyrics.indexOf(it.extension) }.forEach {
                val stem = it.stem.lowercase()
                texts.putIfAbsent(stem, it)
                val code = stem.substringAfterLast('.', "")
                // "gr" is the country, but many write it for the language.
                if (language.matches(code)) translations.getOrPut(stem.substringBeforeLast('.')) { LinkedHashMap() }
                    .putIfAbsent(if (code == "gr") "el" else code.substringBefore('-'), it)
            }
            // Tags give the order only on a whole album. In a playlist folder they number the tracks of other albums, and
            // tracks not read yet would go before or after the rest.
            val known = audio.map { tags[it.key] }
            val album = null !in known && known.distinctBy { it?.album }.size == 1
            fun numbers(file: MusicFile) = if (album) tags[file.key] else null
            val order = compareBy<MusicFile> { numbers(it)?.disc ?: 1 }
                .thenBy { numbers(it)?.track ?: leadingNumber.find(it.name)?.value?.toIntOrNull() ?: Int.MAX_VALUE }
                .thenBy { it.name.lowercase() }.thenBy { it.id }
            for (file in audio.sortedWith(order)) {
                val stem = file.stem.lowercase()
                val inLanguages = translations[stem].orEmpty()
                val text = texts[stem] ?: inLanguages.values.firstOrNull()
                songs += Song(file, art[stem] ?: fallback ?: inherited, text, inLanguages.filterValues { it != text })
            }
            if (start < songs.size) direct[id] = start until songs.size
            folders(id).forEach { visit(it.id, common ?: inherited, "$place/${it.name}") }
            if (start < songs.size) ranges[id] = start until songs.size
        }
        visit(root.id, null, "")
    }

    companion object {
        private val coverNames = listOf("cover", "folder", "front", "album", "albumart", "artwork")
        private val leadingNumber = Regex("""^\d+""")
        private val language = Regex("""[a-z]{2,3}(-[a-z]{2,4})?""")
        private val folderOrder = compareBy<DriveFolder> { it.name.lowercase() }.thenBy { it.id }

        /** "cover.jpg", "AlbumArtSmall.jpg", or a picture named after one of [folders]: its own and the ones above. */
        fun isCover(name: String, folders: List<String>): Boolean {
            val stem = name.substringBeforeLast('.')
            return stem.lowercase() in coverNames || stem.startsWith("albumart", true) || folders.any { it.equals(stem, true) }
        }
    }
}
