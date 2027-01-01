package com.justdataplease.justviewer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Compact JSON for the cached library, so the grid opens instantly while Drive is checked again. The first line has the
 * folders, then comes a line per photo, so a big library is never in memory as one text.
 */
object IndexCodec {
    private const val VERSION = 1

    fun encode(index: LibraryIndex): Sequence<String> = sequenceOf(header(index)) + index.items.asSequence().map { encode(it).toString() }

    private fun header(index: LibraryIndex): String = JSONObject().apply {
        put("v", VERSION)
        put("root", JSONObject().put("id", index.root.id).put("name", index.root.name).putOpt("drive", index.root.driveId))
        put("sub", index.includeSubfolders)
        put("at", index.scannedAt)
        putOpt("cursor", index.cursor)
        put("folders", JSONArray().apply {
            index.folders.values.forEach { put(JSONObject().put("id", it.id).put("n", it.name).putOpt("p", it.parentId)) }
        })
    }.toString()

    fun decode(lines: Sequence<String>): LibraryIndex? = runCatching {
        val rest = lines.iterator()
        val o = JSONObject(rest.next())
        if (o.optInt("v") != VERSION) return null
        val r = o.getJSONObject("root")
        val folders = o.getJSONArray("folders").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.associate { it.getString("id") to DriveFolder(it.getString("id"), it.getString("n"), it.str("p")) }
        }
        // Up to 0.6.1 the photos were in the first line too.
        val items = o.optJSONArray("items")?.let { a -> (0 until a.length()).map { decodeMedia(a.getJSONObject(it)) } }
            ?: rest.asSequence().map { decodeMedia(JSONObject(it)) }.toList()
        LibraryIndex(FolderRef(r.getString("id"), r.getString("name"), r.str("drive")), o.optBoolean("sub", true), items, folders, o.optLong("at"), o.str("cursor"))
    }.getOrNull()

    private fun encode(m: Media) = JSONObject().apply {
        put("i", m.id); put("n", m.name); put("m", m.mimeType); putOpt("f", m.folderId)
        put("t", m.takenAt); put("ts", m.dateSource.ordinal); put("c", m.createdAt); put("u", m.modifiedAt)
        put("s", m.size); put("w", m.width); put("h", m.height)
        if (m.durationMs > 0) put("d", m.durationMs)
        putOpt("th", m.thumbnailLink); putOpt("wv", m.webViewLink); putOpt("de", m.description)
        putOpt("cm", m.cameraMake); putOpt("cn", m.cameraModel)
        m.aperture?.let { put("ap", it.toDouble()) }
        m.exposureTime?.let { put("ex", it.toDouble()) }
        putOpt("is", m.iso)
        m.focalLength?.let { put("fl", it.toDouble()) }
        m.latitude?.let { put("la", it) }
        m.longitude?.let { put("lo", it) }
        if (m.metadataRead) put("mr", true)
    }

    private fun decodeMedia(o: JSONObject) = Media(
        id = o.getString("i"),
        name = o.getString("n"),
        mimeType = o.getString("m"),
        folderId = o.str("f"),
        takenAt = o.getLong("t"),
        dateSource = DateSource.entries.getOrElse(o.optInt("ts")) { DateSource.Drive },
        createdAt = o.optLong("c"),
        modifiedAt = o.optLong("u"),
        size = o.optLong("s"),
        width = o.optInt("w"),
        height = o.optInt("h"),
        durationMs = o.optLong("d"),
        thumbnailLink = o.str("th"),
        webViewLink = o.str("wv"),
        description = o.str("de"),
        cameraMake = o.str("cm"),
        cameraModel = o.str("cn"),
        aperture = o.num("ap")?.toFloat(),
        exposureTime = o.num("ex")?.toFloat(),
        iso = if (o.has("is")) o.optInt("is") else null,
        focalLength = o.num("fl")?.toFloat(),
        latitude = o.num("la"),
        longitude = o.num("lo"),
        metadataRead = o.optBoolean("mr"),
    )

    private fun JSONObject.str(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null
    private fun JSONObject.num(key: String): Double? = if (has(key)) optDouble(key).takeUnless { it.isNaN() } else null
}
