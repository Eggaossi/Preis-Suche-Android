package de.ossi.preissuche

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.roundToInt

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
const val MAX_CLIP_CHARS = 400_000

/** Gemeinsame Bausteine: Design, Zoom, Knoepfe, Randabstaende. Oberflaeche komplett im Code. */
abstract class BaseActivity : Activity() {
    lateinit var prefs: Prefs
    lateinit var pal: Pal
    var zoom = 1f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        pal = Themes.get(prefs.themeName, prefs.brightness)
        zoom = prefs.zoom / 100f
        window.decorView.setBackgroundColor(pal.bg)
    }

    fun dp(v: Float): Int = (v * resources.displayMetrics.density * zoom).roundToInt()
    fun dp(v: Int): Int = dp(v.toFloat())

    fun face(bold: Boolean): Typeface {
        val base = if (pal.mono) Typeface.MONOSPACE else Typeface.SANS_SERIF
        return Typeface.create(base, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    fun label(s: CharSequence, size: Float = 15f, color: Int = pal.fg, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            setTextColor(color)
            textSize = size * zoom
            typeface = face(bold)
        }

    /** Leuchten um die Schrift (Blueprint-Look), in Akzentfarbe. */
    fun glow(tv: TextView, radius: Float = 8f, alpha: Int = 0xB0): TextView {
        if (!pal.light) tv.setShadowLayer(dp(radius).toFloat(), 0f, 0f,
            Color.argb(alpha, Color.red(pal.acc), Color.green(pal.acc), Color.blue(pal.acc)))
        return tv
    }

    /** Farbe c mit Deckkraft a (0-255). */
    fun alpha(c: Int, a: Int): Int = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))

    fun rounded(fill: Int, stroke: Int? = null, radius: Float = 10f): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(maxOf(1, dp(1)), stroke)
        }

    fun ripple(content: GradientDrawable): RippleDrawable {
        val c = if (pal.light) Color.argb(40, 0, 0, 0) else Color.argb(50, 255, 255, 255)
        return RippleDrawable(ColorStateList.valueOf(c), content, null)
    }

    fun button(text: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        label(text, 14f, if (primary) primaryText() else pal.fg, true).apply {
            gravity = Gravity.CENTER
            background = knob(if (primary) pal.acc else pal.card, primary)
            setPadding(dp(14), dp(10), dp(14), dp(10) + knobDepth())
            isClickable = true
            setOnClickListener { onClick() }
        }

    // ---------- Knopf-Stile (Optionen: Flach, 3D, 3D-Glanz, Kontur) ----------

    private fun mix(c: Int, target: Int, t: Float) = Color.rgb(
        (Color.red(c) + (Color.red(target) - Color.red(c)) * t).toInt(),
        (Color.green(c) + (Color.green(target) - Color.green(c)) * t).toInt(),
        (Color.blue(c) + (Color.blue(target) - Color.blue(c)) * t).toInt())

    /** Schriftfarbe auf einem hervorgehobenen Knopf (bei Kontur ist er durchsichtig). */
    fun primaryText(): Int = if (prefs.buttonStyle == 3) pal.acc else pal.accTxt

    /** Zusaetzlicher Abstand unten fuer die 3D-Kante. */
    fun knobDepth(): Int = if (prefs.buttonStyle == 1 || prefs.buttonStyle == 2) dp(3) else 0

    /** Hintergrund fuer Knoepfe und Leisten-Chips im gewaehlten Stil (mit Druck-Effekt). */
    fun knob(fill: Int, primary: Boolean, radius: Float = 10f): android.graphics.drawable.Drawable {
        val r = dp(radius).toFloat()
        return when (prefs.buttonStyle) {
            1, 2 -> {
                val depth = dp(3)
                val shadow = GradientDrawable().apply { cornerRadius = r; setColor(mix(fill, Color.BLACK, 0.5f)) }
                val face = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(mix(fill, Color.WHITE, 0.22f), fill, mix(fill, Color.BLACK, 0.12f))).apply {
                    cornerRadius = r
                    setStroke(max(1, dp(1)), mix(fill, Color.WHITE, if (primary) 0.35f else 0.18f))
                }
                val layers = ArrayList<android.graphics.drawable.Drawable>()
                layers.add(shadow)
                layers.add(face)
                if (prefs.buttonStyle == 2) {
                    // Glanz: helle obere Haelfte
                    layers.add(GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(Color.argb(0x55, 255, 255, 255), Color.argb(0x10, 255, 255, 255), Color.TRANSPARENT))
                        .apply { cornerRadius = r })
                }
                val ld = android.graphics.drawable.LayerDrawable(layers.toTypedArray())
                ld.setLayerInset(0, 0, depth, 0, 0)
                for (i in 1 until layers.size) ld.setLayerInset(i, 0, 0, 0, depth)
                ripple3d(ld)
            }
            3 -> ripple(GradientDrawable().apply {
                cornerRadius = r
                setColor(if (primary) Color.argb(0x30, Color.red(pal.acc), Color.green(pal.acc), Color.blue(pal.acc))
                    else Color.TRANSPARENT)
                setStroke(max(1, dp(1.6f)), if (primary) pal.acc else pal.edge)
            })
            else -> ripple(if (primary) rounded(fill, null, radius) else rounded(fill, pal.edge, radius))
        }
    }

    private fun ripple3d(content: android.graphics.drawable.Drawable): RippleDrawable {
        val c = if (pal.light) Color.argb(40, 0, 0, 0) else Color.argb(50, 255, 255, 255)
        return RippleDrawable(ColorStateList.valueOf(c), content, null)
    }

    fun edit(value: String, hint: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText =
        EditText(this).apply {
            setText(value)
            this.hint = hint
            isSingleLine = true
            inputType = type
            setTextColor(pal.fg)
            setHintTextColor(pal.muted)
            textSize = 15f * zoom
            typeface = face(false)
            background = rounded(pal.card, pal.edge)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

    fun lp(w: Int, h: Int, weight: Float = 0f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight)

    fun hRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    /** Inhalt setzen, randlos zeichnen und Statusleiste/Navigation/Tastatur als Abstand beruecksichtigen. */
    fun setRoot(inner: View) {
        if (pal.name == Themes.BLUEPRINT) inner.background = BlueprintGrid(pal, resources.displayMetrics.density)
        else inner.setBackgroundColor(pal.bg)
        // Gesamtrahmen (Optionen): Inhalt leicht einruecken, Rahmen als Vordergrund darueber
        val style = prefs.frame
        val framed: View = if (style <= 0) inner else FrameLayout(this).apply {
            val w = (Frames.inset(style) * resources.displayMetrics.density).roundToInt()
            setPadding(w, w, w, w)
            setBackgroundColor(pal.bg)
            addView(inner, FrameLayout.LayoutParams(MATCH, MATCH))
            foreground = FrameDrawable(style, pal, resources.displayMetrics.density)
        }
        // aussen: nimmt die Abstaende fuer Statusleiste/Navigation/Tastatur
        val root = FrameLayout(this)
        root.addView(framed, FrameLayout.LayoutParams(MATCH, MATCH))
        root.setBackgroundColor(pal.bg)
        setContentView(root)
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = pal.bg
            window.navigationBarColor = pal.bg
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (pal.light) mask else 0, mask)
            root.setOnApplyWindowInsetsListener { v, ins ->
                val b = ins.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()
                )
                v.setPadding(b.left, b.top, b.right, b.bottom)
                ins
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                (if (pal.light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
            root.setOnApplyWindowInsetsListener { v, ins ->
                @Suppress("DEPRECATION")
                v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop,
                    ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
                ins
            }
        }
        root.requestApplyInsets()
    }

    /** Dialog im App-Design: Titel oben, Inhalt fuellt build(). */
    fun dialogBox(title: String, build: (Dialog, LinearLayout) -> Unit): Dialog {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(pal.panel, pal.edge, 14f)
        }
        box.addView(label(title, 17f, pal.acc, true))
        build(d, box)
        d.setContentView(box)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.show()
        d.window?.setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(), WRAP)
        return d
    }

    /** In die Zwischenablage. false, wenn der Text zu gross ist (Android-Grenze ca. 1 MB). */
    fun copy(text: String, what: String): Boolean {
        if (text.length > MAX_CLIP_CHARS) {
            toast("Zu groß für die Zwischenablage - bitte mit Filter oder Suche eingrenzen")
            return false
        }
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(what, text))
            // Ab Android 13 zeigt das System selbst eine Meldung
            if (Build.VERSION.SDK_INT < 33) toast("$what kopiert")
            true
        } catch (e: Exception) {
            toast("Kopieren fehlgeschlagen: ${e.javaClass.simpleName}")
            false
        }
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
