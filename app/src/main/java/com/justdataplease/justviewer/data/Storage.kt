package com.justdataplease.justviewer.data

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import androidx.core.util.readText
import androidx.core.util.writeText
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Settings, favorites and the archive. Favorites and the archive live only on this phone; Drive is never changed. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("viewer", Context.MODE_PRIVATE)

    var account: String?
        get() = sp.getString("account", null)
        set(value) = sp.edit().putString("account", value).apply()

    var user: DriveUser?
        get() = sp.getString("user_email", null)?.let { DriveUser(sp.getString("user_name", "").orEmpty(), it, sp.getString("user_photo", null)) }
        set(value) = sp.edit().putString("user_name", value?.name).putString("user_email", value?.email).putString("user_photo", value?.photoUrl).apply()

    var demo: Boolean
        get() = sp.getBoolean("demo", false)
        set(value) = sp.edit().putBoolean("demo", value).apply()

    /** A shared Drive link or public bucket opened without signing in. */
    var linkMode: Boolean
        get() = sp.getBoolean("link_mode", false)
        set(value) = sp.edit().putBoolean("link_mode", value).apply()

    /** The person's own Google Cloud OAuth client (a Desktop app client), when they set one up. */
    var ownClient: OwnClient?
        get() = sp.getString("own_client_id", null)?.let { OwnClient(it, sp.getString("own_client_secret", "").orEmpty()) }
        set(value) = sp.edit().putString("own_client_id", value?.id).putString("own_client_secret", value?.secret).apply()

    /** The refresh token Google gave the own client; access tokens are only kept in memory. */
    var ownRefreshToken: String?
        get() = sp.getString("own_refresh", null)
        set(value) = sp.edit().putString("own_refresh", value).apply()

    /** Google permissions given so far. 0.1.0 only had Drive, so an existing account means Drive. */
    var driveAllowed: Boolean
        get() = sp.getBoolean("drive", account != null)
        set(value) = sp.edit().putBoolean("drive", value).apply()

    var storageAllowed: Boolean
        get() = sp.getBoolean("storage", false)
        set(value) = sp.edit().putBoolean("storage", value).apply()

    /** The account's Google Cloud projects may be listed (asked for with Cloud Storage since 0.3.0). */
    var projectsAllowed: Boolean
        get() = sp.getBoolean("projects", false)
        set(value) = sp.edit().putBoolean("projects", value).apply()

    /** The Google Cloud project last used to list buckets. */
    var gcsProject: String
        get() = sp.getString("gcs_project", "").orEmpty()
        set(value) = sp.edit().putString("gcs_project", value).apply()

    /** Read dates, camera details and places from the start of each Cloud Storage JPEG. */
    var readPhotoDetails: Boolean
        get() = sp.getBoolean("photo_details", true)
        set(value) = sp.edit().putBoolean("photo_details", value).apply()

    var folder: FolderRef?
        get() = sp.getString("folder", null)?.let { decodeFolder(JSONObject(it)) }
        set(value) = sp.edit().putString("folder", value?.let { encodeFolder(it).toString() }).apply()

    var musicFolder: FolderRef?
        get() = sp.getString("music_folder", null)?.let { decodeFolder(JSONObject(it)) }
        set(value) = sp.edit { putString("music_folder", value?.let { encodeFolder(it).toString() }) }

    /** Recently opened music folders, newest first. Null before 0.9.0, which only knew the open one. */
    var recentMusic: List<FolderRef>?
        get() = if (sp.contains("recent_music")) folders("recent_music") else null
        set(value) = putFolders("recent_music", value.orEmpty())

    /** The section used last, Music or Images. */
    var musicOpen: Boolean
        get() = sp.getBoolean("music_open", false)
        set(value) = sp.edit { putBoolean("music_open", value) }

    /** The tab used last inside Images. */
    var tab: Int
        get() = sp.getInt("tab", 0)
        set(value) = sp.edit { putInt("tab", value) }

    /** The tab used last inside Music. */
    var musicTab: Int
        get() = sp.getInt("music_tab", 0)
        set(value) = sp.edit { putInt("music_tab", value) }

    var readMusicDetails: Boolean
        get() = sp.getBoolean("music_details", true)
        set(value) = sp.edit { putBoolean("music_details", value) }

    /** Now playing opens with the lyrics, for tracks that have them, and not with the cover. */
    var showLyrics: Boolean
        get() = sp.getBoolean("music_lyrics", true)
        set(value) = sp.edit { putBoolean("music_lyrics", value) }

    /** The language lyrics are translated to ("en" or "el"), or null. */
    var lyricsIn: String?
        get() = sp.getString("lyrics_in", null)
        set(value) = sp.edit { putString("lyrics_in", value) }

    /** Languages for translations were downloaded at some point. */
    var translationFiles: Boolean
        get() = sp.getBoolean("translation_files", false)
        set(value) = sp.edit { putBoolean("translation_files", value) }

    /** Recently opened folders, newest first. */
    var recentFolders: List<FolderRef>
        get() = folders("recent")
        set(value) = putFolders("recent", value)

    var includeSubfolders: Boolean
        get() = sp.getBoolean("subfolders", true)
        set(value) = sp.edit().putBoolean("subfolders", value).apply()

    var gridLevel: Int
        get() = sp.getInt("grid", 1)
        set(value) = sp.edit().putInt("grid", value).apply()

    var favorites: Set<String>
        get() = sp.getStringSet("favorites", emptySet()).orEmpty().toSet()
        set(value) = sp.edit().putStringSet("favorites", value).apply()

    var archived: Set<String>
        get() = sp.getStringSet("archived", emptySet()).orEmpty().toSet()
        set(value) = sp.edit().putStringSet("archived", value).apply()

    /** Forgets the account and its library; the grid size, the lyrics settings and the own Google Cloud client stay. */
    fun clearAccount() {
        val keep = gridLevel
        val lyrics = showLyrics
        val language = lyricsIn
        val files = translationFiles
        val client = ownClient
        sp.edit().clear().apply()
        gridLevel = keep
        showLyrics = lyrics
        lyricsIn = language
        translationFiles = files
        ownClient = client
    }

    private fun folders(key: String): List<FolderRef> = runCatching {
        JSONArray(sp.getString(key, "[]")).let { a -> (0 until a.length()).map { decodeFolder(a.getJSONObject(it)) } }
    }.getOrDefault(emptyList())
    private fun putFolders(key: String, value: List<FolderRef>) =
        sp.edit { putString(key, JSONArray().apply { value.forEach { put(encodeFolder(it)) } }.toString()) }
    private fun encodeFolder(f: FolderRef) = JSONObject().put("id", f.id).put("name", f.name).putOpt("drive", f.driveId)
    private fun decodeFolder(o: JSONObject) = FolderRef(o.getString("id"), o.getString("name"), o.optString("drive").ifEmpty { null })
}

/** A Desktop app OAuth client from the person's own Google Cloud project. */
data class OwnClient(val id: String, val secret: String)

/** One cached index per library folder, written atomically. */
class IndexStore(context: Context) {
    private val dir = File(context.filesDir, "libraries").apply { mkdirs() }

    private fun file(folderId: String) = File(dir, folderId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    private fun lastCheck(folderId: String) = LastCheck(File(dir, file(folderId).name + ".check"))

    fun load(folderId: String): LibraryIndex? {
        val index = file(folderId).takeIf { it.exists() }?.useLines { IndexCodec.decode(it) } ?: return null
        val (at, cursor) = lastCheck(folderId).since(index.scannedAt) ?: return index
        return index.copy(scannedAt = at, cursor = cursor)
    }

    /** The library that couldn't be written, on a full phone for one: its check must not be dated newer than the file. */
    private var unwritten: String? = null

    /** For a check that found the library as it was. */
    @Synchronized fun saveCheck(index: LibraryIndex) =
        if (unwritten == index.root.id) save(index) else lastCheck(index.root.id).save(index.scannedAt, index.cursor)

    @Synchronized fun save(index: LibraryIndex) {
        unwritten = index.root.id
        val target = file(index.root.id)
        val tmp = File(dir, target.name + ".tmp")
        tmp.bufferedWriter().use { out -> IndexCodec.encode(index).forEach { out.appendLine(it) } }
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) return
        }
        unwritten = null
    }

    fun delete(folderId: String) {
        file(folderId).delete()
        lastCheck(folderId).delete()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }
}

/** How old a library may be before it's checked: a check for changes is one small request, a whole read isn't. */
fun maxAge(cursor: String?) = if (cursor != null) 60_000L else STALE_MS
const val STALE_MS = 60 * 60 * 1000L
private const val RETRY_MS = 10 * 60 * 1000L

/**
 * Whether a library read at [at] should be checked on coming back to it, when the last try was at [tried]. After a failed
 * check the next one comes sooner than after a good one; a folder Drive only reads in part (0) isn't read all the time.
 */
fun isDue(at: Long, cursor: String?, tried: Long): Boolean {
    val now = System.currentTimeMillis()
    return now - at > maxAge(cursor) && now - tried > if (at > 0) minOf(maxAge(cursor), RETRY_MS) else STALE_MS
}

/**
 * When a saved library was last checked and where the next check goes on. A check without news writes these few bytes,
 * not the whole library.
 */
class LastCheck(file: File) {
    private val saved = AtomicFile(file)

    fun save(at: Long, cursor: String?) = saved.writeText("$at\n${cursor.orEmpty()}")

    /** The last check's time and cursor, if it came after the library was written at [at]; one read in part (0) has none. */
    fun since(at: Long): Pair<Long, String?>? = runCatching {
        val (time, cursor) = saved.readText().split('\n')
        (time.toLong() to cursor.ifEmpty { null }).takeIf { at > 0 && it.first > at }
    }.getOrNull()

    fun delete() = saved.delete()
}
