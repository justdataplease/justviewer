package com.justdataplease.justviewer.music

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import androidx.core.util.readText
import androidx.core.util.writeText
import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LastCheck
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** The music root and tags are independent of the gallery and its subfolder switch. */
class MusicStore(context: Context) {
    private val dir = File(context.filesDir, "music").apply { mkdirs() }

    // Ids can be longer than a file name may be: a folder on the phone has its whole path in it.
    private fun name(folderId: String) = UUID.nameUUIDFromBytes(folderId.toByteArray()).toString()
    private fun saved(folderId: String) = File(dir, name(folderId) + ".json")
    private fun lastCheck(folderId: String) = LastCheck(File(dir, name(folderId) + ".check"))

    /** Up to 0.8.0 there was one list, for the folder that is open. */
    private val single = File(context.filesDir, "music.json")
    private val singleCheck = File(context.filesDir, "music.check")
    private val tags = context.getSharedPreferences("song_tags", Context.MODE_PRIVATE)
    private val order = context.getSharedPreferences("music_queue", Context.MODE_PRIVATE)
    private val cursor = context.getSharedPreferences("music_position", Context.MODE_PRIVATE)

    fun saveQueue(songs: List<Song>) {
        order.edit { putString("keys", JSONArray(songs.map { it.file.key }).toString()) }
    }

    fun savePosition(key: String, ms: Long) {
        cursor.edit { putString("key", key).putLong("ms", ms) }
    }

    fun loadQueue(library: MusicLibrary): SavedQueue? = runCatching {
        val keys = JSONArray(order.getString("keys", null) ?: return null)
        SavedQueue.restore(library, List(keys.length()) { keys.getString(it) },
            cursor.getString("key", null), cursor.getLong("ms", 0))
    }.getOrNull()

    fun clearQueue() {
        order.edit { clear() }
        cursor.edit { clear() }
    }

    @Synchronized fun load(folderId: String): MusicIndex? {
        if (single.exists()) {
            runCatching { MusicCodec.decode(AtomicFile(single).readText()).root.id }.onSuccess { owner ->
                single.renameTo(saved(owner))
                singleCheck.renameTo(File(dir, name(owner) + ".check"))
            }
            single.delete()
            singleCheck.delete()
        }
        val index = runCatching { MusicCodec.decode(AtomicFile(saved(folderId)).readText()) }.getOrNull() ?: return null
        if (index.root.id != folderId) return null
        val (at, cursor) = lastCheck(folderId).since(index.scannedAt) ?: return index
        return index.copy(scannedAt = at, cursor = cursor)
    }

    /** See [com.justdataplease.justviewer.data.IndexStore]. */
    private var unwritten: String? = null

    /** For a check that found the music as it was. */
    @Synchronized fun saveCheck(index: MusicIndex) =
        if (unwritten == index.root.id) save(index) else lastCheck(index.root.id).save(index.scannedAt, index.cursor)

    @Synchronized fun save(index: MusicIndex) {
        unwritten = index.root.id
        AtomicFile(saved(index.root.id)).writeText(MusicCodec.encode(index))
        unwritten = null
    }

    /** A folder that left the recent list; its tags stay, as its songs can be in another folder too. */
    @Synchronized fun delete(folderId: String) {
        AtomicFile(saved(folderId)).delete()
        lastCheck(folderId).delete()
    }

    fun readTags(index: MusicIndex): Map<String, Tags> = buildMap {
        for (f in index.files) {
            val value = tags.getString(f.key, null) ?: continue
            runCatching { MusicCodec.tags(JSONObject(value)) }.getOrNull()?.let { put(f.key, it) }
        }
    }

    fun update(batch: Map<String, Tags>) {
        tags.edit { batch.forEach { (key, value) -> putString(key, MusicCodec.encode(value).toString()) } }
    }

    @Synchronized fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        single.delete()
        singleCheck.delete()
        tags.edit { clear() }
    }
}

data class SavedQueue(val songs: List<Song>, val index: Int, val position: Long) {
    companion object {
        /** Changed or removed files cannot reuse an old cache key or playback position. */
        fun restore(library: MusicLibrary, keys: List<String>, current: String?, position: Long): SavedQueue? {
            val songs = library.playlist(library.root.id).associateBy { it.file.key }
            val queue = keys.distinct().mapNotNull(songs::get)
            if (queue.isEmpty()) return null
            val index = queue.indexOfFirst { it.file.key == current }
            return if (index < 0) SavedQueue(queue, 0, 0) else SavedQueue(queue, index, position.coerceAtLeast(0))
        }
    }
}

object MusicCodec {
    fun encode(index: MusicIndex) = JSONObject().apply {
        put("id", index.root.id).put("name", index.root.name).putOpt("drive", index.root.driveId)
        put("at", index.scannedAt).putOpt("cursor", index.cursor)
        put("folders", JSONArray().apply {
            index.folders.values.forEach { put(JSONObject().put("id", it.id).put("n", it.name).putOpt("p", it.parentId)) }
        })
        put("files", JSONArray().apply {
            index.files.forEach { put(JSONObject().put("id", it.id).put("n", it.name).put("p", it.folderId)
                .put("v", it.version).put("kind", it.kind.name).put("size", it.size)) }
        })
    }.toString()

    fun decode(text: String): MusicIndex {
        val json = JSONObject(text)
        val root = FolderRef(json.getString("id"), json.getString("name"), json.optString("drive").ifBlank { null })
        val folders = json.getJSONArray("folders")
        val files = json.getJSONArray("files")
        return MusicIndex(root, List(folders.length()) {
            val f = folders.getJSONObject(it)
            DriveFolder(f.getString("id"), f.getString("n"), f.optString("p").ifBlank { null })
        }.associateBy { it.id }, List(files.length()) {
            val f = files.getJSONObject(it)
            MusicFile(f.getString("id"), f.getString("n"), f.getString("p"), f.getString("v"),
                MusicFile.Kind.valueOf(f.getString("kind")), f.optLong("size"))
        }, json.getLong("at"), json.optString("cursor").ifEmpty { null })
    }

    fun encode(t: Tags): JSONObject = JSONObject().putOpt("title", t.title).putOpt("artist", t.artist)
        .putOpt("album", t.album).put("duration", t.duration).putOpt("track", t.track).putOpt("disc", t.disc)
        .put("art", t.embeddedCover)

    fun tags(o: JSONObject) = Tags(o.optString("title").ifBlank { null }, o.optString("artist").ifBlank { null },
        o.optString("album").ifBlank { null }, o.optLong("duration"), o.optInt("track").takeIf { it > 0 },
        o.optInt("disc").takeIf { it > 0 }, o.optBoolean("art"))
}
