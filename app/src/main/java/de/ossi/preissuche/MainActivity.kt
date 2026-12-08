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
        // Loeschen: Feld, Bild und Ergebnis leeren (neue Suche)
        sRow.addView(iconButton("\u2715\uFE0E") { clearAll() }.apply { textSize = 16f * zoom },
            lp(dp(42), dp(42)).apply { leftMargin = dp(6) })
        searchBtn = glow(button("SUCHEN", true) { startSearch() }.apply { letterSpacing = 0.1f }, 6f)
        searchBtn.background = knob(pal.acc, true, 22f)
        sRow.addView(searchBtn, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
        box.addView(sRow)

        chipRow = hRow()
        box.addView(chipRow, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        buildChips()
        imageRow = hRow()
        box.addView(imageRow, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        buildImageRow()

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
        if (pendingImage == null || thumb == null) {
            imageRow.addView(chip("Foto machen", false) { takePhoto() })
            imageRow.addView(chip("Bild / Screenshot", false) { pickImage() }, lp(WRAP, WRAP).apply { leftMargin = dp(8) })
            return
        }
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
        val q = field.text.toString().trim()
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
                    Config.MODELS[0].id, u.inTokens, u.outTokens, 0, u.cost, true))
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
            setBusy(true, "LADE SHOP-SEITEN AM HANDY ...", "ca. 20 s")
            val t0 = System.currentTimeMillis()
            val f = PageFetcher(this)
            fetcher = f
            f.fetchAll(ShopLinks.forSearch(terms.termIt, terms.termDe, terms.kind)) { pages ->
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
                res?.let { loadRatings(app, it) }
            }
        }
    }

    /**
     * Haendlerbewertung der billigsten eBay-Angebote von der Angebotsseite holen (stehen nicht in der Trefferliste).
     * Laeuft nach der Anzeige im Hintergrund (Handy-WebView, kostet keine Tokens), dann wird die Liste aufgefrischt.
     */
    private fun loadRatings(app: Prefs, r: SearchResult) {
        val cands = r.offers.filter { it.source.startsWith("ebay", true) && it.url.contains("/itm/") }
            .sortedBy { it.total }.take(Config.RATING_PAGES)
        if (cands.isEmpty()) return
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
        val shops = r.offers.map { it.shop.lowercase(loc) }.distinct().size
        infoLeft.text = "${r.offers.size} ANGEBOTE · $shops SHOPS"
        infoRight.text = "${r.seconds} s · ${dollar3(r.usage.cost)}"

        // Produkt als kleine Karte
        if (r.product.isNotBlank()) {
            val pc = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = rounded(alpha(pal.card, 0xB0), alpha(pal.acc, 0x40), 10f)
            }
            pc.addView(label("GESUCHT", 9.5f, pal.muted).apply { letterSpacing = 0.2f })
            pc.addView(label(r.product, 13f, pal.fg, true).apply { maxLines = 3 })
            r.imagePrice?.let {
                pc.addView(label("Preis auf deinem Bild: ${euro(it)} (nur zum Vergleich)", 11f, pal.muted))
            }
            results.addView(pc, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        }

        // Welche Seiten geladen wurden
        if (r.sources.isNotEmpty()) {
            val sRow = hRow()
            r.sources.forEach { (name, ok) ->
                sRow.addView(label((if (ok) "\u2713 " else "\u2715 ") + name, 10.5f, if (ok) pal.acc else alpha(pal.muted, 0x90))
                    .apply {
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                        background = rounded(alpha(if (ok) pal.acc else pal.muted, 0x18),
                            alpha(if (ok) pal.acc else pal.muted, 0x60), 10f)
                    }, lp(WRAP, WRAP).apply { rightMargin = dp(6) })
            }
            results.addView(hScroll(sRow), lp(MATCH, WRAP).apply { topMargin = dp(8) })
        }

        if (r.offers.isEmpty()) {
            results.addView(label("Keine passenden Angebote gefunden. Versuch es genauer (Marke + Modell) " +
                "oder schau selbst nach.", 14f, pal.warn), lp(MATCH, WRAP).apply { topMargin = dp(10) })
        } else {
            // Reiter: Alle | je Quelle (mit Anzahl)
            val groups = r.offers.groupBy { it.source.ifBlank { it.shop } }
            if (sourceFilter?.let { !groups.containsKey(it) } == true) sourceFilter = null
            if (groups.size > 1) {
                val tabs = hRow()
                tabs.addView(chip("Alle ${r.offers.size}", sourceFilter == null) { sourceFilter = null; showResult() })
                groups.entries.sortedBy { it.value.minOf { o -> o.total } }.forEach { (src, list) ->
                    tabs.addView(chip("$src ${list.size}", sourceFilter == src) { sourceFilter = src; showResult() },
                        lp(WRAP, WRAP).apply { leftMargin = dp(6) })
                }
                results.addView(hScroll(tabs), lp(MATCH, WRAP).apply { topMargin = dp(10) })
            }
            val sf = sourceFilter
            val shown = if (sf == null) r.offers else groups[sf].orEmpty().ifEmpty { r.offers }
            // Bester Preis = guenstigstes genau passendes Angebot mit bekanntem Versand, nicht "Shop pruefen"
            val bestOffer = shown.firstOrNull { !it.doubtful && it.shipping != null && !it.similar }
                ?: shown.firstOrNull { !it.doubtful && it.shipping != null }
                ?: shown.firstOrNull { !it.doubtful } ?: shown.first()
            results.addView(bestCard(bestOffer), lp(MATCH, WRAP).apply { topMargin = dp(12) })
            val rest = shown.filter { it !== bestOffer }
            if (rest.isNotEmpty()) {
                results.addView(caption(if (sf == null) "WEITERE ANGEBOTE" else "WEITERE BEI ${sf.uppercase(loc)}"))
                val best = bestOffer.total
                var lineDone = false
                rest.forEachIndexed { i, o ->
                    // Trennzeile vor den Angeboten ohne bekannten Versand (die stehen absichtlich unten)
                    if (!lineDone && o.shipping == null && i > 0) {
                        lineDone = true
                        results.addView(unknownShippingLine(), lp(MATCH, WRAP).apply { topMargin = dp(10) })
                    }
                    results.addView(offerRow(o, o.total - best), lp(MATCH, WRAP).apply { topMargin = dp(4) })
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
        results.addView(button("SELBST SCHAUEN (Trovaprezzi, Amazon, eBay ...)") { lookYourself(tIt, tDe) }.apply {
            letterSpacing = 0.05f
        }, lp(MATCH, WRAP).apply { topMargin = dp(12) })
    }

    private fun hScroll(v: View): android.widget.HorizontalScrollView =
        android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(v)
        }

    private fun meta(o: Offer): String {
        val parts = ArrayList<String>()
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
        card.addView(label(if (o.shipping == null) "GÜNSTIGSTER PREIS · VERSAND UNBEKANNT" else "BESTER GESAMTPREIS",
            10f, if (o.shipping == null) pal.warn else pal.acc).apply { letterSpacing = 0.2f })
        val row = hRow()
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(label(shopName(o), 17f, pal.fg, true))
        if (o.doubtful) left.addView(checkTag(), lp(WRAP, WRAP).apply { topMargin = dp(3) })
        if (o.similar) left.addView(similarTag(), lp(WRAP, WRAP).apply { topMargin = dp(3) })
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
            setPadding(dp(10), dp(6), dp(8), dp(6))
            background = ripple(rounded(alpha(pal.card, 0xD8), alpha(pal.acc, 0x50), 10f))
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
        if (o.note.isNotBlank()) left.addView(label(o.note, 10f, pal.warn).apply { maxLines = 2 },
            lp(MATCH, WRAP).apply { topMargin = dp(1) })
        row.addView(left, lp(0, WRAP, 1f))
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(priceText(o.total, 14f, pal.fg).apply { gravity = Gravity.END })
        if (diff > 0.004) right.addView(label("+" + euro(diff), 10f, pal.warn).apply { gravity = Gravity.END })
        else if (diff < -0.004) right.addView(label("-" + euro(-diff), 10f, pal.muted).apply { gravity = Gravity.END })
        row.addView(right, lp(WRAP, WRAP).apply { leftMargin = dp(6) })
        row.addView(iconButton("\u2197\uFE0E") { open(o) }.apply { textSize = 13f * zoom },
            lp(dp(28), dp(28)).apply { leftMargin = dp(8) })
        return row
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
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        } catch (e: Exception) {
            toast("Link lässt sich nicht öffnen")
        }
    }

    companion object {
        private const val REQ_IMAGE = 7
        private const val REQ_PHOTO = 8
        /** Laengste Seite fuer Bilder an Claude (mehr bringt nichts, kostet nur Tokens). */
        private const val IMAGE_MAX_PX = 1568
    }
}
