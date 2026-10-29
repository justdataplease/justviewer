package com.justdataplease.justviewer.demo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.pxOrElse
import kotlin.random.Random

/** Draws the sample library's pictures: simple landscapes and phone screenshots, stable per seed. */
object DemoImages {
    private class Palette(val top: Int, val bottom: Int, val sun: Int, val far: Int, val near: Int, val ground: Int)

    private val palettes = listOf(
        Palette(0xFF5FA8E8.toInt(), 0xFFCFE8FA.toInt(), 0xFFFFF2B0.toInt(), 0xFF8FB3C9.toInt(), 0xFFE9D8B4.toInt(), 0xFF2F7FB8.toInt()),
        Palette(0xFFF29A6B.toInt(), 0xFFFBD9A6.toInt(), 0xFFFFF6D8.toInt(), 0xFFC98A6A.toInt(), 0xFF9C6B57.toInt(), 0xFF6B4A3E.toInt()),
        Palette(0xFF8CC0E0.toInt(), 0xFFE4F1F5.toInt(), 0xFFFFFFFF.toInt(), 0xFF8E9FA8.toInt(), 0xFF5D8A5E.toInt(), 0xFF3F6B45.toInt()),
        Palette(0xFFB9A4E6.toInt(), 0xFFF6D3DF.toInt(), 0xFFFFE9B0.toInt(), 0xFFA58CC4.toInt(), 0xFF7F9E73.toInt(), 0xFF5E7F56.toInt()),
    )

    fun render(uri: Uri, longEdge: Int): Bitmap {
        val w = uri.getQueryParameter("w")?.toIntOrNull() ?: 4000
        val h = uri.getQueryParameter("h")?.toIntOrNull() ?: 3000
        val seed = uri.lastPathSegment?.toIntOrNull() ?: 0
        val edge = longEdge.coerceIn(64, 2048)
        val scale = edge.toFloat() / maxOf(w, h)
        val bw = (w * scale).toInt().coerceAtLeast(1)
        val bh = (h * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (uri.host == "shot") drawScreenshot(canvas, bw.toFloat(), bh.toFloat(), Random(seed))
        else drawLandscape(canvas, bw.toFloat(), bh.toFloat(), Random(seed), palettes[(uri.getQueryParameter("p")?.toIntOrNull() ?: 0) % palettes.size])
        return bitmap
    }

    private fun drawLandscape(c: Canvas, w: Float, h: Float, rnd: Random, p: Palette) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h, p.top, p.bottom, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        paint.color = p.sun
        c.drawCircle(w * (0.15f + 0.7f * rnd.nextFloat()), h * (0.14f + 0.18f * rnd.nextFloat()), minOf(w, h) * (0.05f + 0.05f * rnd.nextFloat()), paint)
        ridge(c, w, h, rnd, 0.42f + 0.12f * rnd.nextFloat(), 0.14f, p.far, paint)
        ridge(c, w, h, rnd, 0.60f + 0.10f * rnd.nextFloat(), 0.10f, p.near, paint)
        paint.color = p.ground
        c.drawRect(0f, h * (0.80f + 0.06f * rnd.nextFloat()), w, h, paint)
    }

    private fun ridge(c: Canvas, w: Float, h: Float, rnd: Random, base: Float, jitter: Float, color: Int, paint: Paint) {
        val path = Path().apply {
            moveTo(0f, h * base)
            val steps = 5 + rnd.nextInt(4)
            for (i in 1..steps) lineTo(w * i / steps, h * (base + jitter * (rnd.nextFloat() - 0.5f) * 2f))
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        paint.color = color
        c.drawPath(path, paint)
    }

    private fun drawScreenshot(c: Canvas, w: Float, h: Float, rnd: Random) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFFF4F5F7.toInt())
        paint.color = 0xFF1C1F22.toInt()
        c.drawRect(0f, 0f, w, h * 0.09f, paint)
        val accents = intArrayOf(0xFFFF8A73.toInt(), 0xFF54DFE7.toInt(), 0xFFF0BD60.toInt(), 0xFFBFA2FF.toInt())
        var y = h * 0.13f
        while (y < h * 0.92f) {
            val rowH = h * (0.06f + 0.08f * rnd.nextFloat())
            paint.color = 0xFFFFFFFF.toInt()
            c.drawRoundRect(RectF(w * 0.05f, y, w * 0.95f, y + rowH), w * 0.04f, w * 0.04f, paint)
            paint.color = accents[rnd.nextInt(accents.size)]
            c.drawCircle(w * 0.14f, y + rowH / 2, rowH * 0.28f, paint)
            paint.color = 0xFFD5DADF.toInt()
            c.drawRoundRect(RectF(w * 0.26f, y + rowH * 0.3f, w * (0.5f + 0.4f * rnd.nextFloat()), y + rowH * 0.45f), 8f, 8f, paint)
            y += rowH + h * 0.02f
        }
    }

    /** Coil fetcher for "demo://" links. */
    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.scheme == "demo") DemoFetcher(data, options) else null
    }

    private class DemoFetcher(private val uri: Uri, private val options: Options) : Fetcher {
        override suspend fun fetch(): FetchResult {
            val edge = maxOf(options.size.width.pxOrElse { 512 }, options.size.height.pxOrElse { 512 })
            val bitmap = render(uri, edge)
            return DrawableResult(BitmapDrawable(options.context.resources, bitmap), isSampled = true, dataSource = DataSource.MEMORY)
        }
    }
}
