package de.ossi.preissuche

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Scan (1.0.27): Live-Kamera mit Fenster zum Zielen, Zoom (zwei Finger + Schieber), Antippen = scharf, Licht.
 * Erkennt Text (OCR) und Strichcodes/QR-Codes AM HANDY mit Google ML Kit (offline, kostet nichts).
 * Nur was im Fenster liegt, zaehlt. ÜBERNEHMEN gibt Zeilen und Codes an MainActivity zurueck (Auswahl dort).
 * Kamera-, Zoom- und Fokus-Teil uebernommen aus Foto-Uebersetzer-Android (dort am Handy getestet).
 * Rueckgabe: Extras "lines" (Textzeilen, oben nach unten) und "codes" ("ART|Wert", z.B. "EAN|5712608550164").
 */
class ScanActivity : ComponentActivity() {
    private lateinit var pal: Pal
    private lateinit var preview: PreviewView
    private lateinit var overlay: ScanOverlay
    private lateinit var liveList: LinearLayout
    private lateinit var zoomBar: ZoomBar
    private lateinit var zoomLabel: TextView
    private lateinit var lightBtn: TextView
    private var camera: Camera? = null
    private var torch = false
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val textRec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val barRec = BarcodeScanning.getClient()
    @Volatile private var busy = false
    private var lastRun = 0L
    private var lastFound = 0L
    private var curLines: List<String> = emptyList()
    private var curCodes: List<String> = emptyList()
    private var shownKey = ""
    private var zoomed = false

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun label(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun rounded(fill: Int, stroke: Int?, radius: Float) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(maxOf(1, dp(1f)), stroke)
    }

    private fun alpha(c: Int, a: Int) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        pal = Themes.get(prefs.themeName, prefs.brightness)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(MATCH, MATCH))
        overlay = ScanOverlay(this, pal.acc, pal.warn)
        root.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))

        // Kopf: Zurueck, Licht, Galerie
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            background = rounded(alpha(pal.panel, 0xE6), alpha(pal.acc, 0x90), 14f)
        }
        top.addView(label("<  SCAN", 17f, pal.fg, true).apply {
            setPadding(0, dp(4f), dp(12f), dp(4f))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        lightBtn = label("Licht", 14f, pal.muted).apply {
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            setOnClickListener { toggleLight() }
        }
        top.addView(lightBtn)
        top.addView(label("Galerie", 14f, pal.muted).apply {
            setPadding(dp(10f), dp(6f), dp(4f), dp(6f))
            setOnClickListener { pickImage() }
        })
        root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP).apply {
            setMargins(dp(12f), dp(12f), dp(12f), 0)
        })

        // Zoom rechts: + / Schieber / -  und daneben der Faktor
        val zoomCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4f), 0, dp(4f))
            background = rounded(alpha(pal.panel, 0xC8), alpha(pal.acc, 0x90), 16f)
        }
        zoomCol.addView(label("+", 20f, pal.fg, true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { stepZoom(0.1f) }
        }, LinearLayout.LayoutParams(MATCH, dp(34f)))
        zoomBar = ZoomBar(this, pal.acc, alpha(pal.acc, 0x60)) { v -> camera?.cameraControl?.setLinearZoom(v) }
        zoomCol.addView(zoomBar, LinearLayout.LayoutParams(MATCH, 0, 1f))
        zoomCol.addView(label("-", 22f, pal.fg, true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { stepZoom(-0.1f) }
        }, LinearLayout.LayoutParams(MATCH, dp(34f)))
        root.addView(zoomCol, FrameLayout.LayoutParams(dp(40f), dp(300f), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(8f); bottomMargin = dp(80f)
        })
        zoomLabel = label("1,0x", 13f, Color.WHITE, true).apply { setShadowLayer(4f, 0f, 0f, Color.BLACK) }
        root.addView(zoomLabel, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(54f); bottomMargin = dp(80f)
        })

        // unten: live erkannt + UEBERNEHMEN
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(14f))
            background = rounded(alpha(pal.panel, 0xF0), pal.acc, 16f)
        }
        panel.addView(label("IM FENSTER ERKANNT (live)", 11f, pal.acc, true).apply { letterSpacing = 0.08f })
        liveList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(liveList, LinearLayout.LayoutParams(MATCH, dp(132f)).apply { topMargin = dp(6f) })
        panel.addView(label("Zwei Finger oder Schieber = Zoom, Antippen = scharf", 11f, pal.muted),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4f) })
        panel.addView(label("ÜBERNEHMEN", 16f, pal.accTxt, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.1f
            setPadding(0, dp(12f), 0, dp(12f))
            background = rounded(pal.acc, null, 24f)
            setOnClickListener { take() }
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10f) })
        root.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply {
            setMargins(dp(12f), 0, dp(12f), dp(12f))
        })
        showLive(emptyList(), emptyList())

        // Raender fuer Statusleiste / Navigationsleiste (Android 15 zeichnet bis an den Rand)
        root.setOnApplyWindowInsetsListener { v, ins ->
            val t: Int
            val b: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val s = ins.getInsets(WindowInsets.Type.systemBars())
                t = s.top; b = s.bottom
            } else {
                @Suppress("DEPRECATION")
                t = ins.systemWindowInsetTop
                @Suppress("DEPRECATION")
                b = ins.systemWindowInsetBottom
            }
            v.setPadding(0, t, 0, b)
            ins
        }
        setContentView(root)

        // Zwei Finger = Zoom, Antippen = scharfstellen (wie im Foto-Uebersetzer)
        val zoomDet = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val cam = camera ?: return false
                val zs = cam.cameraInfo.zoomState.value ?: return false
                cam.cameraControl.setZoomRatio((zs.zoomRatio * d.scaleFactor).coerceIn(zs.minZoomRatio, zs.maxZoomRatio))
                zoomed = true
                return true
            }
        })
        overlay.setOnTouchListener { v, e ->
            zoomDet.onTouchEvent(e)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) zoomed = false
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val cam = camera
                if (!zoomed && cam != null) {
                    try {
                        val p = preview.meteringPointFactory.createPoint(e.x, e.y)
                        cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(p).build())
                    } catch (_: Exception) { }
                }
                v.performClick()
            }
            true
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAM)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAM) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startCamera()
        else Toast.makeText(this, "Ohne Kamera-Erlaubnis geht nur Galerie", Toast.LENGTH_LONG).show()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val vier3 = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
                val pv = Preview.Builder().setResolutionSelector(vier3).build()
                pv.setSurfaceProvider(preview.surfaceProvider)
                // Analysebild 4:3 wie die Vorschau, damit die Felder auf dem Bild sitzen
                val analyse = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(ResolutionStrategy(Size(ANALYSE_W, ANALYSE_H),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build())
                    .build()
                analyse.setAnalyzer(exec) { p -> analyse(p) }
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, analyse)
                camera?.cameraInfo?.zoomState?.observe(this) { zs ->
                    zoomBar.value = zs.linearZoom
                    zoomLabel.text = String.format(Locale.GERMAN, "%.1fx", zs.zoomRatio)
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Kamera: ${e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stepZoom(d: Float) {
        val cam = camera ?: return
        val v = ((cam.cameraInfo.zoomState.value?.linearZoom ?: 0f) + d).coerceIn(0f, 1f)
        cam.cameraControl.setLinearZoom(v)
    }

    private fun toggleLight() {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) { Toast.makeText(this, "Kein Licht vorhanden", Toast.LENGTH_SHORT).show(); return }
        torch = !torch
        cam.cameraControl.enableTorch(torch)
        lightBtn.setTextColor(if (torch) pal.acc else pal.muted)
    }

    /** Laeuft im exec (Hintergrund): Text und Codes aus demselben Bild, hoechstens alle SCAN_INTERVAL_MS. */
    private fun analyse(p: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val media = p.image
        if (media == null || busy || now - lastRun < SCAN_INTERVAL_MS) { p.close(); return }
        busy = true
        lastRun = now
        val rot = p.imageInfo.rotationDegrees
        val bw = if (rot == 90 || rot == 270) p.height else p.width
        val bh = if (rot == 90 || rot == 270) p.width else p.height
        try {
            val input = InputImage.fromMediaImage(media, rot)
            val t1 = textRec.process(input)
            val t2 = barRec.process(input)
            Tasks.whenAllComplete(t1, t2).addOnCompleteListener(exec) {
                val text = if (t1.isSuccessful) t1.result else null
                val codes = if (t2.isSuccessful) t2.result ?: emptyList() else emptyList()
                main.post { found(text, codes, bw, bh) }
                p.close()
                busy = false
            }
        } catch (_: Exception) {
            p.close()
            busy = false
        }
    }

    /** Bildkoordinaten -> Ansicht (PreviewView steht auf FIT_CENTER, Analyse und Vorschau 4:3). */
    private fun toView(r: Rect, bw: Int, bh: Int): RectF {
        val s = min(overlay.width.toFloat() / bw, overlay.height.toFloat() / bh)
        val dx = (overlay.width - bw * s) / 2f
        val dy = (overlay.height - bh * s) / 2f
        return RectF(dx + r.left * s, dy + r.top * s, dx + r.right * s, dy + r.bottom * s)
    }

    private fun found(text: Text?, codes: List<Barcode>, bw: Int, bh: Int) {
        if (isFinishing || overlay.width == 0) return
        val fr = overlay.frame
        val lineBoxes = ArrayList<Pair<RectF, String>>()
        text?.textBlocks?.forEach { b ->
            b.lines.forEach { l ->
                val box = l.boundingBox ?: return@forEach
                val v = toView(box, bw, bh)
                val t = l.text.trim()
                if (t.isNotEmpty() && fr.contains(v.centerX(), v.centerY())) lineBoxes.add(v to t)
            }
        }
        lineBoxes.sortWith(compareBy({ it.first.top }, { it.first.left }))
        val codeBoxes = ArrayList<Pair<RectF, String>>()
        codes.forEach { c ->
            val box = c.boundingBox ?: return@forEach
            val v = toView(box, bw, bh)
            val raw = c.rawValue?.trim().orEmpty()
            if (raw.isNotEmpty() && fr.contains(v.centerX(), v.centerY())) codeBoxes.add(v to codeTag(c) + "|" + raw)
        }
        overlay.show(lineBoxes.map { it.first }, codeBoxes.map { it.first })
        val lines = lineBoxes.map { it.second }.distinct()
        val cds = codeBoxes.map { it.second }.distinct()
        val now = SystemClock.elapsedRealtime()
        // Liste nicht bei jedem leeren Bild loeschen (flackert), erst nach HOLD_MS ohne Treffer
        if (lines.isNotEmpty() || cds.isNotEmpty()) {
            lastFound = now
            curLines = lines; curCodes = cds
            showLive(lines, cds)
        } else if (now - lastFound > HOLD_MS) {
            curLines = emptyList(); curCodes = emptyList()
            showLive(emptyList(), emptyList())
        }
    }

    private fun codeTag(c: Barcode): String = when (c.format) {
        Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E -> "EAN"
        Barcode.FORMAT_QR_CODE -> "QR"
        else -> "Code"
    }

    private fun showLive(lines: List<String>, codes: List<String>) {
        val key = (codes + lines).joinToString("\n")
        if (key == shownKey && liveList.childCount > 0) return
        shownKey = key
        liveList.removeAllViews()
        if (lines.isEmpty() && codes.isEmpty()) {
            liveList.addView(label("Fenster auf Text oder Strichcode halten ...", 14f, pal.muted))
            return
        }
        codes.forEach { c ->
            val (tag, v) = c.split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            liveList.addView(label("$tag $v", 15f, pal.warn, true).apply { maxLines = 1 })
        }
        lines.forEach { liveList.addView(label(it, 15f, pal.fg).apply { maxLines = 1 }) }
    }

    private fun take() {
        if (curLines.isEmpty() && curCodes.isEmpty()) {
            Toast.makeText(this, "Noch nichts im Fenster erkannt", Toast.LENGTH_SHORT).show()
            return
        }
        done(curLines, curCodes)
    }

    private fun done(lines: List<String>, codes: List<String>) {
        setResult(RESULT_OK, Intent()
            .putStringArrayListExtra("lines", ArrayList(lines))
            .putStringArrayListExtra("codes", ArrayList(codes)))
        finish()
    }

    // ---------- Galerie: ganzes Bild lesen (ohne Fenster) ----------

    private fun pickImage() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent.createChooser(i, "Bild wählen"), REQ_IMG)
        } catch (_: Exception) {
            Toast.makeText(this, "Keine App zum Bild-Auswählen gefunden", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMG || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val input = InputImage.fromFilePath(this, uri)
            val t1 = textRec.process(input)
            val t2 = barRec.process(input)
            Tasks.whenAllComplete(t1, t2).addOnCompleteListener(ContextCompat.getMainExecutor(this)) {
                val lines = ArrayList<Pair<Int, String>>()
                if (t1.isSuccessful) t1.result?.textBlocks?.forEach { b ->
                    b.lines.forEach { l -> l.text.trim().takeIf { it.isNotEmpty() }?.let { lines.add((l.boundingBox?.top ?: 0) to it) } }
                }
                val codes = if (t2.isSuccessful) t2.result.orEmpty().mapNotNull { c ->
                    c.rawValue?.trim()?.takeIf { it.isNotEmpty() }?.let { codeTag(c) + "|" + it }
                } else emptyList()
                val ls = lines.sortedBy { it.first }.map { it.second }.distinct()
                if (ls.isEmpty() && codes.isEmpty()) {
                    Toast.makeText(this, "Auf dem Bild nichts erkannt", Toast.LENGTH_SHORT).show()
                } else done(ls, codes.distinct())
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Bild nicht lesbar", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try { textRec.close(); barRec.close() } catch (_: Exception) { }
        exec.shutdown()
    }

    companion object {
        private const val REQ_CAM = 31
        private const val REQ_IMG = 32
        private const val ANALYSE_W = 1280
        private const val ANALYSE_H = 960
        private const val SCAN_INTERVAL_MS = 350L
        private const val HOLD_MS = 1500L
    }
}

/** Fenster (Mitte, Rest abgedunkelt) und die erkannten Felder: Text in acc, Codes in warn. */
class ScanOverlay(ctx: Context, private val acc: Int, private val warn: Int) : View(ctx) {
    val frame = RectF()
    private var texts: List<RectF> = emptyList()
    private var codes: List<RectF> = emptyList()
    private val d = resources.displayMetrics.density
    private val dim = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f * d; strokeCap = Paint.Cap.ROUND; color = acc
    }
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 13f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER; setShadowLayer(4f, 0f, 0f, Color.BLACK)
    }

    fun show(t: List<RectF>, c: List<RectF>) { texts = t; codes = c; invalidate() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val fw = w * 0.82f
        val fh = h * 0.24f
        val cy = h * 0.43f
        frame.set((w - fw) / 2f, cy - fh / 2f, (w + fw) / 2f, cy + fh / 2f)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawRect(0f, 0f, w, frame.top, dim)
        c.drawRect(0f, frame.bottom, w, h, dim)
        c.drawRect(0f, frame.top, frame.left, frame.bottom, dim)
        c.drawRect(frame.right, frame.top, w, frame.bottom, dim)
        val l = 22f * d
        val f = frame
        c.drawLine(f.left, f.top, f.left + l, f.top, corner); c.drawLine(f.left, f.top, f.left, f.top + l, corner)
        c.drawLine(f.right, f.top, f.right - l, f.top, corner); c.drawLine(f.right, f.top, f.right, f.top + l, corner)
        c.drawLine(f.left, f.bottom, f.left + l, f.bottom, corner); c.drawLine(f.left, f.bottom, f.left, f.bottom - l, corner)
        c.drawLine(f.right, f.bottom, f.right - l, f.bottom, corner); c.drawLine(f.right, f.bottom, f.right, f.bottom - l, corner)
        c.drawText("Fenster auf Text oder Strichcode halten", w / 2f, f.top - 10f * d, hint)
        val r = 4f * d
        for ((list, col) in listOf(texts to acc, codes to warn)) {
            box.color = col
            fill.color = Color.argb(46, Color.red(col), Color.green(col), Color.blue(col))
            for (b in list) {
                val bb = RectF(b.left - 3 * d, b.top - 3 * d, b.right + 3 * d, b.bottom + 3 * d)
                c.drawRoundRect(bb, r, r, fill)
                c.drawRoundRect(bb, r, r, box)
            }
        }
    }
}

/** Senkrechter Zoom-Schieber (oben = gross). value 0..1 = linearer Zoom der Kamera. */
class ZoomBar(ctx: Context, private val acc: Int, private val track: Int, private val onChange: (Float) -> Unit) : View(ctx) {
    var value = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3f * d; strokeCap = Paint.Cap.ROUND }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pad get() = 12f * d

    override fun onDraw(c: Canvas) {
        val x = width / 2f
        line.color = track
        c.drawLine(x, pad, x, height - pad, line)
        val y = height - pad - value * (height - 2 * pad)
        line.color = acc
        c.drawLine(x, y, x, height - pad, line)
        knob.color = acc
        c.drawCircle(x, y, 9f * d, knob)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
            parent?.requestDisallowInterceptTouchEvent(true)
            value = 1f - ((e.y - pad) / (height - 2 * pad))
            onChange(value)
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
