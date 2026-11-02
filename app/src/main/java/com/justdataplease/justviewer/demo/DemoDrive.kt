package com.justdataplease.justviewer.demo

import android.graphics.Bitmap
import com.justdataplease.justviewer.data.DateSource
import com.justdataplease.justviewer.data.DriveFolder
import com.justdataplease.justviewer.data.DriveUser
import com.justdataplease.justviewer.data.FolderRef
import com.justdataplease.justviewer.data.LibraryIndex
import com.justdataplease.justviewer.data.Media
import com.justdataplease.justviewer.drive.FolderLocation
import com.justdataplease.justviewer.drive.DriveSource
import com.justdataplease.justviewer.drive.FolderPreview
import com.justdataplease.justviewer.gcs.Gcs
import kotlinx.coroutines.delay
import java.io.OutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * A generated sample library, so the gallery can be tried (and checked on an emulator) without a Google
 * account. Pictures are drawn on the phone by [DemoImages]; nothing touches the network.
 */
class DemoDrive : DriveSource {
    private val zone = ZoneId.systemDefault()
    private val myDrive = FolderRef(MY_DRIVE, "My Drive")
    private val folders: Map<String, DriveFolder> = listOf(
        DriveFolder(ROOT, "Camera uploads", MY_DRIVE),
        DriveFolder("demo-naxos", "Naxos, summer 2025", ROOT),
        DriveFolder("demo-athens", "Athens walks", ROOT),
        DriveFolder("demo-hiking", "Hiking", ROOT),
        DriveFolder("demo-olympus", "Olympus 2023", "demo-hiking"),
        DriveFolder("demo-family", "Family", ROOT),
        DriveFolder("demo-shots", "Screenshots", ROOT),
    ).associateBy { it.id }
    private val items: List<Media> by lazy { generate() }

    override suspend fun user() = DriveUser("Sample library", "Generated on this phone", null)

    override suspend fun myDrive() = myDrive

    override suspend fun folders(location: FolderLocation): List<FolderRef> = when (location) {
        is FolderLocation.Children -> folders.values.filter { it.parentId == location.folder.id }.map { FolderRef(it.id, it.name) }
        is FolderLocation.Search -> folders.values.filter { it.name.contains(location.text, ignoreCase = true) }.map { FolderRef(it.id, it.name) }
        FolderLocation.SharedWithMe, FolderLocation.SharedDrives -> emptyList()
        FolderLocation.Projects -> listOf(Gcs.projectRef("sample-project", "Sample project"))
        is FolderLocation.Buckets -> listOf(Gcs.Path("cloud-samples-data", "").ref())
    }

    override suspend fun preview(folder: FolderRef, limit: Int): FolderPreview {
        val direct = items.filter { it.folderId == folder.id }.sortedByDescending { it.takenAt }
        return FolderPreview(direct.take(limit), direct.size > limit)
    }

    override suspend fun scan(root: FolderRef, includeSubfolders: Boolean, onProgress: (soFar: LibraryIndex) -> Unit): LibraryIndex {
        val inside = HashSet<String>().apply { add(root.id) }
        if (includeSubfolders) {
            var grew = true
            while (grew) grew = folders.values.filter { it.parentId in inside }.any { inside.add(it.id) }
        }
        val found = items.filter { it.folderId in inside }
        val scanned = folders.filterKeys { it in inside && it != root.id } + (root.id to DriveFolder(root.id, root.name, null))
        for (step in 1..4) {
            delay(150)
            onProgress(LibraryIndex(root, includeSubfolders, found.take(found.size * step / 4), scanned, 0))
        }
        return LibraryIndex(root, includeSubfolders, found, scanned, System.currentTimeMillis())
    }

    override suspend fun contentSearch(text: String, root: FolderRef): Set<String> = emptySet()

    override suspend fun download(item: Media, out: OutputStream, onBytes: (Long) -> Unit) {
        val bitmap = DemoImages.render(android.net.Uri.parse(item.thumbnailLink), 2048)
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        onBytes(item.size)
    }

    override fun mediaUrl(item: Media): String = item.thumbnailLink.orEmpty()

    private fun generate(): List<Media> {
        val rnd = Random(2026)
        val today = LocalDate.now(zone)
        val out = ArrayList<Media>()
        fun shoot(folder: String, palette: Int, day: LocalDate, count: Int, place: Pair<Double, Double>? = null, videoEvery: Int = 0) {
            var time = day.atTime(8 + rnd.nextInt(6), rnd.nextInt(60))
            repeat(count) { n ->
                time = time.plusMinutes(3L + rnd.nextInt(40))
                if (!time.toLocalDate().isAfter(today)) {
                    out += media(out.size, folder, palette, time, rnd, place, video = videoEvery > 0 && n % videoEvery == videoEvery - 1)
                }
            }
        }
        // Recent everyday photos straight in the library folder.
        for (d in 0 until 120 step 3) shoot(ROOT, rnd.nextInt(PALETTES), today.minusDays(d.toLong()), 1 + rnd.nextInt(3), videoEvery = 7)
        // A week on Naxos last summer.
        for (d in 0 until 6) shoot("demo-naxos", 0, LocalDate.of(today.year - 1, 8, 10 + d), 6 + rnd.nextInt(5), 37.10 to 25.38, videoEvery = 6)
        // City walks across the years.
        for (d in listOf(40, 190, 400, 610, 820, 1100)) shoot("demo-athens", 1, today.minusDays(d.toLong()), 4 + rnd.nextInt(4), 37.97 to 23.72)
        shoot("demo-olympus", 2, LocalDate.of(today.year - 3, 7, 14), 18, 40.08 to 22.36)
        shoot("demo-olympus", 2, LocalDate.of(today.year - 3, 7, 15), 14, 40.09 to 22.35)
        for (d in listOf(300, 700, 1300)) shoot("demo-hiking", 2, today.minusDays(d.toLong()), 5 + rnd.nextInt(4))
        // Family moments, including this date in earlier years for "On this day".
        for (d in listOf(15, 75, 260, 480, 900, 1400)) shoot("demo-family", 3, today.minusDays(d.toLong()), 6 + rnd.nextInt(5), videoEvery = 5)
        for (years in listOf(1L, 2L, 4L)) shoot("demo-family", 3, today.minusYears(years), 4 + rnd.nextInt(3))
        for (d in 0 until 200 step 9) shoot("demo-shots", 4, today.minusDays(d.toLong()), 1)
        return out
    }

    private fun media(n: Int, folder: String, palette: Int, time: LocalDateTime, rnd: Random, place: Pair<Double, Double>?, video: Boolean): Media {
        val shot = palette == 4
        val portrait = !shot && rnd.nextInt(4) == 0
        val (w, h) = when {
            shot -> 1080 to 2400
            portrait -> 3000 to 4000
            else -> 4000 to 3000
        }
        val stamp = time.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val name = when {
            shot -> "Screenshot_$stamp.png"
            video -> "VID_$stamp.mp4"
            else -> "IMG_$stamp.jpg"
        }
        val millis = time.atZone(zone).toInstant().toEpochMilli()
        val pixel = rnd.nextBoolean()
        return Media(
            id = "demo-$n",
            name = name,
            mimeType = if (shot) "image/png" else if (video) "video/mp4" else "image/jpeg",
            folderId = folder,
            takenAt = millis,
            dateSource = if (shot || video) DateSource.FileName else DateSource.Camera,
            createdAt = millis + 3_600_000L,
            modifiedAt = millis + 3_600_000L,
            size = if (video) 8_000_000L + rnd.nextLong(60_000_000L) else 1_500_000L + rnd.nextLong(4_000_000L),
            width = w,
            height = h,
            durationMs = if (video) 4_000L + rnd.nextLong(80_000L) else 0L,
            thumbnailLink = "demo://${if (shot) "shot" else "photo"}/$n?w=$w&h=$h&p=$palette",
            webViewLink = null,
            description = null,
            cameraMake = if (shot || video) null else if (pixel) "Google" else "Apple",
            cameraModel = if (shot || video) null else if (pixel) "Pixel 8" else "iPhone 13",
            aperture = if (shot || video) null else if (pixel) 1.7f else 1.6f,
            exposureTime = if (shot || video) null else 1f / (60 + rnd.nextInt(900)),
            iso = if (shot || video) null else 50 + rnd.nextInt(400),
            focalLength = if (shot || video) null else if (pixel) 6.9f else 5.1f,
            latitude = place?.first?.plus(rnd.nextDouble(-0.02, 0.02)),
            longitude = place?.second?.plus(rnd.nextDouble(-0.02, 0.02)),
        )
    }

    companion object {
        const val MY_DRIVE = "demo-mydrive"
        const val ROOT = "demo-root"
        val LIBRARY = FolderRef(ROOT, "Camera uploads")
        private const val PALETTES = 4
    }
}
