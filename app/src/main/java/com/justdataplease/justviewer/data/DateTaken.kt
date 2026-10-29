package com.justdataplease.justviewer.data

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Works out when a photo was taken. Drive keeps the camera's EXIF time for most photos, but videos,
 * screenshots and edited files often lack it, so file names such as IMG_20190714_152133.jpg come next
 * and Drive's own dates (the earlier of created and modified) come last.
 */
object DateTaken {
    private val EXIF = Regex("""(\d{4})[:\-](\d{2})[:\-](\d{2})[ T](\d{2}):(\d{2}):(\d{2})""")
    private val NAME_WITH_TIME = Regex(
        """(?<!\d)((?:19|20)\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\d|3[01])[-_. T]?([01]\d|2[0-3])[-_.:]?([0-5]\d)[-_.:]?([0-5]\d)"""
    )
    private val NAME_DATE = Regex("""(?<!\d)((?:19|20)\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\d|3[01])(?!\d)""")
    private val NAME_EPOCH_MILLIS = Regex("""(?<!\d)(1[3-9]\d{11})(?!\d)""")
    private val EARLIEST = LocalDateTime.of(1990, 1, 1, 0, 0)

    fun parseExif(value: String?, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): Long? {
        val m = EXIF.find(value ?: return null) ?: return null
        val (y, mo, d, h, mi, s) = m.destructured
        return local(y, mo, d, h, mi, s, zone)?.takeIf { plausible(it, zone, now) }
    }

    fun fromFileName(name: String, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): Long? {
        NAME_WITH_TIME.find(name)?.let { m ->
            val (y, mo, d, h, mi, s) = m.destructured
            local(y, mo, d, h, mi, s, zone)?.takeIf { plausible(it, zone, now) }?.let { return it }
        }
        NAME_DATE.find(name)?.let { m ->
            val (y, mo, d) = m.destructured
            local(y, mo, d, "12", "00", "00", zone)?.takeIf { plausible(it, zone, now) }?.let { return it }
        }
        NAME_EPOCH_MILLIS.find(name)?.let { m ->
            m.groupValues[1].toLongOrNull()?.takeIf { plausible(it, zone, now) }?.let { return it }
        }
        return null
    }

    /** RFC 3339 time from the Drive API ("2024-05-01T10:20:30.123Z"). */
    fun parseRfc3339(value: String?): Long? =
        value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    fun resolve(
        exifTime: String?,
        name: String,
        createdAt: Long,
        modifiedAt: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Long = System.currentTimeMillis(),
    ): Pair<Long, DateSource> {
        parseExif(exifTime, zone, now)?.let { return it to DateSource.Camera }
        fromFileName(name, zone, now)?.let { return it to DateSource.FileName }
        val drive = listOf(createdAt, modifiedAt).filter { it > 0 }.minOrNull() ?: 0L
        return drive to DateSource.Drive
    }

    private fun local(y: String, mo: String, d: String, h: String, mi: String, s: String, zone: ZoneId): Long? =
        runCatching {
            LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt())
                .atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()

    private fun plausible(millis: Long, zone: ZoneId, now: Long): Boolean =
        millis >= EARLIEST.atZone(zone).toInstant().toEpochMilli() && millis <= now + 86_400_000L
}
