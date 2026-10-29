package com.justdataplease.justviewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DateTakenTest {
    private val zone = ZoneId.of("Europe/Athens")
    private val now = LocalDateTime.of(2026, 10, 29, 12, 0).atZone(zone).toInstant().toEpochMilli()
    private fun at(y: Int, mo: Int, d: Int, h: Int = 12, mi: Int = 0, s: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    @Test fun exifTimeIsLocal() {
        assertEquals(at(2019, 7, 14, 15, 21, 33), DateTaken.parseExif("2019:07:14 15:21:33", zone, now))
        assertEquals(at(2019, 7, 14, 15, 21, 33), DateTaken.parseExif("2019-07-14T15:21:33", zone, now))
    }

    @Test fun emptyOrZeroExifIsIgnored() {
        assertNull(DateTaken.parseExif("0000:00:00 00:00:00", zone, now))
        assertNull(DateTaken.parseExif("", zone, now))
        assertNull(DateTaken.parseExif(null, zone, now))
    }

    @Test fun cameraAndAppFileNames() {
        assertEquals(at(2019, 7, 14, 15, 21, 33), DateTaken.fromFileName("IMG_20190714_152133.jpg", zone, now))
        assertEquals(at(2023, 10, 22, 14, 3, 12), DateTaken.fromFileName("PXL_20231022_140312345.jpg", zone, now))
        assertEquals(at(2019, 7, 14, 15, 21, 33), DateTaken.fromFileName("Screenshot_20190714-152133.png", zone, now))
        assertEquals(at(2019, 7, 14, 15, 21, 33), DateTaken.fromFileName("2019-07-14 15.21.33.jpg", zone, now))
        assertEquals(at(2019, 7, 14), DateTaken.fromFileName("IMG-20190714-WA0001.jpg", zone, now))
        assertEquals(at(2023, 10, 22), DateTaken.fromFileName("Screenshot 2023-10-22 at 14.03.12.png", zone, now))
    }

    @Test fun epochMillisNames() {
        assertEquals(1563112893123L, DateTaken.fromFileName("1563112893123.jpg", zone, now))
    }

    @Test fun implausibleNamesAreIgnored() {
        assertNull(DateTaken.fromFileName("holiday.jpg", zone, now))
        assertNull(DateTaken.fromFileName("IMG_20991231_101010.jpg", zone, now))
        assertNull(DateTaken.fromFileName("scan_0001.jpg", zone, now))
    }

    @Test fun resolveOrder() {
        val created = at(2024, 5, 1)
        val modified = at(2021, 3, 2)
        assertEquals(at(2019, 7, 14, 15, 21, 33) to DateSource.Camera, DateTaken.resolve("2019:07:14 15:21:33", "IMG_20200101_000000.jpg", created, modified, zone, now))
        assertEquals(at(2020, 1, 1, 0, 0, 0) to DateSource.FileName, DateTaken.resolve(null, "IMG_20200101_000000.jpg", created, modified, zone, now))
        assertEquals(modified to DateSource.Drive, DateTaken.resolve(null, "beach.jpg", created, modified, zone, now))
    }
}
