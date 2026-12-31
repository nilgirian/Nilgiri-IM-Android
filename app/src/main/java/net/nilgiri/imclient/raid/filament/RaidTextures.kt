package net.nilgiri.imclient.raid.filament

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import net.nilgiri.imclient.raid.RaidMath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object RaidTextures {
    fun hexFloor(): Bitmap {
        val tileW = RaidMath.hexFloorTileWorldW
        val tileH = RaidMath.hexFloorTileWorldH
        val pixelWidth = 256
        val pixelHeight = max(1, (pixelWidth * tileH / tileW).roundToInt())
        val grout = Color.rgb(26, 33, 23)
        val fillA = Color.rgb(158, 214, 122)
        val fillB = Color.rgb(184, 230, 143)
        val groutWidth = 0.28
        val radius = RaidMath.hexFloorCircumradius
        val insetRadius = max(0.2, radius - groutWidth / sqrt(3.0))
        val rowStep = 1.5 * radius
        val bitmap = Bitmap.createBitmap(pixelWidth, pixelHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(grout)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        for (row in -2..3) {
            val odd = abs(row) % 2 == 1
            val centerY = row * rowStep
            val xShift = if (odd) tileW / 2 else 0.0
            for (col in -2..3) {
                val centerX = col * tileW + xShift
                paint.color = if (((row + col) and 1) == 0) fillA else fillB
                fillHex(canvas, paint, centerX, centerY, insetRadius, tileW, tileH, pixelWidth, pixelHeight)
            }
        }
        return bitmap
    }

    fun brickWall(): Bitmap {
        val tileW = RaidMath.brickTileWorldW
        val tileH = RaidMath.brickTileWorldH
        val pixelWidth = 256
        val pixelHeight = 192
        val mortar = Color.rgb(71, 46, 26)
        val brickA = Color.rgb(158, 112, 71)
        val brickB = Color.rgb(173, 122, 79)
        val mortarWidth = 0.10
        val brickW = RaidMath.brickWidth
        val brickH = RaidMath.brickHeight
        val bitmap = Bitmap.createBitmap(pixelWidth, pixelHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(mortar)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        for (course in -1..2) {
            val shift = if (abs(course) % 2 == 1) brickW / 2 else 0.0
            val y0 = course * brickH
            for (col in -1..2) {
                val x0 = col * brickW + shift
                paint.color = if (((course + col) and 1) == 0) brickA else brickB
                fillWorldRect(
                    canvas, paint,
                    x0 + mortarWidth / 2, y0 + mortarWidth / 2,
                    brickW - mortarWidth, brickH - mortarWidth,
                    tileW, tileH, pixelWidth, pixelHeight,
                )
            }
        }
        return bitmap
    }

    /**
     * Radial white gradient for the 20 ft entrance semicircle.
     * UV `(0.5, 0.5)` is START; a UV radius of 1 is [RaidMath.entranceOuterRadius].
     * Inner 5 ft is 50% opaque; beyond that alpha fades linearly to 10% at 20 ft.
     */
    fun entranceMarker(pixelSize: Int = 512): Bitmap {
        val size = max(pixelSize, 2)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        val outer = RaidMath.entranceOuterRadius
        for (y in 0 until size) {
            val v = (y + 0.5) / size
            val nz = (v - 0.5) * 2.0
            for (x in 0 until size) {
                val u = (x + 0.5) / size
                val nx = (u - 0.5) * 2.0
                val distance = hypot(nx, nz) * outer
                val alpha = (RaidMath.entranceMarkerAlpha(distance) * 255.0).roundToInt().coerceIn(0, 255)
                pixels[y * size + x] = Color.argb(alpha, 255, 255, 255)
            }
        }
        bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
        return bitmap
    }

    fun nameplate(text: String, flashing: Boolean, wrapLabel: Boolean = false, shadowOnly: Boolean = false): Bitmap {
        val lines = if (wrapLabel) {
            RaidMath.wrapNameplate(text).map { it.ifEmpty { " " } }
        } else {
            listOf(text.ifEmpty { " " })
        }
        val fill = when {
            shadowOnly -> Color.BLACK
            flashing -> Color.rgb(255, 122, 122)
            else -> Color.WHITE
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = 72f
            color = fill
            textAlign = if (wrapLabel) Paint.Align.CENTER else Paint.Align.LEFT
        }
        val shadow = Paint(paint).apply { color = Color.BLACK }
        val width = lines.maxOf { paint.measureText(it) }
        val fm = paint.fontMetrics
        val textHeight = fm.descent - fm.ascent
        val padding = 12f
        val shadowOffset = 6f
        val bmpW = max(1, (width + padding * 2 + shadowOffset).toInt())
        val bmpH = max(1, (textHeight * lines.size + padding * 2 + shadowOffset).toInt())
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val x = if (wrapLabel) padding + width / 2f else padding
        for ((index, line) in lines.withIndex()) {
            val y = padding - fm.ascent + index * textHeight
            canvas.drawText(line, x, y, paint)
        }
        return bitmap
    }

    private fun fillHex(
        canvas: Canvas,
        paint: Paint,
        centerX: Double,
        centerY: Double,
        radius: Double,
        tileW: Double,
        tileH: Double,
        imageWidth: Int,
        imageHeight: Int,
    ) {
        val path = Path()
        for (index in 0 until 6) {
            val angle = PI / 2 - index * PI / 3
            val point = imagePoint(
                centerX + radius * cos(angle),
                centerY + radius * sin(angle),
                tileW, tileH, imageWidth, imageHeight,
            )
            if (index == 0) path.moveTo(point.first, point.second) else path.lineTo(point.first, point.second)
        }
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun fillWorldRect(
        canvas: Canvas,
        paint: Paint,
        x: Double,
        y: Double,
        width: Double,
        height: Double,
        tileW: Double,
        tileH: Double,
        imageWidth: Int,
        imageHeight: Int,
    ) {
        val origin = imagePoint(x, y + height, tileW, tileH, imageWidth, imageHeight)
        val opposite = imagePoint(x + width, y, tileW, tileH, imageWidth, imageHeight)
        canvas.drawRect(origin.first, origin.second, opposite.first, opposite.second, paint)
    }

    private fun imagePoint(
        worldX: Double,
        worldY: Double,
        tileW: Double,
        tileH: Double,
        imageWidth: Int,
        imageHeight: Int,
    ): Pair<Float, Float> = (worldX / tileW * imageWidth).toFloat() to ((1 - worldY / tileH) * imageHeight).toFloat()
}
