package de.ossi.preissuche

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** Hintergrund "Blaupause": Petrol mit hellem Schein oben, feines Raster (12 dp) und grobes Raster (60 dp). */
class BlueprintGrid(private val pal: Pal, private val d: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun a(c: Int, alpha: Int) = Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c))

    override fun draw(c: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        // Grund + Schein von oben
        c.drawColor(pal.bg)
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(w / 2f, 0f, maxOf(w, h * 0.6f),
            intArrayOf(Color.parseColor("#0E4048"), a(pal.bg, 0)), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        // Raster
        p.style = Paint.Style.STROKE
        p.strokeWidth = maxOf(1f, d * 0.6f)
        val fine = 12f * d
        val coarse = 60f * d
        p.color = a(pal.acc, 9)
        var x = 0f
        while (x < w) { c.drawLine(x, 0f, x, h, p); x += fine }
        var y = 0f
        while (y < h) { c.drawLine(0f, y, w, y, p); y += fine }
        p.color = a(pal.acc, 18)
        x = 0f
        while (x < w) { c.drawLine(x, 0f, x, h, p); x += coarse }
        y = 0f
        while (y < h) { c.drawLine(0f, y, w, y, p); y += coarse }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
