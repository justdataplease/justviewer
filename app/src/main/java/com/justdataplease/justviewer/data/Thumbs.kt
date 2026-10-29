package com.justdataplease.justviewer.data

/**
 * Drive thumbnail links end with a size such as "=s220" (or "sz=s220" on older links); the same link
 * serves any size, so the grid and the viewer ask for exactly what they draw.
 */
object Thumbs {
    private val SIZE_SUFFIX = Regex("""=s\d+(-[a-z0-9]+)*$""")
    private val SIZE_PARAM = Regex("""([?&]sz=)s\d+""")

    fun sized(link: String, px: Int): String = when {
        SIZE_SUFFIX.containsMatchIn(link) -> link.replace(SIZE_SUFFIX, "=s$px")
        SIZE_PARAM.containsMatchIn(link) -> link.replace(SIZE_PARAM, "$1s$px")
        else -> link
    }

    /** Grid cells snap to a few sizes so neighbouring zoom levels reuse cached thumbnails. */
    fun gridPx(cellPx: Int): Int = GRID_STEPS.firstOrNull { it >= cellPx } ?: GRID_STEPS.last()

    private val GRID_STEPS = intArrayOf(160, 256, 384, 512, 768)
}
