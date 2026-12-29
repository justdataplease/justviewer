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

data class Song(val file: MusicFile, val cover: MusicFile?, val lyrics: MusicFile?)

data class MusicIndex(
    val root: FolderRef,
    val folders: Map<String, DriveFolder>,
    val files: List<MusicFile>,
    val scannedAt: Long = System.currentTimeMillis(),
)

/** A single ordered list. Each playlist is a contiguous slice, including every descendant exactly once. */
class MusicLibrary(val index: MusicIndex, tags: Map<String, Tags>) {
    private val songs = ArrayList<Song>()
    private val ranges = HashMap<String, IntRange>()
    private val children = index.folders.values.groupBy { it.parentId }
    val root get() = index.root

    fun playlist(id: String): List<Song> = ranges[id]?.let { songs.subList(it.first, it.last + 1) }.orEmpty()
    fun folders(id: String) = children[id].orEmpty().filter { it.id in ranges }.sortedWith(folderOrder)

    init {
        val files = index.files.distinctBy { it.id }.groupBy { it.folderId }
        val visited = hashSetOf<String>()
        fun visit(id: String, inherited: MusicFile?) {
            if (!visited.add(id)) return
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
            val translations = HashMap<String, MusicFile>()
            here.filter { it.kind == MusicFile.Kind.Lyrics }.sortedBy { MusicFile.lyrics.indexOf(it.extension) }.forEach {
                val stem = it.stem.lowercase()
                texts.putIfAbsent(stem, it)
                if (language.matches(stem.substringAfterLast('.', ""))) translations.putIfAbsent(stem.substringBeforeLast('.'), it)
            }
            val order = compareBy<MusicFile> { tags[it.key]?.disc ?: 1 }
                .thenBy { tags[it.key]?.track ?: leadingNumber.find(it.name)?.value?.toIntOrNull() ?: Int.MAX_VALUE }
                .thenBy { it.name.lowercase() }.thenBy { it.id }
            for (file in audio.sortedWith(order)) {
                val stem = file.stem.lowercase()
                val text = texts[stem] ?: translations[stem]
                songs += Song(file, art[stem] ?: fallback ?: inherited, text)
            }
            children[id].orEmpty().sortedWith(folderOrder).forEach { visit(it.id, common ?: inherited) }
            if (start < songs.size) ranges[id] = start until songs.size
        }
        visit(root.id, null)
    }

    private companion object {
        val coverNames = listOf("cover", "folder", "front", "album", "albumart", "artwork")
        val leadingNumber = Regex("""^\d+""")
        val language = Regex("""[a-z]{2,3}(-[a-z]{2,4})?""")
        val folderOrder = compareBy<DriveFolder> { it.name.lowercase() }.thenBy { it.id }
    }
}
