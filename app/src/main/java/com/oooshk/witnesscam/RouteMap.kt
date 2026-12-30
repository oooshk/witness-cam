package com.oooshk.witnesscam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Draws a recording's GPS route over OpenStreetMap. Without a connection the route is drawn on a
 * plain background instead.
 */
class RouteMap(
    points: List<TrackLog.Point>,
    private val width: Int,
    private val height: Int,
    private val loadTile: (zoom: Int, x: Int, y: Int) -> Bitmap = ::downloadTile,
) {
    private val route = points
    private val zoom = (MAX_ZOOM downTo 1).firstOrNull { z ->
        val xs = points.map { worldX(it.lon, z) }
        val ys = points.map { worldY(it.lat, z) }
        xs.max() - xs.min() <= width * 0.8 && ys.max() - ys.min() <= height * 0.8
    } ?: 1
    private val left = points.map { worldX(it.lon, zoom) }.let { (it.max() + it.min()) / 2 } - width / 2.0
    private val top = points.map { worldY(it.lat, zoom) }.let { (it.max() + it.min()) / 2 } - height / 2.0

    /** Returns the picture and whether the street map could be loaded. Blocking. */
    fun render(): Pair<Bitmap, Boolean> {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(BACKGROUND)
        val withStreets = try {
            drawTiles(canvas)
            true
        } catch (e: IOException) {
            canvas.drawColor(BACKGROUND)
            false
        }
        drawRoute(canvas)
        return bitmap to withStreets
    }

    private fun drawTiles(canvas: Canvas) {
        val count = 1 shl zoom
        for (ty in tileOf(top)..tileOf(top + height - 1)) {
            if (ty !in 0 until count) continue
            for (tx in tileOf(left)..tileOf(left + width - 1)) {
                val x = (tx * TILE - left).toFloat()
                val y = (ty * TILE - top).toFloat()
                canvas.drawBitmap(loadTile(zoom, Math.floorMod(tx, count), ty), null, RectF(x, y, x + TILE, y + TILE), null)
            }
        }
    }

    private fun drawRoute(canvas: Canvas) {
        fun x(p: TrackLog.Point) = (worldX(p.lon, zoom) - left).toFloat()
        fun y(p: TrackLog.Point) = (worldY(p.lat, zoom) - top).toFloat()

        val path = Path()
        route.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p), y(p)) else path.lineTo(x(p), y(p)) }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = ROUTE
        })
        marker(canvas, x(route.last()), y(route.last()), END)
        marker(canvas, x(route.first()), y(route.first()), START)
    }

    private fun marker(canvas: Canvas, x: Float, y: Float, fill: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawCircle(x, y, 14f, paint.apply { color = Color.WHITE })
        canvas.drawCircle(x, y, 10f, paint.apply { color = fill })
    }

    companion object {
        private const val TILE = 256
        private const val MAX_ZOOM = 17
        private const val BACKGROUND = 0xFFF2F2F2.toInt()
        private const val ROUTE = 0xFF1565C0.toInt()
        const val START = 0xFF2E7D32.toInt()
        const val END = 0xFFC62828.toInt()

        private val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()

        private fun tileOf(px: Double) = floor(px / TILE).toInt()

        fun worldX(lon: Double, zoom: Int): Double = (lon + 180) / 360 * TILE * (1 shl zoom)

        fun worldY(lat: Double, zoom: Int): Double {
            val rad = lat.coerceIn(-85.05, 85.05) * PI / 180
            return (1 - ln(tan(rad) + 1 / kotlin.math.cos(rad)) / PI) / 2 * TILE * (1 shl zoom)
        }

        private fun downloadTile(zoom: Int, x: Int, y: Int): Bitmap {
            val req = Request.Builder()
                .url("https://tile.openstreetmap.org/$zoom/$x/$y.png")
                // OpenStreetMap's tile policy asks apps to identify themselves.
                .header("User-Agent", "WitnessCam/${BuildConfig.VERSION_CODE} (+https://github.com/oooshk/witness-cam)")
                .build()
            return http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Map tile HTTP ${resp.code}")
                val bytes = resp.body!!.bytes()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("Bad map tile")
            }
        }
    }
}
