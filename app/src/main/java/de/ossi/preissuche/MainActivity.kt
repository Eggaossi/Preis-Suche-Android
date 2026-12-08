package de.ossi.preissuche

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : BaseActivity() {

    private val pool = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var uiSig = ""
    private var searching = false
    private var result: SearchResult? = null
    /** 1.0.40: Produktart der letzten Suche (fuer "Beobachten" - gleiche Seiten wie die Suche) */
    private var lastKind = ""
    private var error: String? = null

    private lateinit var field: EditText
    private lateinit var balanceLine: TextView
    private lateinit var infoLeft: TextView
    private lateinit var infoRight: TextView
    private lateinit var progress: ProgressBar
    private lateinit var results: LinearLayout
    private lateinit var searchBtn: TextView
    private lateinit var chipRow: LinearLayout
    private lateinit var imageRow: LinearLayout

    /** Screenshot/Foto fuer die naechste Suche (JPEG Base64) und Vorschau. */
    private var pendingImage: String? = null
    private var pendingThumb: Bitmap? = null
    private var photoUri: Uri? = null
    private var fetcher: PageFetcher? = null

    private val loc = Locale.GERMANY
    private fun euro(v: Double) = String.format(loc, "%.2f €", v)
    private fun dollar(v: Double) = String.format(loc, "%.2f $", v)
    private fun dollar3(v: Double) = String.format(loc, "%.3f $", v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uiSig = prefs.uiSignature()
        savedInstanceState?.getString("photoUri")?.let { photoUri = Uri.parse(it) }
        result = SearchResult.fromJson(prefs.lastResult)
        buildUi()
        handleShare(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        photoUri?.let { outState.putString("photoUri", it.toString()) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        if (prefs.uiSignature() != uiSig) {
            recreate()
            return
        }
        updateBalance()
        buildChips()
    }

    override fun onDestroy() {
        fetcher?.destroy()
        pool.shutdown()   // laufende Suche darf fertig werden (Kosten werden trotzdem gezaehlt)
        super.onDestroy()
    }

    // ---------- Oberflaeche ----------

    private fun buildUi() {
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(16))
        }
        scroll.addView(box)

        // Kopf
        val head = hRow()
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Kompakt (1.0.19): Titel + Guthaben in zwei Zeilen, keine Untertitel-/PRODUKT-Zeile
        titles.addView(glow(label("PREIS-SUCHE", 19f, pal.fg, true).apply { letterSpacing = 0.12f }, 8f))
        balanceLine = label("", 11f, pal.muted).apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        titles.addView(balanceLine)
        head.addView(titles, lp(0, WRAP, 1f))
        head.addView(iconButton("\u2699\uFE0E") { startActivity(Intent(this, SettingsActivity::class.java)) },
            lp(dp(38), dp(38)))
        box.addView(head)

        // Suchfeld
        val sRow = hRow()
        field = edit(prefs.lastQuery, "z.B. Bosch GSR 18V-55", InputType.TYPE_CLASS_TEXT).apply {
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = rounded(alpha(Color.BLACK, 0x70), alpha(pal.acc, 0x90), 10f)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            setOnEditorActionListener { _, actionId, ev ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                    (ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)) {
                    startSearch(); true
                } else false
            }
        }
        sRow.addView(field, lp(0, WRAP, 1f))
        // Loeschen: Feld, Bild und Ergebnis leeren (neue Suche)
        sRow.addView(iconButton("\u2715\uFE0E") { clearAll() }.apply { textSize = 16f * zoom },
            lp(dp(38), dp(38)).apply { leftMargin = dp(6) })
        searchBtn = glow(button("SUCHEN", true) { startSearch() }.apply { letterSpacing = 0.1f }, 6f)
        searchBtn.background = knob(pal.acc, true, 22f)
        sRow.addView(searchBtn, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        box.addView(sRow, lp(MATCH, WRAP).apply { topMargin = dp(10) })

        // 1.0.34: Zeile 1 Filter (Neu / Gebraucht / Nur Italien), Zeile 2 Eingabe SCAN / FOTO / BILD gleich breit
        // (vorher alles in einer Reihe, "Scan" rechts abgeschnitten)
        chipRow = hRow()
        box.addView(hScroll(chipRow), lp(MATCH, WRAP).apply { topMargin = dp(7) })
        buildChips()
        val inRow = hRow()
        inRow.addView(button("SCAN", true) { openScan() }.apply { textSize = 13f }, lp(0, WRAP, 1f))
        inRow.addView(button("FOTO") { takePhoto() }.apply { textSize = 13f }, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
        inRow.addView(button("BILD") { pickImage() }.apply { textSize = 13f }, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
        // 1.0.40: Liste der beobachteten Produkte
        inRow.addView(button("LISTE") { showWatchList() }.apply { textSize = 13f }, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
        box.addView(inRow, lp(MATCH, WRAP).apply { topMargin = dp(9) })
        imageRow = hRow()
        box.addView(imageRow, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        buildImageRow()

        // Status + Fortschritt
        val iRow = hRow()
        infoLeft = label("", 11f, pal.muted).apply { maxLines = 2 }
        infoRight = label("", 11f, pal.muted).apply { gravity = Gravity.END; letterSpacing = 0.05f }
        iRow.addView(infoLeft, lp(0, WRAP, 1f))
        iRow.addView(infoRight, lp(WRAP, WRAP))
        box.addView(iRow, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(pal.acc)
            progressTintList = ColorStateList.valueOf(pal.acc)
            progressBackgroundTintList = ColorStateList.valueOf(alpha(pal.acc, 0x30))
            visibility = View.INVISIBLE
        }
        box.addView(progress, lp(MATCH, dp(6)).apply { topMargin = dp(4) })

        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(results, lp(MATCH, WRAP))

        box.addView(View(this), lp(MATCH, 0, 1f))
        box.addView(label("Preise ohne Gewähr - vor dem Kauf im Shop prüfen.", 10f, alpha(pal.muted, 0xA0))
            .apply { gravity = Gravity.CENTER; letterSpacing = 0.08f }, lp(MATCH, WRAP).apply { topMargin = dp(18) })

        setRoot(scroll)
        updateBalance()
        showResult()
    }

    private fun caption(t: String) = label(t, 10f, pal.muted).apply {
        letterSpacing = 0.2f
        setPadding(0, dp(16), 0, dp(6))
    }

    private fun iconButton(sym: String, onClick: () -> Unit): TextView =
        label(sym, 20f, pal.acc, false).apply {
            gravity = Gravity.CENTER
            background = ripple(rounded(pal.card, alpha(pal.acc, 0x90), 10f))
            isClickable = true
            setOnClickListener { onClick() }
            glow(this, 6f)
        }

    private fun chip(text: String, on: Boolean, onClick: () -> Unit): TextView =
        label(text, 11.5f, if (on) pal.fg else pal.muted, on).apply {
            letterSpacing = 0.03f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = ripple(rounded(alpha(pal.acc, if (on) 0x40 else 0x10), alpha(pal.acc, if (on) 0xD0 else 0x60), 14f))
            isClickable = true
            setOnClickListener { onClick() }
            if (on) glow(this, 5f, 0x80)
        }

    private fun buildChips() {
        if (!::chipRow.isInitialized) return
        chipRow.removeAllViews()
        chipRow.addView(chip("Neu", prefs.wantNew) {
            prefs.wantNew = !prefs.wantNew
            if (!prefs.wantNew && !prefs.wantUsed) prefs.wantUsed = true
            buildChips()
            searchAgain()
        })
        chipRow.addView(chip("Gebraucht", prefs.wantUsed) {
            prefs.wantUsed = !prefs.wantUsed
            if (!prefs.wantNew && !prefs.wantUsed) prefs.wantNew = true
            buildChips()
            searchAgain()
        }, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
        chipRow.addView(chip("Nur " + Config.COUNTRIES[prefs.country].first, prefs.onlyLocalShops) {
            prefs.onlyLocalShops = !prefs.onlyLocalShops
            buildChips()
            // 1.0.37: Einschalten filtert die vorhandene Liste sofort (kostet nichts), Ausschalten sucht neu
            if (prefs.onlyLocalShops) showResult() else searchAgain()
        }, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
        // Foto / Bild / Scan: seit 1.0.34 eigene Zeile darunter (onCreate)
    }

    // ---------- Beobachten (1.0.40) ----------

    /** Ergebnis der letzten Pruefung eines beobachteten Produkts anzeigen (kostet nichts). */
    private fun showWatched(w: WatchItem) {
        val r = SearchResult.fromJson(w.resultJson)
        if (r == null) { toast("Noch nicht geprüft"); showWatchList(); return }
        field.setText(w.name)
        result = r
        error = null
        sourceFilter = null
        showResult()
    }

    /** Liste "Beobachtet": Preis + Pfeil je Produkt, Abstand waehlen, JETZT PRUEFEN, lange druecken = entfernen. */
    private fun showWatchList() {
        dialogBox("BEOBACHTET") { d, box ->
            val list = Watch.load(this)
            box.addView(label("Die App prüft diese Produkte im Hintergrund. ▼ grün = billiger, ▲ orange = teurer " +
                "(seit der Prüfung davor). Antippen = Liste zeigen, lange drücken = entfernen. Kosten ca. 0,5 Cent je Produkt.",
                11.5f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(4) })
            // Abstand
            box.addView(caption("PRÜFEN ALLE"), lp(MATCH, WRAP))
            val iRow = hRow()
            Watch.INTERVALS.forEachIndexed { i, h ->
                iRow.addView(chip(Watch.intervalName(h), Watch.interval(this) == h) {
                    Watch.setInterval(this, h); d.dismiss(); showWatchList()
                }, lp(WRAP, WRAP).apply { if (i > 0) leftMargin = dp(6) })
            }
            box.addView(hScroll(iRow), lp(MATCH, WRAP))
            // 1.0.41: Durchsichtigkeit des Widgets (wie Jobsuche)
            box.addView(caption("WIDGET DURCHSICHTIG"), lp(MATCH, WRAP))
            val tRow = hRow()
            listOf(0, 25, 50, 75).forEachIndexed { i, t ->
                tRow.addView(chip("$t %", Watch.transparency(this) == t) {
                    Watch.setTransparency(this, t); d.dismiss(); showWatchList()
                }, lp(WRAP, WRAP).apply { if (i > 0) leftMargin = dp(6) })
            }
            box.addView(hScroll(tRow), lp(MATCH, WRAP))
            // Produkte
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            if (list.isEmpty()) inner.addView(label("Noch nichts beobachtet. Such ein Produkt und tippe unter dem Ergebnis " +
                "auf BEOBACHTEN.", 13f, pal.fg), lp(MATCH, WRAP).apply { topMargin = dp(10) })
            list.forEach { w ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), dp(7), dp(8), dp(7))
                    background = ripple(rounded(alpha(pal.acc, 0x10), alpha(pal.acc, 0x60), 8f))
                    isClickable = true
                    setOnClickListener { d.dismiss(); showWatched(w) }
                    setOnLongClickListener {
                        confirmRemove(w) { d.dismiss(); showWatchList() }; true
                    }
                }
                val top = hRow()
                top.addView(label(w.name, 13.5f, pal.fg, true).apply { maxLines = 2 }, lp(0, WRAP, 1f))
                top.addView(label(PriceWidget.priceText(w), 13.5f, pal.acc, true).apply {
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                }, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
                val a = PriceWidget.arrow(w)
                if (a.isNotEmpty()) top.addView(label(a, 12.5f,
                    if ((w.change ?: 0.0) < 0) PriceWidget.GREEN else pal.warn, true), lp(WRAP, WRAP).apply { leftMargin = dp(6) })
                row.addView(top)
                val info = listOf(if (w.error.isNotEmpty()) w.error else w.shop, PriceWidget.standText(w))
                    .filter { it.isNotBlank() }.joinToString(" · ")
                row.addView(label(info, 10.5f, if (w.error.isNotEmpty()) pal.warn else pal.muted).apply { maxLines = 2 })
                // 1.0.41: Preisverlauf + Tiefstpreis
                w.low?.let { (t, p) ->
                    if (w.history.size > 1) {
                        row.addView(label("Tiefstpreis ${PriceWidget.euro(p)} am ${PriceWidget.day(t)}" +
                            (if (w.atLow) " · JETZT TIEF" else " · jetzt ${PriceWidget.priceText(w)}"), 10.5f,
                            if (w.atLow) PriceWidget.GREEN else pal.muted, w.atLow))
                        row.addView(SparkView(w.history.map { it.second }), lp(MATCH, dp(34)).apply { topMargin = dp(3) })
                    }
                }
                // 1.0.41: gewaehlte Shops mit eigenem Preis + Pfeil
                w.shops.forEach { s ->
                    val sp = w.perShop[s]
                    val sr = hRow()
                    sr.addView(label("  $s", 11.5f, pal.fg), lp(0, WRAP, 1f))
                    sr.addView(label(if (sp != null) PriceWidget.priceText(sp.price, sp.pieces, sp.shipKnown) else "–", 11.5f, pal.acc, true))
                    val sa = PriceWidget.arrow(sp?.change)
                    if (sa.isNotEmpty()) sr.addView(label(sa, 11f,
                        if ((sp?.change ?: 0.0) < 0) PriceWidget.GREEN else pal.warn, true), lp(WRAP, WRAP).apply { leftMargin = dp(6) })
                    row.addView(sr, lp(MATCH, WRAP).apply { topMargin = dp(2) })
                }
                val links = hRow()
                links.addView(label(if (w.shops.isEmpty()) "SHOPS WÄHLEN" else "SHOPS ÄNDERN",
                    10.5f, pal.acc, true).apply {
                    letterSpacing = 0.08f
                    setPadding(0, dp(6), dp(14), dp(2))
                    setOnClickListener { d.dismiss(); chooseShops(w) }
                })
                // 1.0.42: falsche Pfeile/Tiefstpreise (z.B. nach Update) neu beginnen
                if (w.history.size > 1 || w.change != null || w.perShop.values.any { it.prev != null })
                    links.addView(label("VERLAUF ZURÜCKSETZEN", 10.5f, pal.muted, true).apply {
                        letterSpacing = 0.08f
                        setPadding(0, dp(6), 0, dp(2))
                        setOnClickListener { Watch.resetHistory(this@MainActivity, w.id); d.dismiss(); showWatchList() }
                    })
                row.addView(links)
                inner.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(6) })
            }
            val sv = ScrollView(this).apply { addView(inner) }
            // 1.0.42: Hoehe nach Inhalt (Verlauf-Kurve + Shop-Zeilen), war zu niedrig
            val need = list.sumOf { w -> 70 + (if (w.history.size > 1) 58 else 0) + 24 * w.shops.size }.coerceAtLeast(60)
            box.addView(sv, lp(MATCH, minOf(dp(need) + dp(20),
                (resources.displayMetrics.heightPixels * 0.55f).toInt())))
            val status = label("", 11.5f, pal.warn)
            box.addView(status, lp(MATCH, WRAP).apply { topMargin = dp(6) })
            val rowB = hRow()
            rowB.addView(button("Schließen") { d.dismiss() }, lp(0, WRAP, 1f))
            if (list.isNotEmpty()) rowB.addView(button("JETZT PRÜFEN", true) {
                if (Watch.isRunning) { status.text = "Prüfung läuft schon ..."; return@button }
                status.text = "Starte ..."
                pool.execute {
                    val n = Watch.checkAll(applicationContext) { msg -> handler.post { status.text = msg } }
                    handler.post {
                        if (isDestroyed) return@post
                        updateBalance()
                        if (d.isShowing) { d.dismiss(); showWatchList() }
                        toast(if (n < 0) "Prüfung läuft schon" else "$n von ${list.size} geprüft")
                    }
                }
            }.apply { letterSpacing = 0.08f }, lp(0, WRAP, 1.3f).apply { leftMargin = dp(8) })
            box.addView(rowB, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }
    }

    /** 1.0.41: Shops eines beobachteten Produkts waehlen (Haken je Quelle). Keiner = bester Preis aller Shops. */
    private fun chooseShops(w: WatchItem) {
        val known = (w.perShop.keys + w.shops +
            ShopLinks.forSearch("x", "x", w.kind, wantNew = w.wantNew, wantUsed = w.wantUsed).map { it.name })
            .distinct()
        val sel = LinkedHashSet(w.shops)
        dialogBox("SHOPS FÜR ${w.name.uppercase(loc)}") { d, box ->
            box.addView(label("Haken = dieser Shop bekommt im Widget eine eigene Zeile mit Preis und Pfeil. " +
                "Kein Haken = nur der beste Preis aller Shops.", 11.5f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(4) })
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            known.forEach { s ->
                val sp = w.perShop[s]
                lateinit var tv: TextView
                fun paint() {
                    val on = s in sel
                    tv.text = (if (on) "\u2611\uFE0E  " else "\u2610\uFE0E  ") + s +
                        (if (sp != null) "   " + PriceWidget.priceText(sp.price, sp.pieces) else "   (zuletzt nichts)")
                    tv.setTextColor(if (on) pal.fg else pal.muted)
                }
                tv = label("", 13.5f, pal.fg).apply {
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    setOnClickListener { if (!sel.remove(s)) sel.add(s); paint() }
                }
                paint()
                inner.addView(tv, lp(MATCH, WRAP))
            }
            box.addView(ScrollView(this).apply { addView(inner) },
                lp(MATCH, minOf(dp(42) * known.size + dp(10), (resources.displayMetrics.heightPixels * 0.5f).toInt())))
            val row = hRow()
            row.addView(button("Abbrechen") { d.dismiss(); showWatchList() }, lp(0, WRAP, 1f))
            row.addView(button("SPEICHERN", true) {
                Watch.setShops(this, w.id, known.filter { it in sel })
                d.dismiss(); showWatchList()
            }, lp(0, WRAP, 1.3f).apply { leftMargin = dp(8) })
            box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        }
    }

    /** 1.0.41: kleine Preiskurve (Verlauf beim Beobachten), Tiefstpunkt gruen. */
    private inner class SparkView(private val v: List<Double>) : View(this@MainActivity) {
        private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE; strokeWidth = dp(1.6f).toFloat(); color = pal.acc
        }
        private val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = PriceWidget.GREEN }
        override fun onDraw(c: android.graphics.Canvas) {
            if (v.size < 2) return
            val mn = v.minOrNull() ?: return; val mx = v.maxOrNull() ?: return
            val pad = dp(3).toFloat()
            val w = width - 2 * pad; val h = height - 2 * pad
            fun x(i: Int) = pad + w * i / (v.size - 1)
            fun y(p: Double) = pad + if (mx - mn < 0.005) h / 2 else (h * (1 - (p - mn) / (mx - mn))).toFloat()
            val path = android.graphics.Path()
            v.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(i), y(p)) else path.lineTo(x(i), y(p)) }
            c.drawPath(path, line)
            val li = v.indexOf(mn)
            c.drawCircle(x(li), y(mn), dp(2.5f).toFloat(), dot)
        }
    }

    private fun confirmRemove(w: WatchItem, done: () -> Unit) {
        dialogBox("Nicht mehr beobachten?") { d, box ->
            box.addView(label(w.name, 14f, pal.fg, true), lp(MATCH, WRAP).apply { topMargin = dp(8) })
            val row = hRow()
            row.addView(button("Abbrechen") { d.dismiss() }, lp(0, WRAP, 1f))
            row.addView(button("Entfernen", true) { d.dismiss(); Watch.remove(this, w.id); done() },
                lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
            box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(14) })
        }
    }

    /** 1.0.37: Nach Antippen eines Filter-Chips gleich neu suchen (vorher musste man SUCHEN nochmal druecken),
     *  aber nur wenn schon ein Ergebnis da ist, ein Begriff im Feld steht und kein Bild auf Erkennung wartet. */
    private fun searchAgain() {
        if (searching || result == null || pendingImage != null || field.text.isBlank()) return
        startSearch()
    }

    /** 1.0.37: "Nur <Land>": Angebot aus diesem Land? Quelle zaehlt zuerst (Trovaprezzi = italienische Shops),
     *  sonst der Shopname (computeruniverse.at). Unbekannt = bleibt drin. */
    private fun isLocal(o: Offer): Boolean {
        val code = Config.COUNTRIES[prefs.country].second
        val c = ShopLinks.countryOf(o.source) ?: ShopLinks.countryOf(o.shop) ?: return true
        return c == code
    }

    // ---------- Scan (1.0.27): Text + Strichcode am Handy lesen, dann auswaehlen, was gesucht wird ----------

    private fun openScan() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(this, ScanActivity::class.java), REQ_SCAN)
        } catch (_: Exception) {
            toast("Scan lässt sich nicht öffnen")
        }
    }

    /** "Type ALPHA2 25-40 180" -> "ALPHA2 25-40 180" (Beschriftung vor dem Modell weg). */
    private fun cleanLine(s: String) =
        s.replace(Regex("^(Type|Typ|Tipo|Model|Modell|Modello)\\s*[:.]?\\s+", RegexOption.IGNORE_CASE), "")
            // 1.0.40: Amazon-Etikett "New - Shelly 1PM Ge...forderlich (2 Stück)": "New -" vorne weg,
            // abgeschnittene Woerter mit "..", "..." oder "…" weg
            .replace(Regex("^(New|Neu|Nuovo|Neuf|Used|Gebraucht|Usato)\\s*[-–:]\\s*", RegexOption.IGNORE_CASE), "")
            .split(Regex("\\s+")).filter { w -> !w.contains("..") && !w.contains('\u2026') }.joinToString(" ")
            .trim()

    private fun showScanResult(codes: List<String>, lines: List<String>) {
        val chosen = LinkedHashSet<Int>()
        dialogBox("SCAN-ERGEBNIS") { d, box ->
            box.addView(label("Tippe an, was gesucht werden soll (mehrere gehen zusammen). Gelesen am Handy, kostet nichts.",
                12f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(4) })
            val term = edit("", "Suchbegriff", InputType.TYPE_CLASS_TEXT).apply {
                background = rounded(alpha(Color.BLACK, 0x70), alpha(pal.acc, 0x90), 10f)
                setPadding(dp(10), dp(9), dp(10), dp(9))
            }
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val rows = ArrayList<TextView>()
            fun paintRow(tv: TextView, on: Boolean) {
                tv.setTextColor(if (on) pal.fg else pal.muted)
                tv.background = rounded(alpha(pal.acc, if (on) 0x40 else 0x08), alpha(pal.acc, if (on) 0xD0 else 0x50), 8f)
            }
            fun refreshTerm() {
                term.setText(chosen.map { cleanLine(lines[it]) }.joinToString(" "))
                term.setSelection(term.text.length)
            }
            if (codes.isNotEmpty()) {
                inner.addView(caption("CODE"), lp(MATCH, WRAP).apply { topMargin = dp(8) })
                codes.forEach { c ->
                    val tag = c.substringBefore("|")
                    val v = c.substringAfter("|")
                    val url = v.startsWith("http://") || v.startsWith("https://")
                    inner.addView(label("$tag  $v" + if (url) "   (öffnen)" else "   (suchen)", 13.5f, pal.warn, true).apply {
                        maxLines = 2
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        background = rounded(alpha(pal.warn, 0x20), alpha(pal.warn, 0xA0), 8f)
                        setOnClickListener {
                            if (url) { d.dismiss(); openUrl(v) }
                            else { chosen.clear(); rows.forEach { r -> paintRow(r, false) }; term.setText(v); term.setSelection(v.length) }
                        }
                    }, lp(MATCH, WRAP).apply { topMargin = dp(5) })
                }
            }
            if (lines.isNotEmpty()) {
                inner.addView(caption("TEXT AUF DEM BILD"), lp(MATCH, WRAP).apply { topMargin = dp(10) })
                lines.forEachIndexed { i, t ->
                    val tv = label(t, 13.5f, pal.muted).apply {
                        maxLines = 2
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                    }
                    paintRow(tv, false)
                    tv.setOnClickListener {
                        if (!chosen.remove(i)) chosen.add(i)
                        paintRow(tv, i in chosen)
                        refreshTerm()
                    }
                    rows.add(tv)
                    inner.addView(tv, lp(MATCH, WRAP).apply { topMargin = dp(5) })
                }
            }
            val sv = ScrollView(this).apply { addView(inner) }
            val n = codes.size + lines.size
            box.addView(sv, lp(MATCH, minOf(dp(46) * n + dp(40), (resources.displayMetrics.heightPixels * 0.45f).toInt())))
            box.addView(caption("SUCHEN NACH"), lp(MATCH, WRAP).apply { topMargin = dp(10) })
            box.addView(term, lp(MATCH, WRAP).apply { topMargin = dp(4) })
            box.addView(button("DAS SUCHEN", true) {
                val q = term.text.toString().trim()
                if (q.isBlank()) { toast("Bitte eine Zeile antippen oder einen Begriff eingeben"); return@button }
                d.dismiss()
                clearImage()
                field.setText(q)
                startSearch()
            }.apply { background = knob(pal.acc, true, 22f); letterSpacing = 0.1f }, lp(MATCH, WRAP).apply { topMargin = dp(12) })
            val r2 = hRow()
            r2.addView(button("Mit KI erkennen") { d.dismiss(); takePhoto() }, lp(0, WRAP, 1f))
            r2.addView(button("Neu scannen") { d.dismiss(); openScan() }, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
            box.addView(r2, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    private fun updateBalance() {
        if (!::balanceLine.isInitialized) return
        val b = prefs.balance
        val last = prefs.log().firstOrNull()
        val sb = StringBuilder("Guthaben ca. ${dollar(b)}  ·  ${prefs.searchCount} Suchen")
        if (last != null) sb.append("  ·  letzte ${dollar3(last.cost)}")
        balanceLine.text = sb.toString()
        balanceLine.setTextColor(if (b < Config.LOW_BALANCE) pal.warn else pal.muted)
    }

    // ---------- Teilen aus anderen Apps ----------

    private fun handleShare(i: Intent?) {
        // 1.0.40: aus dem Widget "Beobachtet" (Kopf = Liste, Zeile = Ergebnis dieses Produkts)
        // 1.0.41: X im Widget -> nachfragen
        i?.getStringExtra(PriceWidget.EXTRA_REMOVE)?.let { id ->
            i.removeExtra(PriceWidget.EXTRA_REMOVE)
            Watch.load(this).firstOrNull { it.id == id }?.let { w -> confirmRemove(w) { PriceWidget.renderAll(this) } }
            return
        }
        i?.getStringExtra(PriceWidget.EXTRA_WATCH)?.let { id ->
            i.removeExtra(PriceWidget.EXTRA_WATCH)
            val w = Watch.load(this).firstOrNull { it.id == id }
            if (w != null) showWatched(w) else showWatchList()
            return
        }
        if (i == null || i.action != Intent.ACTION_SEND) return
        // Nur einmal verarbeiten (nicht nach Drehen nochmal)
        i.action = Intent.ACTION_MAIN
        val text = i.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val subject = i.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val all = listOf(subject, text).filter { it.isNotBlank() }.distinct().joinToString("\n")
        val isImage = i.type?.startsWith("image/") == true
        if (isImage) {
            val uri: Uri? = streamUri(i)
            if (uri == null || !takeImage(uri)) return
            field.setText(all)
            startSearch()
            return
        }
        if (all.isBlank()) return
        field.setText(all)
        startSearch()
    }

    // ---------- Bild (Screenshot / Foto) ----------

    @Suppress("DEPRECATION")
    private fun streamUri(i: Intent): Uri? =
        if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)

    private fun buildImageRow() {
        if (!::imageRow.isInitialized) return
        imageRow.removeAllViews()
        val thumb = pendingThumb
        // Ohne Bild bleibt die Reihe leer (Foto/Bild-Knoepfe sitzen jetzt in der Chip-Reihe)
        if (pendingImage == null || thumb == null) return
        imageRow.addView(ImageView(this).apply {
            setImageBitmap(thumb)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(pal.card, pal.acc, 6f)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }, lp(dp(44), dp(44)))
        imageRow.addView(label("Bild wird mitgeschickt - Claude erkennt das Produkt. Text dazu ist freiwillig.",
            11.5f, pal.fg), lp(0, WRAP, 1f).apply { leftMargin = dp(10) })
        imageRow.addView(chip("Entfernen", false) { clearImage() }, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
    }

    private fun pickImage() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent.createChooser(i, "Bild wählen"), REQ_IMAGE)
        } catch (_: Exception) {
            toast("Keine App zum Bild-Auswählen gefunden")
        }
    }

    /** Kamera-App oeffnen, Foto landet in cache/fotos/foto.jpg (keine Kamera-Berechtigung noetig). */
    private fun takePhoto() {
        try {
            val dir = java.io.File(cacheDir, "fotos").apply { mkdirs() }
            val file = java.io.File(dir, "foto.jpg")
            if (file.exists()) file.delete()
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "de.ossi.preissuche.fotos", file)
            photoUri = uri
            val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_PHOTO)
        } catch (_: Exception) {
            toast("Kamera lässt sich nicht öffnen")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_SCAN) {
            val codes = data?.getStringArrayListExtra("codes").orEmpty()
            val lines = data?.getStringArrayListExtra("lines").orEmpty()
            // 1.0.33: im Standbild gewaehlt -> gleich suchen (QR mit Link: Seite oeffnen)
            if (data?.getBooleanExtra("pick", false) == true) {
                val vals = codes.map { it.substringAfter("|") }
                val url = vals.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
                if (url != null && lines.isEmpty() && vals.size == 1) { openUrl(url); return }
                val q = (vals.filter { !it.startsWith("http") } + lines.map { cleanLine(it) })
                    .filter { it.isNotBlank() }.joinToString(" ")
                if (q.isNotBlank()) { field.setText(q); field.setSelection(q.length); startSearch() }
                return
            }
            if (codes.isNotEmpty() || lines.isNotEmpty()) showScanResult(codes, lines)
            return
        }
        if (requestCode == REQ_IMAGE) {
            val uri = data?.data ?: return
            if (takeImage(uri)) toast("Bild übernommen - jetzt SUCHEN")
        } else if (requestCode == REQ_PHOTO) {
            val uri = photoUri ?: return
            if (takeImage(uri)) toast("Foto übernommen - jetzt SUCHEN")
        }
    }

    private fun clearAll() {
        if (searching) return
        field.setText("")
        clearImage()
        result = null
        error = null
        prefs.lastQuery = ""
        prefs.lastResult = ""
        showResult()
        field.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(field, 0)
    }

    private fun clearImage() {
        pendingImage = null
        pendingThumb = null
        buildImageRow()
    }

    /** Bild laden, auf hoechstens IMAGE_MAX_PX verkleinern, als JPEG merken. */
    private fun takeImage(uri: Uri): Boolean {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= IMAGE_MAX_PX) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: throw IllegalStateException("kein Bild")
            val big = maxOf(raw.width, raw.height)
            val bmp = if (big > IMAGE_MAX_PX) {
                val f = IMAGE_MAX_PX.toFloat() / big
                Bitmap.createScaledBitmap(raw, (raw.width * f).toInt(), (raw.height * f).toInt(), true)
            } else raw
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            pendingImage = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            val tf = 160f / maxOf(bmp.width, bmp.height)
            pendingThumb = Bitmap.createScaledBitmap(bmp, maxOf(1, (bmp.width * tf).toInt()),
                maxOf(1, (bmp.height * tf).toInt()), true)
            buildImageRow()
            true
        } catch (e: Exception) {
            toast("Bild lässt sich nicht lesen")
            false
        }
    }

    // ---------- Suche ----------

    private fun startSearch() {
        if (searching) return
        // 1.0.33: Anfuehrungszeichen am Anfang/Ende weg (z.B. „Atmos PICO plus 25/1-6)
        val q = field.text.toString().trim().trim('"', '\'', '\u201E', '\u201C', '\u201D', '\u201A', '\u2018', '\u2019',
            '\u00AB', '\u00BB').trim()
        if (q != field.text.toString()) { field.setText(q); field.setSelection(q.length) }
        val img = pendingImage
        if (q.isBlank() && img == null) {
            toast("Bitte ein Produkt eingeben oder ein Bild wählen")
            return
        }
        val key = prefs.apiKey
        if (key.isBlank()) {
            dialogBox("API-Schlüssel fehlt") { d, box ->
                box.addView(label("Bitte zuerst in den Einstellungen den API-Schlüssel aus der Claude Console eintragen.",
                    14f, pal.fg), lp(MATCH, WRAP).apply { topMargin = dp(8) })
                box.addView(button("Zu den Einstellungen", true) {
                    d.dismiss()
                    startActivity(Intent(this, SettingsActivity::class.java))
                }, lp(MATCH, WRAP).apply { topMargin = dp(12) })
            }
            return
        }
        hideKeyboard()
        if (img != null) recognizeFirst(img, q, key)
        else runSearch(SearchTerms(q), null, q, false)
    }

    /** Schritt 1 bei Bildern: Sonnet erkennt das Produkt, dann fragt die App nach (erst danach die teure Suche). */
    private fun recognizeFirst(img: String, q: String, key: String) {
        searching = true
        error = null
        setBusy(true, "CLAUDE SCHAUT SICH DAS BILD AN ...", "ca. 5 s")
        val app = Prefs(applicationContext)
        pool.execute {
            var rec: Recognition? = null
            var err: String? = null
            val usage: Usage = try {
                val r = PriceSearch.recognize(img, q, key)
                rec = r
                r.usage
            } catch (e: SearchException) {
                err = e.message
                e.usage
            } catch (e: Exception) {
                err = "Fehler: ${e.javaClass.simpleName}"
                Usage()
            }
            app.addCost(LogEntry(System.currentTimeMillis(), "[Bild erkennen] " + (rec?.name ?: q),
                Config.RECOGNIZE_MODEL.id, usage.inTokens, usage.outTokens, 0, usage.cost, rec != null))
            handler.post {
                searching = false
                if (isDestroyed) return@post
                setBusy(false)
                updateBalance()
                val r = rec
                if (r == null) {
                    error = err
                    showResult()
                } else confirmRecognition(r)
            }
        }
    }

    /** "Ist das richtig?" - Name aendern oder Vorschlag antippen, dann suchen. */
    private fun confirmRecognition(r: Recognition) {
        showResult()
        dialogBox("Ist das richtig?") { d, box ->
            box.addView(label(if (r.sure) "Claude hat auf dem Bild erkannt:" else "Claude ist nicht sicher. Bitte prüfen oder ändern:",
                13f, if (r.sure) pal.muted else pal.warn), lp(MATCH, WRAP).apply { topMargin = dp(8) })
            val nameField = edit(r.name, "Produkt", InputType.TYPE_CLASS_TEXT).apply { isSingleLine = false; maxLines = 3 }
            box.addView(nameField, lp(MATCH, WRAP).apply { topMargin = dp(6) })
            val details = listOf(
                if (r.brand.isNotBlank()) "Marke: ${r.brand}" else "",
                if (r.model.isNotBlank()) "Modell: ${r.model}" else "",
                if (r.typeIt.isNotBlank()) "Italienisch: ${r.typeIt}" else "",
                r.imagePrice?.let { "Preis auf dem Bild: ${euro(it)}" } ?: "",
            ).filter { it.isNotBlank() }
            if (details.isNotEmpty()) box.addView(label(details.joinToString("\n"), 12f, pal.muted),
                lp(MATCH, WRAP).apply { topMargin = dp(6) })
            if (r.alternatives.isNotEmpty()) {
                box.addView(label("Oder ist es:", 12f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(10) })
                r.alternatives.forEach { a ->
                    box.addView(chip(a, false) { nameField.setText(a) }.apply { gravity = Gravity.START },
                        lp(MATCH, WRAP).apply { topMargin = dp(5) })
                }
            }
            val row = hRow()
            row.addView(button("Abbrechen") { d.dismiss() }, lp(0, WRAP, 1f))
            row.addView(button("Ja, suchen", true) {
                val name = nameField.text.toString().trim()
                if (name.isBlank()) return@button
                d.dismiss()
                field.setText(name)
                // Unveraendert: Begriffe aus der Erkennung (Marke + Modell bzw. Produktart je Sprache)
                val same = name == r.name
                val bm = listOf(r.brand, r.model).filter { it.isNotBlank() }.joinToString(" ")
                // Geaendert oder Alternative gewaehlt: leere Begriffe -> runSearch macht kurze Begriffe daraus
                val terms = if (same) SearchTerms(name,
                    if (r.brand.isNotBlank() && r.model.isNotBlank()) bm else r.typeIt.ifBlank { name },
                    if (r.brand.isNotBlank() && r.model.isNotBlank()) bm else r.typeDe.ifBlank { name },
                    if (r.features.isNotBlank()) "Merkmale: ${r.features}" else "", r.kind)
                else SearchTerms(name, extra = if (r.features.isNotBlank()) "Merkmale: ${r.features}" else "", kind = r.kind)
                clearImage()
                runSearch(terms, r.imagePrice, "[Bild] $name", true)
            }, lp(0, WRAP, 1.3f).apply { leftMargin = dp(8) })
            box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(14) })
        }
    }

    /** Schritt 2: die eigentliche Preissuche. Vorgabe: Handy laedt die Shop-Seiten, Claude (Haiku) liest die Preise. */
    private fun runSearch(terms: SearchTerms, imagePrice: Double?, logQuery: String, fromImage: Boolean) {
        prefs.lastQuery = terms.main
        sourceFilter = null
        hintOpen = false
        val key = prefs.apiKey
        val c = Config.COUNTRIES[prefs.country]
        val opt = SearchOptions(key, Config.MODELS[prefs.model], c.first, c.second, prefs.maxSearches,
            prefs.wantNew, prefs.wantUsed, prefs.onlyLocalShops, prefs.newTools)
        searching = true
        error = null
        val app = Prefs(applicationContext)
        if (prefs.searchMode == 0 && terms.itTerm.isBlank() && terms.deTerm.isBlank()) {
            // Getippter Text: erst kurze Suchbegriffe (deutsch + italienisch) machen lassen
            setBusy(true, "MACHE SUCHBEGRIFFE ...", "ca. 2 s")
            pool.execute {
                val (t, u) = PriceSearch.shortTerms(terms.main, key)
                if (u.cost > 0) app.addCost(LogEntry(System.currentTimeMillis(), "[Begriffe] ${t.termDe} / ${t.termIt} · ${ShopLinks.kindName(terms.kind.ifBlank { t.kind })}",
                    Config.MODELS[0].id, u.inTokens, u.outTokens, 0, u.cost, true, u.debug.toString().trim()))
                handler.post {
                    searching = false
                    if (isDestroyed) return@post
                    updateBalance()
                                        // Art aus der Bilderkennung hat Vorrang (die hat das ganze Bild gesehen)
                    runSearch(SearchTerms(t.main, t.termIt, t.termDe, terms.extra, terms.kind.ifBlank { t.kind }),
                        imagePrice, logQuery, fromImage)
                }
            }
            return
        }
        if (prefs.searchMode == 0) {
            lastKind = terms.kind
            setBusy(true, "LADE SHOP-SEITEN AM HANDY ...", "ca. 20 s")
            val t0 = System.currentTimeMillis()
            val f = PageFetcher(this)
            fetcher = f
            f.fetchAll(ShopLinks.forSearch(terms.termIt, terms.termDe, terms.kind,
                wantNew = opt.wantNew, wantUsed = opt.wantUsed,
                onlyCountry = if (opt.onlyLocal) opt.countryCode else null)) { pages ->
                fetcher = null
                if (isDestroyed) {
                    searching = false
                    return@fetchAll
                }
                val n = pages.count { it.full }
                setBusy(true, "CLAUDE LIEST $n SEITEN ...", "ca. 10 s")
                work(app, logQuery, "Handy+" + opt.model.id) { PriceSearch.extract(terms, pages, imagePrice, opt, t0) }
            }
        } else {
            setBusy(true)
            work(app, logQuery, opt.model.id) { PriceSearch.run(terms, imagePrice, opt) { app.newTools = false } }
        }
    }

    /** Im Hintergrund suchen, Kosten immer ins Protokoll, Ergebnis anzeigen. */
    private fun work(app: Prefs, logQuery: String, modelLabel: String, block: () -> SearchResult) {
        pool.execute {
            var res: SearchResult? = null
            var err: String? = null
            val usage: Usage = try {
                val r = block()
                res = r
                r.usage
            } catch (e: SearchException) {
                err = e.message
                e.usage
            } catch (e: Exception) {
                err = "Fehler: ${e.javaClass.simpleName}"
                Usage()
            }
            // Kosten immer zaehlen, auch bei Fehler (Claude hat dann trotzdem gearbeitet)
            val info = usage.debug.toString() + (err?.let { "\nFehler: $it" } ?: "")
            app.addCost(LogEntry(System.currentTimeMillis(), logQuery, modelLabel, usage.inTokens, usage.outTokens,
                usage.webSearches, usage.cost, res != null, info.trim()))
            res?.let { app.lastResult = it.toJson() }
            handler.post {
                searching = false
                if (isDestroyed) return@post
                if (res != null) result = res
                error = err
                setBusy(false)
                updateBalance()
                showResult()
                res?.let { loadRatings(app, it); loadPacks(app, it) }
            }
        }
    }

    /**
     * Haendlerbewertung der billigsten eBay-Angebote von der Angebotsseite holen (stehen nicht in der Trefferliste).
     * Laeuft nach der Anzeige im Hintergrund (Handy-WebView, kostet keine Tokens), dann wird die Liste aufgefrischt.
     */
    private fun loadRatings(app: Prefs, r: SearchResult) {
        val ebay = r.offers.filter { it.source.startsWith("ebay", true) }
        val cands = ebay.filter { it.url.contains("/itm/") }.sortedBy { it.total }.take(Config.RATING_PAGES)
        if (cands.isEmpty()) {
            if (ebay.isNotEmpty()) app.addCost(LogEntry(System.currentTimeMillis(), "[Bewertungen] keine eBay-Angebotslinks",
                "Handy", 0, 0, 0, 0.0, false, ebay.joinToString("\n") { "| " + euro(it.total) + ": " + it.url.take(90) }))
            return
        }
        val f = PageFetcher(this)
        f.fetchAll(cands.mapIndexed { i, o -> ShopLinks.Link("eBay-Angebot ${i + 1}", o.url) }, PageFetcher.SELLER_JS) { pages ->
            if (isDestroyed) return@fetchAll
            val info = StringBuilder()
            pages.forEachIndexed { i, p ->
                val rt = Ratings.parse(p.text)
                if (rt != null) cands[i].rating = rt.text
                info.append("| ").append(euro(cands[i].total)).append(": ").append(p.text.length).append(" Zeichen, ")
                    .append(rt?.text ?: ("nichts gefunden" + if (p.error.isNotBlank()) " (${p.error})" else ""))
                    .append("\n")
            }
            val found = cands.count { it.rating.isNotBlank() }
            app.addCost(LogEntry(System.currentTimeMillis(), "[Bewertungen] $found von ${cands.size} gefunden",
                "Handy", 0, 0, 0, 0.0, found > 0, info.toString().trim()))
            if (found > 0) {
                app.lastResult = r.toJson()
                if (result === r && !searching) showResult()
            }
        }
    }

    /**
     * 1.0.41 Packungen + Mengenrabatt: Produktseiten der billigsten Amazon-/eBay-Angebote im WebView laden (PACK_JS),
     * Haiku liest andere Packungsgroessen/Mengenrabatte, billigere je Stueck kommen als eigene Angebote dazu.
     */
    private fun loadPacks(app: Prefs, r: SearchResult) {
        val key = app.apiKey
        if (key.isBlank()) return
        val cands = r.offers.filter { o -> Offer.isMarket(o.source) && Regex("/dp/|/gp/product/|/itm/").containsMatchIn(o.url) }
            .sortedBy { it.perPiece }.take(Config.PACK_PAGES)
        if (cands.isEmpty()) return
        val f = PageFetcher(this)
        f.fetchAll(cands.mapIndexed { i, o -> ShopLinks.Link("${o.source} Produkt ${i + 1}", o.url) }, PageFetcher.PACK_JS) { pages ->
            if (isDestroyed) return@fetchAll
            pool.execute {
                val (found, u) = PriceSearch.packs(r.product, cands, pages, key)
                val info = pages.joinToString("\n") { p -> "| ${p.name}: ${p.text.length} Zeichen" } + "\n" + u.debug.toString()
                app.addCost(LogEntry(System.currentTimeMillis(), "[Packungen] ${r.product}", Config.MODELS[0].id,
                    u.inTokens, u.outTokens, 0, u.cost, true, info.trim()))
                handler.post {
                    if (isDestroyed) return@post
                    updateBalance()
                    if (found.isEmpty()) return@post
                    val nr = SearchResult(r.product, (r.offers + found).sortedWith(compareBy<Offer>({ it.shipping == null }, { it.perPiece })),
                        r.hint, r.usage, r.seconds, r.imagePrice, r.termIt, r.termDe, r.sources)
                    app.lastResult = nr.toJson()
                    if (result === r && !searching) { result = nr; showResult(); toast("${found.size} günstigere Packung(en) gefunden") }
                }
            }
        }
    }

    /** "Selbst schauen": die echten Suchseiten direkt im Browser oeffnen (kostet nichts). */
    private fun lookYourself(tIt: String, tDe: String) {
        dialogBox("Selbst schauen") { d, box ->
            box.addView(label("Öffnet die Suche direkt im Shop:\n$tIt" + (if (tDe != tIt) "\n$tDe" else ""), 12f, pal.muted),
                lp(MATCH, WRAP).apply { topMargin = dp(6) })
            ShopLinks.forSearch(tIt, tDe, "alle", auto = false).forEach { l ->
                box.addView(button(l.name) { d.dismiss(); openUrl(l.url) }, lp(MATCH, WRAP).apply { topMargin = dp(6) })
            }
        }
    }

    private fun openUrl(u: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        } catch (_: Exception) {
            toast("Link lässt sich nicht öffnen")
        }
    }

    private fun setBusy(busy: Boolean, title: String = "CLAUDE SUCHT IM NETZ ...", time: String = "20-90 s") {
        progress.visibility = if (busy) View.VISIBLE else View.INVISIBLE
        searchBtn.alpha = if (busy) 0.5f else 1f
        if (busy) {
            infoLeft.text = title
            infoRight.text = time
            results.removeAllViews()
            results.addView(label("Preisvergleiche und Shops werden durchsucht. Das dauert etwas, " +
                "du kannst die App solange offen lassen.", 13f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(14) })
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
    }

    // ---------- Ergebnis ----------

    /** Gewaehlter Reiter im Ergebnis: null = Alle, sonst Name der Quelle. */
    private var sourceFilter: String? = null
    private var hintOpen = false

    private fun showResult() {
        if (searching) return
        results.removeAllViews()
        val r = result
        error?.let {
            results.addView(label(it, 14f, pal.warn, true), lp(MATCH, WRAP).apply { topMargin = dp(14) })
        }
        if (r == null) {
            infoLeft.text = ""
            infoRight.text = ""
            if (error == null) results.addView(label("Produkt eingeben und auf SUCHEN tippen - oder in einer Shop-App " +
                "auf Teilen > Preis-Suche.", 13f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(14) })
            return
        }
        // 1.0.37: "Nur <Land>" blendet Angebote aus anderen Laendern aus (auch in einer aelteren Liste)
        val local = prefs.onlyLocalShops
        val offers = if (local) r.offers.filter { isLocal(it) } else r.offers
        val hidden = r.offers.size - offers.size
        // Kompakt (1.0.19): eine graue Zeile statt "GESUCHT"-Kasten
        infoLeft.text = (if (r.product.isNotBlank()) r.product + " · " else "") + "${offers.size} Angebote" + (if (hidden > 0) " ($hidden ausgeblendet)" else "")
        infoRight.text = "${r.seconds} s · ${dollar3(r.usage.cost)}"
        r.imagePrice?.let {
            results.addView(label("Preis auf deinem Bild: ${euro(it)} (nur zum Vergleich)", 11f, pal.muted),
                lp(MATCH, WRAP).apply { topMargin = dp(2) })
        }

        if (offers.isEmpty()) {
            results.addView(label("Keine passenden Angebote gefunden. Versuch es genauer (Marke + Modell) " +
                "oder schau selbst nach.", 14f, pal.warn), lp(MATCH, WRAP).apply { topMargin = dp(10) })
        } else {
            // Reiter: Alle | je Quelle (mit Anzahl). Quellen ohne Angebot grau mit 0, nicht geladene grau mit X
            // (1.0.19: Quellen-Reihe und Reiter-Reihe zusammengelegt)
            val groups = offers.groupBy { it.source.ifBlank { it.shop } }
            if (sourceFilter?.let { !groups.containsKey(it) } == true) sourceFilter = null
            val tabs = hRow()
            tabs.addView(chip("Alle ${offers.size}", sourceFilter == null) { sourceFilter = null; showResult() })
            groups.entries.sortedBy { it.value.minOf { o -> o.total } }.forEach { (src, list) ->
                tabs.addView(chip("$src ${list.size}", sourceFilter == src) { sourceFilter = src; showResult() },
                    lp(WRAP, WRAP).apply { leftMargin = dp(6) })
            }
            r.sources.filter { (name, _) -> groups.keys.none { it.equals(name, true) } &&
                (!local || ShopLinks.countryOf(name).let { c -> c == null || c == Config.COUNTRIES[prefs.country].second }) }.forEach { (name, ok) ->
                tabs.addView(label(name + if (ok) " 0" else " \u2715", 11.5f, alpha(pal.muted, 0x90)).apply {
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = rounded(0, alpha(pal.muted, 0x50), 14f)
                }, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
            }
            results.addView(hScroll(tabs), lp(MATCH, WRAP).apply { topMargin = dp(6) })
            val sf = sourceFilter
            // 1.0.40: unterschiedliche Stueckzahlen -> alles je Stueck vergleichen
            val perPieceMode = offers.map { it.pieces.coerceAtLeast(1) }.distinct().size > 1
            val shown = if (sf == null) offers else groups[sf].orEmpty().ifEmpty { offers }
            // Bester Preis = guenstigstes genau passendes Angebot mit bekanntem Versand, nicht "Shop pruefen"
            val exactKnown = shown.firstOrNull { !it.doubtful && it.shipping != null && !it.similar }
            // 1.0.21: genau passendes Angebot ohne bekannten Versand gewinnt, wenn es auch mit geschaetztem Versand
            // (Config.SHIPPING_GUESS) noch billiger ist als das beste mit bekanntem Versand
            val exactUnknown = shown.filter { !it.doubtful && it.shipping == null && !it.similar }
                .minByOrNull { it.price / it.pieces.coerceAtLeast(1) }
            val bestOffer = when {
                exactKnown != null && exactUnknown != null &&
                    (exactUnknown.price + Config.SHIPPING_GUESS) / exactUnknown.pieces.coerceAtLeast(1) <
                        exactKnown.perPiece -> exactUnknown
                exactKnown != null -> exactKnown
                exactUnknown != null -> exactUnknown
                else -> shown.firstOrNull { !it.doubtful && it.shipping != null }
                    ?: shown.firstOrNull { !it.doubtful } ?: shown.first()
            }
            // 1.0.21: Warnung, wenn andere (aehnliche / Versand unklar) Angebote deutlich billiger sind
            val cheapest = shown.filter { it !== bestOffer && !it.doubtful }.minByOrNull { it.perPiece }
            // 1.0.40: je Stueck vergleichen (Packungen mit 1/2/4 Stueck)
            val warnCheaper = cheapest?.takeIf {
                it.perPiece < bestOffer.perPiece * (1 - Config.EXPENSIVE_PCT / 100.0) &&
                    (bestOffer.perPiece - it.perPiece) * bestOffer.pieces.coerceAtLeast(1) >= Config.EXPENSIVE_MIN_EUR
            }
            results.addView(bestCard(bestOffer, warnCheaper, perPieceMode), lp(MATCH, WRAP).apply { topMargin = dp(8) })
            val rest = shown.filter { it !== bestOffer }
            if (rest.isNotEmpty()) {
                results.addView(caption(if (sf == null) "WEITERE ANGEBOTE" else "WEITERE BEI ${sf.uppercase(loc)}").apply {
                    setPadding(0, dp(10), 0, dp(2))
                })
                val best = bestOffer.perPiece
                var lineDone = false
                rest.forEachIndexed { i, o ->
                    // Trennzeile vor den Angeboten ohne bekannten Versand (die stehen absichtlich unten)
                    if (!lineDone && o.shipping == null && i > 0) {
                        lineDone = true
                        results.addView(unknownShippingLine(), lp(MATCH, WRAP).apply { topMargin = dp(10) })
                    }
                    results.addView(offerRow(o, o.perPiece - best, perPieceMode), lp(MATCH, WRAP))
                }
            }
        }

        // Hinweis von Claude: zugeklappt
        if (r.hint.isNotBlank()) {
            val h = label((if (hintOpen) "\u25BE Hinweis von Claude\n" + r.hint else "\u25B8 Hinweis von Claude anzeigen"),
                12f, pal.muted).apply {
                isClickable = true
                setPadding(0, dp(6), 0, dp(6))
                setOnClickListener { hintOpen = !hintOpen; showResult() }
            }
            results.addView(h, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }
        val tIt = r.termIt.ifBlank { r.product }
        val tDe = r.termDe.ifBlank { r.product }
        // 1.0.40: Produkt auf die Liste "Beobachtet" setzen (Pruefung im Hintergrund, Pfeile billiger/teurer)
        // 1.0.42: Reiter gewaehlt -> genau diesen Shop beobachten
        val sfx = sourceFilter
        if (sfx != null && r.offers.isNotEmpty()) {
            val wi = Watch.load(this).firstOrNull { it.name.equals(r.product, true) }
            val has = wi != null && sfx in wi.shops
            results.addView(button(if (has) "${sfx.uppercase(loc)} WIRD BEOBACHTET - LISTE" else "${sfx.uppercase(loc)} BEOBACHTEN", !has) {
                if (has) showWatchList()
                else {
                    Watch.addShop(this, r.product, tIt, tDe, lastKind, r, sfx)
                    toast("$sfx wird beobachtet")
                    showResult()
                }
            }.apply { letterSpacing = 0.05f }, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        } else if (r.offers.isNotEmpty()) {
            val watched = Watch.load(this).any { it.name.equals(r.product, true) }
            results.addView(button(if (watched) "BEOBACHTET - LISTE ZEIGEN" else "BEOBACHTEN (Preis im Auge behalten)", !watched) {
                if (watched) showWatchList()
                else {
                    Watch.add(this, r.product, tIt, tDe, lastKind, r)
                    toast("Wird beobachtet - geprüft alle ${Watch.intervalName(Watch.interval(this))}")
                    showResult()
                }
            }.apply { letterSpacing = 0.05f }, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        }
        results.addView(button("SELBST SCHAUEN (Trovaprezzi, Amazon, eBay ...)") { lookYourself(tIt, tDe) }.apply {
            letterSpacing = 0.05f
        }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
    }

    private fun hScroll(v: View): android.widget.HorizontalScrollView =
        android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(v)
        }

    private fun meta(o: Offer): String {
        val parts = ArrayList<String>()
        // 1.0.40: Packung -> Stueckzahl und Preis je Stueck vorne
        if (o.pieces > 1) parts.add("${o.pieces} Stück = ${euro(o.perPiece)} je Stück")
        when {
            o.shipping == null -> parts.add("Versand unbekannt")
            o.shipping == 0.0 -> parts.add("Versand gratis")
            else -> parts.add("${euro(o.price)} + ${euro(o.shipping ?: 0.0)} Versand")
        }
        if (o.delivery.isNotBlank()) parts.add(o.delivery)
        if (o.rating.isNotBlank()) parts.add(o.rating)
        else if (o.seller.isNotBlank()) parts.add("Verkäufer " + o.seller)
        if (o.condition.isNotBlank() && !o.condition.equals("neu", true)) parts.add(o.condition)
        return parts.joinToString(" · ")
    }

    private fun shopName(o: Offer): String =
        if (o.source.isNotBlank() && !o.source.equals(o.shop, true) && !o.source.contains("direkt", true))
            "${o.source} · ${o.shop}" else o.shop

    private fun priceText(v: Double, size: Float, color: Int): TextView =
        label(euro(v), size, color, true).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
        }

    private fun bestCard(o: Offer, cheaper: Offer? = null, perPiece: Boolean = false): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(10))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(alpha(pal.acc, 0x48), alpha(pal.card, 0xE0))).apply {
                cornerRadius = dp(14).toFloat()
                setStroke(maxOf(1, dp(1.3f)), pal.acc)
            }
            elevation = dp(6).toFloat()
        }
        card.addView(label(if (o.shipping == null) "GÜNSTIGSTER PREIS · VERSAND UNBEKANNT" else "BESTER GESAMTPREIS",
            10f, if (o.shipping == null) pal.warn else pal.acc).apply { letterSpacing = 0.2f })
        val row = hRow()
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(label(shopName(o), 15f, pal.fg, true).apply { maxLines = 2 })
        if (o.doubtful) left.addView(checkTag(), lp(WRAP, WRAP).apply { topMargin = dp(3) })
        if (o.similar) left.addView(similarTag(), lp(WRAP, WRAP).apply { topMargin = dp(3) })
        left.addView(label(meta(o), 11.5f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(3) })
        if (noteOf(o).isNotBlank()) left.addView(label(noteOf(o), 11f, pal.warn), lp(MATCH, WRAP).apply { topMargin = dp(2) })
        row.addView(left, lp(0, WRAP, 1f))
        row.addView(glow(priceText(o.total, 22f, pal.acc), 10f, 0xD0), lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        card.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(3) })
        if (cheaper != null) {
            val why = when {
                cheaper.similar && cheaper.shipping == null -> "ähnlich, Versand unklar"
                cheaper.similar -> "ähnlich"
                cheaper.shipping == null -> "Versand unklar"
                else -> shopName(cheaper)
            }
            val ab = if (perPiece) euro(cheaper.perPiece) + " je Stück" else euro(cheaper.total)
            card.addView(label("TEUER: andere Angebote ab $ab ($why) - unten prüfen",
                11.5f, pal.warn, true), lp(MATCH, WRAP).apply { topMargin = dp(5) })
        }
        card.addView(button("IM SHOP ÖFFNEN", true) { open(o) }.apply {
            letterSpacing = 0.12f
            background = knob(pal.acc, true, 20f)
        }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        card.setOnLongClickListener { copy(o.url, "Link"); true }
        return card
    }

    private fun offerRow(o: Offer, diff: Double, perPiece: Boolean = false): View {
        val row = hRow().apply {
            setPadding(dp(4), dp(6), dp(4), dp(6))
            // Kompakt (1.0.19): kein Kasten, nur ein Trennstrich unten
            background = ripple(rounded(Color.TRANSPARENT, Color.TRANSPARENT, 6f))
            isClickable = true
            setOnClickListener { open(o) }
            setOnLongClickListener { copy(o.url, "Link"); true }
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(label(shopName(o), 12.5f, pal.fg, true).apply { maxLines = 2 })
        // Schilder nebeneinander statt untereinander
        if (o.doubtful || o.similar) {
            val tags = hRow()
            if (o.doubtful) tags.addView(checkTag(), lp(WRAP, WRAP).apply { rightMargin = dp(4) })
            if (o.similar) tags.addView(similarTag())
            left.addView(tags, lp(WRAP, WRAP).apply { topMargin = dp(1) })
        }
        left.addView(label(meta(o), 10f, pal.muted).apply { maxLines = 2 }, lp(MATCH, WRAP).apply { topMargin = dp(1) })
        if (noteOf(o).isNotBlank()) left.addView(label(noteOf(o), 10f, pal.warn).apply { maxLines = 2 },
            lp(MATCH, WRAP).apply { topMargin = dp(1) })
        row.addView(left, lp(0, WRAP, 1f))
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(priceText(o.total, 14f, pal.fg).apply { gravity = Gravity.END })
        val je = if (perPiece) " je Stk" else ""
        if (diff > 0.004) right.addView(label("+" + euro(diff) + je, 10f, pal.warn).apply { gravity = Gravity.END })
        else if (diff < -0.004) right.addView(label("-" + euro(-diff) + je, 10f, pal.muted).apply { gravity = Gravity.END })
        row.addView(right, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(row, lp(MATCH, WRAP))
        wrap.addView(View(this).apply { setBackgroundColor(alpha(pal.acc, 0x30)) }, lp(MATCH, maxOf(1, dp(1))))
        return wrap
    }

    /** Trennzeile: ab hier ist der Versand nach Italien nicht bekannt. */
    private fun unknownShippingLine(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(View(this).apply { setBackgroundColor(alpha(pal.warn, 0x90)) }, lp(MATCH, maxOf(1, dp(1))))
        box.addView(label("VERSAND NACH ITALIEN UNKLAR – SELBST PRÜFEN", 10f, pal.warn, true).apply {
            letterSpacing = 0.12f
        }, lp(MATCH, WRAP).apply { topMargin = dp(4) })
        box.addView(label("Diese Preise sind ohne Versand. Am Ende oft teurer als die Angebote oben.", 10f, pal.muted))
        return box
    }

    /** Oranges Schild "Shop prüfen" (unbekannter Shop). */
    private fun checkTag(): TextView = label("SHOP PRÜFEN", 9.5f, pal.warn, true).apply {
        letterSpacing = 0.1f
        setPadding(dp(6), dp(1), dp(6), dp(1))
        background = rounded(alpha(pal.warn, 0x26), alpha(pal.warn, 0xC0), 6f)
    }

    /** Schild "ÄHNLICH" (nicht genau das gesuchte Produkt). */
    private fun similarTag(): TextView = label("ÄHNLICH", 9.5f, pal.acc, true).apply {
        letterSpacing = 0.1f
        setPadding(dp(6), dp(1), dp(6), dp(1))
        background = rounded(alpha(pal.acc, 0x20), alpha(pal.acc, 0xA0), 6f)
    }

    private fun open(o: Offer) {
        val u = o.url.trim()
        if (!u.startsWith("http")) {
            toast("Kein Link zu diesem Angebot")
            return
        }
        // 1.0.35: Suchbegriff in die Zwischenablage (im Shop lange ins Suchfeld -> Einfuegen)
        try {
            val r = result
            val it = o.source.endsWith(".it", true) || o.source.contains("Trovaprezzi", true) ||
                o.source.contains("Leroy", true) || o.source.contains("AliExpress", true)
            val term = (if (it) r?.termIt else r?.termDe)?.takeIf { t -> t.isNotBlank() } ?: r?.product.orEmpty()
            if (term.isNotBlank()) {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Suchbegriff", term))
                toast("Suchbegriff kopiert: $term")
            }
        } catch (_: Exception) { }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        } catch (e: Exception) {
            toast("Link lässt sich nicht öffnen")
        }
    }

    companion object {
        private const val REQ_IMAGE = 7
        private const val REQ_PHOTO = 8
        private const val REQ_SCAN = 9
        /** Laengste Seite fuer Bilder an Claude (mehr bringt nichts, kostet nur Tokens). */
        private const val IMAGE_MAX_PX = 1568
    }

    /** 1.0.32: Hinweis der KI zum Versand weglassen, wenn der Versand bekannt ist
     *  (vorher stand "Versand gratis" neben "Angebot ohne Versandangabe"). */
    private fun noteOf(o: Offer): String =
        if (o.shipping != null && Regex("versand|spedizion|shipping", RegexOption.IGNORE_CASE).containsMatchIn(o.note)) ""
        else o.note
}

