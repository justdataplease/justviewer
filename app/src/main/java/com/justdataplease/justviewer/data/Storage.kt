package com.justdataplease.justviewer.data

import android.content.Context
import androidx.core.content.edit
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

    var musicOpen: Boolean
        get() = sp.getBoolean("music_open", false)
        set(value) = sp.edit { putBoolean("music_open", value) }

    var readMusicDetails: Boolean
        get() = sp.getBoolean("music_details", true)
        set(value) = sp.edit { putBoolean("music_details", value) }

    /** Recently opened folders, newest first. */
    var recentFolders: List<FolderRef>
        get() = runCatching {
            JSONArray(sp.getString("recent", "[]")).let { a -> (0 until a.length()).map { decodeFolder(a.getJSONObject(it)) } }
        }.getOrDefault(emptyList())
        set(value) = sp.edit().putString("recent", JSONArray().apply { value.forEach { put(encodeFolder(it)) } }.toString()).apply()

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

    /** Forgets the account and its library; the grid size and the own Google Cloud client stay. */
    fun clearAccount() {
        val keep = gridLevel
        val client = ownClient
        sp.edit().clear().apply()
        gridLevel = keep
        ownClient = client
    }

    private fun encodeFolder(f: FolderRef) = JSONObject().put("id", f.id).put("name", f.name).putOpt("drive", f.driveId)
    private fun decodeFolder(o: JSONObject) = FolderRef(o.getString("id"), o.getString("name"), o.optString("drive").ifEmpty { null })
}

/** A Desktop app OAuth client from the person's own Google Cloud project. */
data class OwnClient(val id: String, val secret: String)

/** One cached index per library folder, written atomically. */
class IndexStore(context: Context) {
    private val dir = File(context.filesDir, "libraries").apply { mkdirs() }

    private fun file(folderId: String) = File(dir, folderId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    fun load(folderId: String): LibraryIndex? = file(folderId).takeIf { it.exists() }?.let { IndexCodec.decode(it.readText()) }

    fun save(index: LibraryIndex) {
        val target = file(index.root.id)
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(IndexCodec.encode(index))
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    fun delete(folderId: String) {
        file(folderId).delete()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }
}
