package de.ossi.preissuche

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : BaseActivity() {

    private val pool = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var uiSig = ""
    private var searching = false
    private var result: SearchResult? = null
    private var error: String? = null

    private lateinit var field: EditText
    private lateinit var balanceLine: TextView
    private lateinit var infoLeft: TextView
    private lateinit var infoRight: TextView
    private lateinit var progress: ProgressBar
    private lateinit var results: LinearLayout
    private lateinit var searchBtn: TextView
    private lateinit var chipRow: LinearLayout

    private val loc = Locale.GERMANY
    private fun euro(v: Double) = String.format(loc, "%.2f €", v)
    private fun dollar(v: Double) = String.format(loc, "%.2f $", v)
    private fun dollar3(v: Double) = String.format(loc, "%.3f $", v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uiSig = prefs.uiSignature()
        result = SearchResult.fromJson(prefs.lastResult)
        buildUi()
        handleShare(intent)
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
        titles.addView(glow(label("PREIS-SUCHE", 24f, pal.fg, true).apply { letterSpacing = 0.12f }, 10f))
        titles.addView(label("PREISVERGLEICH · LIEFERUNG " + Config.COUNTRIES[prefs.country].first.uppercase(loc),
            10f, pal.muted).apply { letterSpacing = 0.15f })
        head.addView(titles, lp(0, WRAP, 1f))
        head.addView(iconButton("\u2699\uFE0E") { startActivity(Intent(this, SettingsActivity::class.java)) },
            lp(dp(42), dp(42)))
        box.addView(head)

        balanceLine = label("", 12f, pal.muted).apply {
            setPadding(0, dp(6), 0, 0)
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        box.addView(balanceLine)

        // Suchfeld
        box.addView(caption("PRODUKT"))
        val sRow = hRow()
        field = edit(prefs.lastQuery, "z.B. Bosch GSR 18V-55", InputType.TYPE_CLASS_TEXT).apply {
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = rounded(alpha(Color.BLACK, 0x70), alpha(pal.acc, 0x90), 10f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnEditorActionListener { _, actionId, ev ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                    (ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)) {
                    startSearch(); true
                } else false
            }
        }
        sRow.addView(field, lp(0, WRAP, 1f))
        searchBtn = glow(button("SUCHEN", true) { startSearch() }.apply { letterSpacing = 0.1f }, 6f)
        searchBtn.background = knob(pal.acc, true, 22f)
        sRow.addView(searchBtn, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        box.addView(sRow)

        chipRow = hRow()
        box.addView(chipRow, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        buildChips()

        // Status + Fortschritt
        val iRow = hRow()
        infoLeft = label("", 11f, pal.muted).apply { letterSpacing = 0.05f }
        infoRight = label("", 11f, pal.muted).apply { gravity = Gravity.END; letterSpacing = 0.05f }
        iRow.addView(infoLeft, lp(0, WRAP, 1f))
        iRow.addView(infoRight, lp(WRAP, WRAP))
        box.addView(iRow, lp(MATCH, WRAP).apply { topMargin = dp(14) })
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
        label(text, 12f, if (on) pal.fg else pal.muted, on).apply {
            letterSpacing = 0.05f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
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
        })
        chipRow.addView(chip("Gebraucht", prefs.wantUsed) {
            prefs.wantUsed = !prefs.wantUsed
            if (!prefs.wantNew && !prefs.wantUsed) prefs.wantNew = true
            buildChips()
        }, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        chipRow.addView(chip("Nur " + Config.COUNTRIES[prefs.country].first + "-Shops", prefs.onlyLocalShops) {
            prefs.onlyLocalShops = !prefs.onlyLocalShops
            buildChips()
        }, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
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
        if (i == null || i.action != Intent.ACTION_SEND) return
        val text = i.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val subject = i.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val all = listOf(subject, text).filter { it.isNotBlank() }.distinct().joinToString("\n")
        if (all.isBlank()) return
        // Nur einmal verarbeiten (nicht nach Drehen nochmal)
        i.action = Intent.ACTION_MAIN
        field.setText(all)
        startSearch()
    }

    // ---------- Suche ----------

    private fun startSearch() {
        if (searching) return
        val q = field.text.toString().trim()
        if (q.isBlank()) {
            toast("Bitte ein Produkt eingeben")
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
        prefs.lastQuery = q
        val c = Config.COUNTRIES[prefs.country]
        val opt = SearchOptions(key, Config.MODELS[prefs.model], c.first, c.second, prefs.maxSearches,
            prefs.wantNew, prefs.wantUsed, prefs.onlyLocalShops)
        searching = true
        error = null
        setBusy(true)
        val app = Prefs(applicationContext)
        val modelLabel = opt.model.id
        pool.execute {
            var res: SearchResult? = null
            var err: String? = null
            val usage: Usage = try {
                val r = PriceSearch.run(q, opt)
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
            app.addCost(LogEntry(System.currentTimeMillis(), q, modelLabel, usage.inTokens, usage.outTokens,
                usage.webSearches, usage.cost, res != null))
            res?.let { app.lastResult = it.toJson() }
            handler.post {
                searching = false
                if (isDestroyed) return@post
                if (res != null) result = res
                error = err
                setBusy(false)
                updateBalance()
                showResult()
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.INVISIBLE
        searchBtn.alpha = if (busy) 0.5f else 1f
        if (busy) {
            infoLeft.text = "CLAUDE SUCHT IM NETZ ..."
            infoRight.text = "10-60 s"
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
        val shops = r.offers.map { it.shop.lowercase(loc) }.distinct().size
        infoLeft.text = "${r.offers.size} ANGEBOTE · $shops SHOPS"
        infoRight.text = "FERTIG · ${r.seconds} s · ${dollar3(r.usage.cost)}"
        if (r.product.isNotBlank()) {
            results.addView(label(r.product, 13f, pal.fg, true), lp(MATCH, WRAP).apply { topMargin = dp(12) })
        }
        if (r.offers.isEmpty()) {
            results.addView(label("Keine passenden Angebote gefunden. Versuch es genauer (Marke + Modell).",
                14f, pal.warn), lp(MATCH, WRAP).apply { topMargin = dp(10) })
        } else {
            results.addView(bestCard(r.offers.first()), lp(MATCH, WRAP).apply { topMargin = dp(12) })
            if (r.offers.size > 1) {
                results.addView(caption("WEITERE ANGEBOTE"))
                val best = r.offers.first().total
                r.offers.drop(1).forEach { o ->
                    results.addView(offerRow(o, o.total - best), lp(MATCH, WRAP).apply { topMargin = dp(8) })
                }
            }
        }
        if (r.hint.isNotBlank()) {
            results.addView(label("Hinweis: " + r.hint, 12f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(12) })
        }
    }

    private fun meta(o: Offer): String {
        val parts = ArrayList<String>()
        when {
            o.shipping == null -> parts.add("Versand unbekannt")
            o.shipping == 0.0 -> parts.add("Versand gratis")
            else -> parts.add("${euro(o.price)} + ${euro(o.shipping ?: 0.0)} Versand")
        }
        if (o.delivery.isNotBlank()) parts.add(o.delivery)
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

    private fun bestCard(o: Offer): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(alpha(pal.acc, 0x48), alpha(pal.card, 0xE0))).apply {
                cornerRadius = dp(14).toFloat()
                setStroke(maxOf(1, dp(1.3f)), pal.acc)
            }
            elevation = dp(6).toFloat()
        }
        card.addView(label("BESTER GESAMTPREIS", 10f, pal.acc).apply { letterSpacing = 0.2f })
        val row = hRow()
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(label(shopName(o), 17f, pal.fg, true))
        left.addView(label(meta(o), 11.5f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(3) })
        if (o.note.isNotBlank()) left.addView(label(o.note, 11f, pal.warn), lp(MATCH, WRAP).apply { topMargin = dp(2) })
        row.addView(left, lp(0, WRAP, 1f))
        row.addView(glow(priceText(o.total, 26f, pal.acc), 12f, 0xD0), lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        card.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        card.addView(button("IM SHOP ÖFFNEN", true) { open(o) }.apply {
            letterSpacing = 0.12f
            background = knob(pal.acc, true, 20f)
        }, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        card.setOnLongClickListener { copy(o.url, "Link"); true }
        return card
    }

    private fun offerRow(o: Offer, diff: Double): View {
        val row = hRow().apply {
            setPadding(dp(12), dp(10), dp(10), dp(10))
            background = ripple(rounded(alpha(pal.card, 0xD8), alpha(pal.acc, 0x50), 10f))
            isClickable = true
            setOnClickListener { open(o) }
            setOnLongClickListener { copy(o.url, "Link"); true }
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(label(shopName(o), 14f, pal.fg, true))
        left.addView(label(meta(o), 10.5f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(2) })
        if (o.note.isNotBlank()) left.addView(label(o.note, 10.5f, pal.warn), lp(MATCH, WRAP).apply { topMargin = dp(2) })
        row.addView(left, lp(0, WRAP, 1f))
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(priceText(o.total, 15f, pal.fg).apply { gravity = Gravity.END })
        if (diff > 0.004) right.addView(label("+" + euro(diff), 10.5f, pal.warn).apply { gravity = Gravity.END })
        row.addView(right, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
        row.addView(iconButton("\u2197\uFE0E") { open(o) }.apply { textSize = 15f * zoom },
            lp(dp(34), dp(34)).apply { leftMargin = dp(10) })
        return row
    }

    private fun open(o: Offer) {
        val u = o.url.trim()
        if (!u.startsWith("http")) {
            toast("Kein Link zu diesem Angebot")
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        } catch (e: Exception) {
            toast("Link lässt sich nicht öffnen")
        }
    }
}
