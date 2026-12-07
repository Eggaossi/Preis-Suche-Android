package de.ossi.preissuche

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Gesamtrahmen um die ganze App (Wunsch Nutzer: mehrere zur Auswahl, leicht, damit das Bild gross bleibt).
 * Jeder Rahmen ist hoechstens ein paar dp breit; der Inhalt wird nur um inset() eingerueckt.
 */
object Frames {
    val names = listOf(
        "Ohne", "Feine Linie", "Akzent-Linie", "Doppellinie", "Leuchten", "Ecken",
        "Gestrichelt", "Verlauf", "Messing", "Perlen", "Konsole", "Neon-Ecken",
        // Art Deco und aeltere Rahmen (Wunsch Nutzer 17.11.2026)
        "Art Deco Gold", "Art Deco Fächer", "Art Deco Designfarbe", "Gatsby", "Silber Deco",
        "Jugendstil", "Antik-Gold", "Viktorianisch", "Holz-Bilderrahmen", "Messing-Nieten",
    )

    /** Einrueckung des Inhalts in dp. */
    fun inset(style: Int): Float = when (style) {
        0 -> 0f
        1, 2, 6 -> 4f
        3, 7, 8 -> 6f
        4, 11 -> 7f
        12, 13, 14, 15, 16, 19 -> 8f
        17, 18, 20 -> 7f
        21 -> 7f
        else -> 6f
    }
}

class FrameDrawable(private val style: Int, private val pal: Pal, private val d: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private fun a(c: Int, alpha: Int) = Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c))

    override fun draw(c: Canvas) {
        cv = c
        val b = RectF(bounds)
        val r = 16f * d
        fun box(inset: Float, width: Float, color: Int, radius: Float = r) {
            p.shader = null
            p.pathEffect = null
            p.strokeWidth = width
            p.color = color
            val rr = RectF(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            c.drawRoundRect(rr, radius, radius, p)
        }
        when (style) {
            1 -> box(2f * d, 1.2f * d, pal.edge)
            2 -> box(2f * d, 1.8f * d, pal.acc)
            3 -> { box(1.5f * d, 1.2f * d, pal.acc); box(4.5f * d, 0.8f * d, a(pal.acc, 0x80), r - 3f * d) }
            4 -> {
                for (i in 4 downTo 1) box(3.5f * d, i * 1.6f * d, a(pal.acc, 0x18))
                box(3.5f * d, 1.4f * d, pal.acc)
            }
            5, 11 -> {
                if (style == 11) for (i in 3 downTo 1) corners(b, i * 1.6f * d, a(pal.acc, 0x22))
                corners(b, if (style == 11) 2.2f * d else 2.5f * d, pal.acc)
                box(2f * d, 0.8f * d, a(pal.edge, 0x90))
            }
            6 -> {
                p.shader = null
                p.strokeWidth = 1.4f * d
                p.color = pal.acc
                p.pathEffect = DashPathEffect(floatArrayOf(7f * d, 5f * d), 0f)
                val rr = RectF(b.left + 2f * d, b.top + 2f * d, b.right - 2f * d, b.bottom - 2f * d)
                c.drawRoundRect(rr, r, r, p)
                p.pathEffect = null
            }
            7 -> {
                p.pathEffect = null
                p.strokeWidth = 2.6f * d
                p.shader = LinearGradient(b.left, b.top, b.right, b.bottom,
                    intArrayOf(pal.acc, pal.muted, pal.acc), null, Shader.TileMode.CLAMP)
                val rr = RectF(b.left + 2.5f * d, b.top + 2.5f * d, b.right - 2.5f * d, b.bottom - 2.5f * d)
                c.drawRoundRect(rr, r, r, p)
                p.shader = null
            }
            8 -> {
                p.pathEffect = null
                p.strokeWidth = 3.2f * d
                p.shader = LinearGradient(b.left, b.top, b.right, b.bottom,
                    intArrayOf(Color.parseColor("#8A6A2E"), Color.parseColor("#F2D27A"),
                        Color.parseColor("#9C7A34"), Color.parseColor("#E8C66A"), Color.parseColor("#7A5A22")),
                    null, Shader.TileMode.CLAMP)
                val rr = RectF(b.left + 2.5f * d, b.top + 2.5f * d, b.right - 2.5f * d, b.bottom - 2.5f * d)
                c.drawRoundRect(rr, r, r, p)
                p.shader = null
                box(5f * d, 0.7f * d, a(Color.BLACK, 0x60), r - 3f * d)
            }
            9 -> {
                box(3f * d, 0.8f * d, a(pal.edge, 0xA0))
                f.color = pal.acc
                val step = 14f * d
                val rad = 1.4f * d
                val inset = 3f * d
                var x = b.left + r
                while (x < b.right - r) {
                    c.drawCircle(x, b.top + inset, rad, f); c.drawCircle(x, b.bottom - inset, rad, f); x += step
                }
                var y = b.top + r
                while (y < b.bottom - r) {
                    c.drawCircle(b.left + inset, y, rad, f); c.drawCircle(b.right - inset, y, rad, f); y += step
                }
            }
            12, 14, 16 -> {
                // Art Deco: Doppellinie + gestufte Ecken + Raute oben/unten in der Mitte
                val col = if (style == 14) pal.acc else 0
                val sh = when (style) { 12 -> gold(b); 16 -> silver(b); else -> null }
                metal(b, 2f * d, 1.8f * d, sh, col, 4f * d)
                metal(b, 6f * d, 0.8f * d, sh, col, 2f * d)
                for ((cx, cy, sx, sy) in quad(b)) steps(cx, cy, sx, sy, sh, col)
                diamond(b.centerX(), b.top + 4f * d, sh, col)
                diamond(b.centerX(), b.bottom - 4f * d, sh, col)
            }
            13 -> {
                // Faecher in den Ecken
                val sh = gold(b)
                metal(b, 2f * d, 1.6f * d, sh, 0, 3f * d)
                metal(b, 5.5f * d, 0.7f * d, sh, 0, 2f * d)
                for ((cx, cy, sx, sy) in quad(b)) fan(cx, cy, sx, sy, sh)
            }
            15 -> {
                // Gatsby: drei Goldlinien, Rauten an allen vier Seiten
                val sh = gold(b)
                metal(b, 1.5f * d, 1.4f * d, sh, 0, 2f * d)
                metal(b, 4f * d, 0.7f * d, sh, 0, 2f * d)
                metal(b, 6.2f * d, 0.7f * d, sh, 0, 2f * d)
                diamond(b.centerX(), b.top + 4f * d, sh, 0)
                diamond(b.centerX(), b.bottom - 4f * d, sh, 0)
                diamond(b.left + 4f * d, b.centerY(), sh, 0)
                diamond(b.right - 4f * d, b.centerY(), sh, 0)
                for ((cx, cy, sx, sy) in quad(b)) steps(cx, cy, sx, sy, sh, 0)
            }
            17 -> {
                // Jugendstil: feine Linie, geschwungene Ecken
                box(3f * d, 1.1f * d, pal.acc, 12f * d)
                for ((cx, cy, sx, sy) in quad(b)) curl(cx, cy, sx, sy)
            }
            18 -> {
                // Antik-Gold: breite Goldkante, dunkle Innenlinie, Eckquadrate
                val sh = gold(b)
                metal(b, 2.6f * d, 3.2f * d, sh, 0, 3f * d)
                box(5.2f * d, 0.7f * d, a(Color.BLACK, 0x70), 2f * d)
                f.shader = sh
                val q = 4.5f * d
                for ((cx, cy, sx, sy) in quad(b)) {
                    val x = cx + sx * 2.6f * d; val y = cy + sy * 2.6f * d
                    c.drawRect(minOf(x, x + sx * q * 2), minOf(y, y + sy * q * 2), maxOf(x, x + sx * q * 2),
                        maxOf(y, y + sy * q * 2), f)
                }
                f.shader = null
            }
            19 -> {
                // Viktorianisch: Doppellinie, Kreis-Ornamente in den Ecken und Mitten
                metal(b, 2f * d, 1.2f * d, null, pal.acc, 3f * d)
                metal(b, 5f * d, 0.7f * d, null, a(pal.acc, 0xA0), 2f * d)
                p.shader = null; p.color = pal.acc; p.strokeWidth = 1.1f * d
                for ((cx, cy, sx, sy) in quad(b)) {
                    c.drawCircle(cx + sx * 7f * d, cy + sy * 7f * d, 4f * d, p)
                    f.color = pal.acc
                    c.drawCircle(cx + sx * 7f * d, cy + sy * 7f * d, 1.5f * d, f)
                }
                for ((x, y) in listOf(b.centerX() to b.top + 3.5f * d, b.centerX() to b.bottom - 3.5f * d)) {
                    c.drawCircle(x, y, 3f * d, p)
                    c.drawCircle(x - 7f * d, y, 1.4f * d, f); c.drawCircle(x + 7f * d, y, 1.4f * d, f)
                }
            }
            20 -> {
                // Holz-Bilderrahmen
                p.pathEffect = null
                p.strokeWidth = 4.5f * d
                p.shader = LinearGradient(b.left, b.top, b.left + 9f * d, b.top + 3f * d,
                    intArrayOf(Color.parseColor("#5A3519"), Color.parseColor("#8B5A2B"),
                        Color.parseColor("#6B4020"), Color.parseColor("#A0703A")), null, Shader.TileMode.MIRROR)
                val rr = RectF(b.left + 3f * d, b.top + 3f * d, b.right - 3f * d, b.bottom - 3f * d)
                c.drawRoundRect(rr, 6f * d, 6f * d, p)
                p.shader = null
                box(5.6f * d, 0.8f * d, Color.parseColor("#D9B36A"), 3f * d)
            }
            21 -> {
                // Messing-Nieten
                val sh = brass(b)
                metal(b, 2.5f * d, 2.4f * d, sh, 0, 5f * d)
                f.shader = sh
                val st = 30f * d
                val o = 2.5f * d
                var x = b.left + 14f * d
                while (x < b.right - 10f * d) { c.drawCircle(x, b.top + o, 2f * d, f); c.drawCircle(x, b.bottom - o, 2f * d, f); x += st }
                var y = b.top + 14f * d
                while (y < b.bottom - 10f * d) { c.drawCircle(b.left + o, y, 2f * d, f); c.drawCircle(b.right - o, y, 2f * d, f); y += st }
                f.shader = null
            }
            10 -> {
                box(2f * d, 1.4f * d, pal.edge, 6f * d)
                box(4.5f * d, 0.7f * d, a(pal.acc, 0x90), 4f * d)
                f.color = pal.acc
                val o = 9f * d
                for ((x, y) in listOf(b.left + o to b.top + o, b.right - o to b.top + o,
                        b.left + o to b.bottom - o, b.right - o to b.bottom - o)) c.drawCircle(x, y, 1.8f * d, f)
            }
        }
    }

    // ---------- Bausteine fuer Art Deco / Antik ----------

    private fun grad(b: RectF, cols: List<String>) = LinearGradient(b.left, b.top, b.right, b.bottom,
        cols.map { Color.parseColor(it) }.toIntArray(), null, Shader.TileMode.CLAMP)
    private fun gold(b: RectF) = grad(b, listOf("#8C6B26", "#F3DE8A", "#B8913E", "#FBEAA6", "#8C6B26", "#E2C068"))
    private fun silver(b: RectF) = grad(b, listOf("#6F757B", "#E9EDF0", "#9EA4AA", "#F6F8FA", "#7C8288", "#D5DADF"))
    private fun brass(b: RectF) = grad(b, listOf("#7A5A22", "#E8C66A", "#9C7A34", "#F2D27A", "#8A6A2E"))

    /** Linie rundum; sh = Metall-Verlauf, sonst Farbe col. */
    private fun metal(b: RectF, inset: Float, w: Float, sh: Shader?, col: Int, radius: Float) {
        p.pathEffect = null
        p.strokeWidth = w
        p.shader = sh
        p.color = if (sh == null) col else Color.WHITE
        val rr = RectF(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
        cv?.drawRoundRect(rr, radius, radius, p)
        p.shader = null
    }

    /** Die vier Ecken: Punkt + Richtung nach innen. */
    private fun quad(b: RectF) = listOf(
        Quad(b.left, b.top, 1f, 1f), Quad(b.right, b.top, -1f, 1f),
        Quad(b.left, b.bottom, 1f, -1f), Quad(b.right, b.bottom, -1f, -1f))

    data class Quad(val x: Float, val y: Float, val sx: Float, val sy: Float)

    /** Art-Deco-Stufen: drei kleiner werdende Winkel. */
    private fun steps(cx: Float, cy: Float, sx: Float, sy: Float, sh: Shader?, col: Int) {
        p.pathEffect = null
        p.shader = sh
        p.color = if (sh == null) col else Color.WHITE
        p.strokeWidth = 1.2f * d
        for (k in 0..2) {
            val o = (8f + k * 3.2f) * d
            val len = (16f - k * 4.5f) * d
            val x = cx + sx * o; val y = cy + sy * o
            cv?.drawLine(x, y, x + sx * len, y, p)
            cv?.drawLine(x, y, x, y + sy * len, p)
        }
        p.shader = null
    }

    /** Kleine Raute. */
    private fun diamond(x: Float, y: Float, sh: Shader?, col: Int) {
        val r = 3.6f * d
        val path = android.graphics.Path().apply {
            moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); close()
        }
        f.shader = sh
        f.color = if (sh == null) col else Color.WHITE
        cv?.drawPath(path, f)
        f.shader = null
        p.shader = null; p.color = Color.argb(0x90, 0, 0, 0); p.strokeWidth = 0.6f * d
        cv?.drawPath(path, p)
    }

    /** Art-Deco-Faecher in einer Ecke. */
    private fun fan(cx: Float, cy: Float, sx: Float, sy: Float, sh: Shader?) {
        val ox = cx + sx * 5.5f * d; val oy = cy + sy * 5.5f * d
        val rad = 16f * d
        p.pathEffect = null; p.shader = sh; p.color = Color.WHITE; p.strokeWidth = 1f * d
        for (i in 0..6) {
            val ang = Math.toRadians(i * 15.0)
            val ex = ox + sx * (rad * Math.cos(ang)).toFloat()
            val ey = oy + sy * (rad * Math.sin(ang)).toFloat()
            cv?.drawLine(ox, oy, ex, ey, p)
        }
        val start = when { sx > 0 && sy > 0 -> 0f; sx < 0 && sy > 0 -> 90f; sx < 0 && sy < 0 -> 180f; else -> 270f }
        for (k in listOf(1f, 0.6f)) {
            val rr = rad * k
            cv?.drawArc(RectF(ox - rr, oy - rr, ox + rr, oy + rr), start, 90f, false, p)
        }
        p.shader = null
    }

    /** Jugendstil-Schnoerkel: zwei Boegen und ein Punkt. */
    private fun curl(cx: Float, cy: Float, sx: Float, sy: Float) {
        p.pathEffect = null; p.shader = null; p.color = pal.acc; p.strokeWidth = 1.3f * d
        val ox = cx + sx * 3f * d; val oy = cy + sy * 3f * d
        val start = when { sx > 0 && sy > 0 -> 0f; sx < 0 && sy > 0 -> 90f; sx < 0 && sy < 0 -> 180f; else -> 270f }
        for (rr in listOf(18f * d, 11f * d)) {
            cv?.drawArc(RectF(ox - rr, oy - rr, ox + rr, oy + rr), start, 90f, false, p)
        }
        f.shader = null; f.color = pal.acc
        cv?.drawCircle(cx + sx * 9f * d, cy + sy * 9f * d, 1.8f * d, f)
    }

    /** Vier L-foermige Ecken. */
    private fun corners(b: RectF, w: Float, color: Int) {
        p.shader = null
        p.pathEffect = null
        p.strokeWidth = w
        p.color = color
        p.strokeCap = Paint.Cap.ROUND
        val i = 2.5f * d
        val len = 26f * d
        val l = b.left + i; val t = b.top + i; val rgt = b.right - i; val bot = b.bottom - i
        c(l, t, l + len, t); c(l, t, l, t + len)
        c(rgt, t, rgt - len, t); c(rgt, t, rgt, t + len)
        c(l, bot, l + len, bot); c(l, bot, l, bot - len)
        c(rgt, bot, rgt - len, bot); c(rgt, bot, rgt, bot - len)
        p.strokeCap = Paint.Cap.BUTT
    }

    private var cv: Canvas? = null
    private fun c(x1: Float, y1: Float, x2: Float, y2: Float) { cv?.drawLine(x1, y1, x2, y2, p) }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
