@file:OptIn(coil.annotation.ExperimentalCoilApi::class)
@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.justdataplease.justviewer.music

import android.content.Context
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import com.justdataplease.justviewer.gcs.Previews
import java.io.DataInputStream
import java.io.IOException

/** MediaMetadataRetriever can seek to the end of an album track. Bound the total read even on malformed files. */
internal class TagPages(private val length: Long, private val fetch: (Long, Int) -> ByteArray) {
    private val blocks = mutableMapOf<Long, ByteArray>()

    fun read(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || position >= length) return -1
        val start = position / BLOCK * BLOCK
        val block = blocks[start] ?: run {
            if (blocks.size >= 4) return -1
            fetch(start, minOf(length - start, BLOCK).toInt()).also { blocks[start] = it }
        }
        val from = (position - start).toInt()
        val count = minOf(size, block.size - from)
        if (count <= 0) return -1
        block.copyInto(buffer, offset, from, from + count)
        return count
    }

    private companion object { const val BLOCK = 64L * 1024 }
}

private class CloudAudio(
    private val file: MusicFile, sources: MusicSources, allowed: () -> Boolean,
) : MediaDataSource() {
    private val pages = TagPages(file.size) { position, size ->
        if (!allowed()) throw IOException("Metadata read interrupted")
        val spec = DataSpec.Builder().setUri(sources.url(file)).setKey(file.key)
            .setPosition(position).setLength(size.toLong()).build()
        DataInputStream(DataSourceInputStream(sources.tagFactory.createDataSource(), spec)).use { input ->
            ByteArray(size).also { input.readFully(it) }
        }
    }

    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
        pages.read(position, buffer, offset, size)

    override fun getSize() = file.size
    override fun close() = Unit
}

fun MusicSources.readTags(context: Context, song: Song, allowed: () -> Boolean): Tags? = runCatching {
    val file = song.file
    MediaMetadataRetriever().use { reader ->
        if (file.id.startsWith("content://")) reader.setDataSource(context, file.id.toUri())
        else reader.setDataSource(CloudAudio(file, this, allowed))
        fun field(key: Int) = reader.extractMetadata(key)?.trim()?.ifEmpty { null }
        val title = field(MediaMetadataRetriever.METADATA_KEY_TITLE)
        val artist = field(MediaMetadataRetriever.METADATA_KEY_ARTIST)
        val album = field(MediaMetadataRetriever.METADATA_KEY_ALBUM)
        val duration = field(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        val track = field(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.toIntOrNull()
        val disc = field(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.substringBefore('/')?.toIntOrNull()
        val art = if (song.cover == null) runCatching { reader.embeddedPicture }.getOrNull() else null
        val saved = art != null && allowed() && saveEmbeddedCover(file.key, art)
        Tags(title, artist, album, duration, track, disc, saved).takeUnless { it == Tags() && !file.id.startsWith("content://") }
    }
}.getOrNull()

/** Reuse the bounded thumbnail store. Never embed binary pictures in the JSON index or the play queue. */
fun MusicSources.saveEmbeddedCover(key: String, data: ByteArray): Boolean {
    val cache = images.diskCache ?: return false
    val jpeg = Previews.shrink(data, 640) ?: return false
    val editor = cache.openEditor("music-art:$key") ?: return false
    return try {
        cache.fileSystem.write(editor.data) { write(jpeg) }
        editor.commit()
        true
    } catch (_: IOException) {
        editor.abort()
        false
    }
}

fun MusicSources.readEmbeddedCover(key: String): ByteArray? = runCatching {
    val cache = images.diskCache ?: return null
    cache.openSnapshot("music-art:$key")?.use { snapshot -> cache.fileSystem.read(snapshot.data) { readByteArray() } }
}.getOrNull()
