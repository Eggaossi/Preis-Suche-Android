package de.ossi.preissuche

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class SettingsActivity : BaseActivity() {

    private lateinit var fKey: EditText
    private lateinit var fResult: TextView
    private lateinit var showBtn: TextView
    private lateinit var fBalance: EditText
    private var keyVisible = false
    private val pool = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val loc = Locale.GERMANY

    private fun dollar(v: Double) = String.format(loc, "%.2f $", v)
    private fun dollar3(v: Double) = String.format(loc, "%.3f $", v)
    private fun tokens(v: Long) = String.format(loc, "%,d", v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }
        scroll.addView(box)
        outer.addView(scroll, lp(MATCH, 0, 1f))

        val head = hRow()
        head.addView(glow(label("Einstellungen", 20f, pal.acc, true), 8f), lp(0, WRAP, 1f))
        head.addView(label("Version ${BuildConfig.VERSION_NAME}", 12f, pal.muted))
        box.addView(head)

        // --- Guthaben ---
        section(box, "Guthaben")
        val b = prefs.balance
        box.addView(glow(label("ca. ${dollar(b)}", 26f, if (b < Config.LOW_BALANCE) pal.warn else pal.acc, true)
            .apply { typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE,
                android.graphics.Typeface.BOLD) }, 10f), lp(MATCH, WRAP).apply { topMargin = dp(4) })
        box.addView(label("Eingetragen ${dollar(prefs.balanceStart)}  ·  verbraucht ${dollar3(prefs.spent)}  ·  " +
            "${prefs.searchCount} Suchen", 12f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(2) })
        val bRow = hRow()
        fBalance = edit("", "Neues Guthaben in \$ (z.B. 20)",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        bRow.addView(fBalance, lp(0, WRAP, 1.4f))
        bRow.addView(small("Übernehmen", true) { setBalance() }, lp(0, WRAP, 1f).apply { leftMargin = dp(6) })
        box.addView(bRow, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        val linkRow = hRow()
        linkRow.addView(small("Genau prüfen") { openUrl(Config.BILLING_URL) }, lp(0, WRAP, 1f))
        linkRow.addView(small("Verbrauch je Tag") { openUrl(Config.USAGE_URL) },
            lp(0, WRAP, 1f).apply { leftMargin = dp(6) })
        box.addView(linkRow, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        box.addView(label("Die App rechnet selbst mit (Tokens und Websuchen, die Claude bei jeder Suche meldet). " +
            "Das ist ein ungefährer Wert. Den echten Stand zeigt die Claude Console unter \"Genau prüfen\". " +
            "Nach dem Aufladen hier den neuen Kontostand eintragen.", 11f, pal.muted),
            lp(MATCH, WRAP).apply { topMargin = dp(6) })

        // --- Kosten-Protokoll ---
        section(box, "Kosten-Protokoll")
        val log = prefs.log()
        if (log.isEmpty()) {
            box.addView(label("Noch keine Suchen.", 13f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(4) })
        } else {
            val dayFmt = SimpleDateFormat("dd.MM.yyyy", loc)
            val today = dayFmt.format(Date())
            val todayList = log.filter { dayFmt.format(Date(it.time)) == today }
            box.addView(label("Heute: ${todayList.size} Suchen, ${dollar3(todayList.sumOf { it.cost })}  ·  " +
                "alle ${log.size}: ${dollar3(log.sumOf { it.cost })}", 12f, pal.fg, true),
                lp(MATCH, WRAP).apply { topMargin = dp(4) })
            val tf = SimpleDateFormat("dd.MM. HH:mm", loc)
            log.forEach { e ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    background = rounded(pal.card, pal.edge, 8f)
                }
                val r1 = hRow()
                r1.addView(label("${tf.format(Date(e.time))}  ${e.query.replace('\n', ' ').take(40)}", 12f,
                    if (e.ok) pal.fg else pal.warn).apply { maxLines = 1 }, lp(0, WRAP, 1f))
                r1.addView(label(dollar3(e.cost), 12f, pal.acc, true), lp(WRAP, WRAP).apply { leftMargin = dp(6) })
                card.addView(r1)
                card.addView(label("${shortModel(e.model)} · ein ${tokens(e.inTokens)} / aus ${tokens(e.outTokens)} Tokens · " +
                    "${e.webSearches} Websuchen" + (if (e.ok) "" else " · Fehler"), 10.5f, pal.muted))
                if (e.info.isNotBlank()) {
                    card.addView(label("Antippen für Details", 10f, alpha(pal.acc, 0xC0)))
                    card.isClickable = true
                    card.setOnClickListener { showInfo(e) }
                }
                box.addView(card, lp(MATCH, WRAP).apply { topMargin = dp(5) })
            }
            val pRow = hRow()
            pRow.addView(small("Protokoll kopieren", true) { copyLog() }, lp(0, WRAP, 1f))
            pRow.addView(small("Protokoll leeren") { confirmClear() }, lp(0, WRAP, 1f).apply { leftMargin = dp(6) })
            box.addView(pRow, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        }

        // --- Claude API ---
        section(box, "Claude API-Schlüssel")
        fKey = edit(prefs.apiKey, "sk-ant-...", keyType())
        box.addView(fKey, lp(MATCH, WRAP).apply { topMargin = dp(4) })
        val kRow = hRow()
        showBtn = small("Anzeigen") { toggleKey() }
        kRow.addView(showBtn, lp(0, WRAP, 1f))
        kRow.addView(small("Testen", true) { test() }, lp(0, WRAP, 1f).apply { leftMargin = dp(6) })
        box.addView(kRow, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        fResult = label("", 13f, pal.muted).apply { visibility = View.GONE }
        box.addView(fResult, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        box.addView(label("Den Schlüssel gibt es in der Claude Console (platform.claude.com) unter API-Schlüssel. " +
            "Er bleibt nur hier am Handy (verschlüsselt gespeichert) und kommt nie ins Repo.", 11f, pal.muted),
            lp(MATCH, WRAP).apply { topMargin = dp(6) })

        // --- Suche ---
        section(box, "Suche")
        box.addView(optionRow("Suchart",
            small("Handy (neu)", prefs.searchMode == 0) { save(); prefs.searchMode = 0; recreate() },
            small("KI-Websuche", prefs.searchMode == 1) { save(); prefs.searchMode = 1; recreate() }))
        box.addView(label("Handy: die App lädt Trovaprezzi, Amazon, eBay, Geizhals, AliExpress und je nach Produktart Leroy Merlin, Cyberport und asgoodasnew selbst (wie dein Browser, " +
            "Preise und Versand für Italien), Claude liest nur die Preise heraus - ca. 1-2 Cent. " +
            "KI-Websuche: Claude sucht selbst im Netz (Shops blockieren das oft) - ca. 7-16 Cent.", 11f, pal.muted),
            lp(MATCH, WRAP).apply { topMargin = dp(3) })
        box.addView(optionRow("Modell", *Config.MODELS.mapIndexed { i, m ->
            small(m.label.substringBefore(" ("), i == prefs.model) { save(); prefs.model = i; recreate() }
        }.toTypedArray()))
        box.addView(label(Config.MODELS[prefs.model].label + " - " + String.format(loc, "%.2f $ / %.2f $",
            Config.MODELS[prefs.model].inPerM, Config.MODELS[prefs.model].outPerM) + " je 1 Mio. Tokens ein/aus",
            11f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(3) })
        box.addView(optionRow("Lieferland", *Config.COUNTRIES.mapIndexed { i, c ->
            small(c.first, i == prefs.country) { save(); prefs.country = i; recreate() }
        }.toTypedArray()))
        box.addView(label("Nur für KI-Websuche:", 12f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(10) })
        box.addView(optionRow("Websuchen", *Config.MAX_SEARCH_CHOICES.map { n ->
            small("max. $n", n == prefs.maxSearches) { save(); prefs.maxSearches = n; recreate() }
        }.toTypedArray()))
        box.addView(label("Jede Websuche kostet 0,01 \$. Mehr Websuchen finden mehr Shops, kosten aber mehr.",
            11f, pal.muted), lp(MATCH, WRAP).apply { topMargin = dp(3) })
        box.addView(optionRow("Filterung",
            small("Neu (empfohlen)", prefs.newTools) { save(); prefs.newTools = true; recreate() },
            small("Grundversion", !prefs.newTools) { save(); prefs.newTools = false; recreate() }))
        box.addView(label("Neu = Websuche und Seitenabruf mit Filterung (mehr Ergebnisse für gleiches Geld). " +
            "Lehnt Claude sie ab, stellt die App selbst auf Grundversion um.", 11f, pal.muted),
            lp(MATCH, WRAP).apply { topMargin = dp(3) })

        // --- Design ---
        section(box, "Design")
        val idx = Themes.indexOf(prefs.themeName)
        val n = Themes.all.size
        val dRow = hRow()
        dRow.addView(small("  <  ") { chooseDesign((idx - 1 + n) % n) }, lp(WRAP, WRAP))
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        mid.addView(label(Themes.all[idx].name, 16f, pal.fg, true).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
        mid.addView(label("${idx + 1} von $n", 11f, pal.muted).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
        dRow.addView(mid, lp(0, WRAP, 1f))
        dRow.addView(small("  >  ") { chooseDesign((idx + 1) % n) }, lp(WRAP, WRAP))
        box.addView(dRow, lp(MATCH, WRAP).apply { topMargin = dp(5) })
        val prev = hRow()
        for (col in listOf(pal.bg, pal.panel, pal.card, pal.acc, pal.fg, pal.muted)) {
            prev.addView(View(this).apply { background = rounded(col, pal.edge, 6f) },
                lp(0, dp(14), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        box.addView(prev, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        box.addView(optionRow("Helligkeit",
            small("dunkler") { prefs.brightness = prefs.brightness - 1; recreate() },
            label(if (prefs.brightness == 0) "normal" else (if (prefs.brightness > 0) "+" else "") + prefs.brightness,
                14f, pal.fg, true).apply { gravity = Gravity.CENTER },
            small("heller") { prefs.brightness = prefs.brightness + 1; recreate() }))
        box.addView(optionRow("Knöpfe",
            *listOf("Flach", "3D", "Glanz", "Kontur").mapIndexed { i, t ->
                small(t, i == prefs.buttonStyle) { prefs.buttonStyle = i; recreate() }
            }.toTypedArray()))

        // --- Rahmen ---
        section(box, "Rahmen")
        val fi = prefs.frame
        val fn = Frames.names.size
        val fRow = hRow()
        fRow.addView(small("  <  ") { prefs.frame = (fi - 1 + fn) % fn; recreate() }, lp(WRAP, WRAP))
        val fMid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        fMid.addView(label(Frames.names[fi], 16f, pal.fg, true).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
        fMid.addView(label("${fi + 1} von $fn", 11f, pal.muted).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
        fRow.addView(fMid, lp(0, WRAP, 1f))
        fRow.addView(small("  >  ") { prefs.frame = (fi + 1) % fn; recreate() }, lp(WRAP, WRAP))
        box.addView(fRow, lp(MATCH, WRAP).apply { topMargin = dp(5) })

        // --- Anzeige ---
        section(box, "Anzeige")
        box.addView(optionRow("Zoom",
            small("-") { prefs.zoom = prefs.zoom - Config.ZOOM_STEP; recreate() },
            label("${prefs.zoom} %", 14f, pal.fg, true).apply { gravity = Gravity.CENTER },
            small("+") { prefs.zoom = prefs.zoom + Config.ZOOM_STEP; recreate() }))
        box.addView(optionRow("", small("100 %") { prefs.zoom = 100; recreate() }))

        // --- Ueber die App ---
        section(box, "Über die App")
        box.addView(label("Preis-Suche fragt Claude (Anthropic) mit Websuche nach den günstigsten Angeboten: " +
            "Preisvergleiche wie Trovaprezzi, Idealo und Geizhals sowie Amazon.it/.de/.at und eBay.it/.de.\n" +
            "• Foto machen oder Bild/Screenshot wählen: Sonnet erkennt das Produkt (ca. 1 Cent) und fragt \"Ist das richtig?\". Erst nach deinem OK sucht das gewählte Modell. Ohne Marke werden ähnliche Produkte gezeigt (ÄHNLICH).\n" +
            "• SELBST SCHAUEN öffnet Trovaprezzi, Google Shopping, Amazon.it/.de, eBay.it/.de, Geizhals, Leroy Merlin, Cyberport, asgoodasnew, AliExpress, ManoMano und Conrad mit dem passenden Suchbegriff (kostenlos).\n" +
            "• Claude öffnet die Shopseiten und liest Preis und Versand nach Italien ab. Angebote mit unbekanntem Versand stehen unten.\n" +
            "• Fake-Shop-Schutz: verdächtige Shops lässt Claude weg, unbekannte Shops sind mit SHOP PRÜFEN markiert.\n" +
            "• Sortiert nach Gesamtpreis inklusive Versand ins Lieferland.\n" +
            "• Aus jeder App: Teilen > Preis-Suche (Text, Link oder Bild).\n" +
            "• Antippen öffnet den Shop, lange drücken kopiert den Link. Das X neben dem Suchfeld löscht die Suche.\n" +
            "• Preise ohne Gewähr: Claude liest sie aus den Suchergebnissen, vor dem Kauf im Shop prüfen.",
            12f, pal.fg), lp(MATCH, WRAP).apply { topMargin = dp(4) })

        setRoot(outer)
    }

    private fun shortModel(id: String): String {
        if (id.startsWith("Bild+")) return "Bild Sonnet + " + shortModel(id.removePrefix("Bild+"))
        if (id.startsWith("Handy+")) return "Seiten am Handy + " + shortModel(id.removePrefix("Handy+"))
        return Config.MODELS.firstOrNull { it.id == id }?.label?.substringBefore(" (") ?: if (id.isBlank()) "?" else id
    }

    private fun small(text: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        button(text, primary, onClick).apply {
            textSize = 13f * zoom
            setPadding(dp(6), dp(8), dp(6), dp(8) + knobDepth())
            maxLines = 1
        }

    private fun optionRow(title: String, vararg views: View): LinearLayout {
        val r = hRow()
        r.addView(label(title, 13f, pal.muted), lp(0, WRAP, 1.1f))
        views.forEach { r.addView(it, lp(0, WRAP, 1f).apply { leftMargin = dp(5) }) }
        r.layoutParams = lp(MATCH, WRAP).apply { topMargin = dp(5) }
        return r
    }

    private fun section(box: LinearLayout, title: String) {
        box.addView(glow(label(title, 15f, pal.acc, true), 6f, 0x80), lp(WRAP, WRAP).apply { topMargin = dp(18) })
    }

    override fun recreate() {
        save()
        super.recreate()
    }

    override fun onPause() {
        save()
        super.onPause()
    }

    override fun onDestroy() {
        pool.shutdown()
        super.onDestroy()
    }

    private fun save() {
        if (!::fKey.isInitialized) return
        prefs.apiKey = fKey.text.toString().trim()
    }

    private fun setBalance() {
        val v = fBalance.text.toString().trim().replace(',', '.').toDoubleOrNull()
        if (v == null || v < 0) {
            toast("Bitte einen Betrag eingeben, z.B. 20")
            return
        }
        prefs.setBalance(v)
        toast("Guthaben ${dollar(v)} eingetragen")
        recreate()
    }

    /** Ablauf einer Suche anzeigen (zum Abfotografieren fuer die Fehlersuche). */
    private fun showInfo(e: LogEntry) {
        dialogBox("Details der Suche") { d, box ->
            box.addView(label(e.query.take(80), 13f, pal.fg, true), lp(MATCH, WRAP).apply { topMargin = dp(6) })
            val sc = ScrollView(this)
            sc.addView(label(e.info, 12f, pal.muted).apply { setTextIsSelectable(true) })
            box.addView(sc, lp(MATCH, dp(320)).apply { topMargin = dp(6) })
            val r = hRow()
            r.addView(button("Kopieren") { copy(e.query + "\n" + e.info, "Details") }, lp(0, WRAP, 1f))
            r.addView(button("Schließen", true) { d.dismiss() }, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
            box.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }
    }

    /** Ganzes Protokoll mit allen Details in die Zwischenablage (zum Einfuegen im Chat). */
    private fun copyLog() {
        val tf = SimpleDateFormat("dd.MM. HH:mm", loc)
        val sb = StringBuilder("Preis-Suche ${BuildConfig.VERSION_NAME} - Kosten-Protokoll\n")
        prefs.log().forEach { e ->
            sb.append("\n${tf.format(Date(e.time))}  ${e.query.replace('\n', ' ')}  ${dollar3(e.cost)}" +
                (if (e.ok) "" else "  FEHLER") + "\n")
            sb.append("  ${shortModel(e.model)} · ein ${tokens(e.inTokens)} / aus ${tokens(e.outTokens)} Tokens · " +
                "${e.webSearches} Websuchen\n")
            if (e.info.isNotBlank()) e.info.lines().forEach { sb.append("  | ").append(it).append('\n') }
        }
        copy(sb.toString(), "Protokoll")
    }

    private fun confirmClear() {
        dialogBox("Protokoll leeren?") { d, box ->
            box.addView(label("Die Liste der Suchen wird gelöscht. Das Guthaben bleibt.", 14f, pal.fg),
                lp(MATCH, WRAP).apply { topMargin = dp(8) })
            val r = hRow()
            r.addView(button("Abbrechen") { d.dismiss() }, lp(0, WRAP, 1f))
            r.addView(button("Leeren") { d.dismiss(); prefs.clearLog(); recreate() }.apply {
                setTextColor(pal.danger)
            }, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
            box.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        }
    }

    private fun openUrl(u: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        } catch (_: Exception) {
            toast("Link lässt sich nicht öffnen")
        }
    }

    private fun keyType() = InputType.TYPE_CLASS_TEXT or
        (if (keyVisible) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD)

    private fun toggleKey() {
        keyVisible = !keyVisible
        fKey.inputType = keyType()
        fKey.typeface = face(false)
        fKey.setSelection(fKey.text.length)
        showBtn.text = if (keyVisible) "Verbergen" else "Anzeigen"
    }

    private fun test() {
        save()
        fResult.visibility = View.VISIBLE
        fResult.setTextColor(pal.muted)
        val key = prefs.apiKey
        if (key.isBlank()) {
            fResult.text = "Bitte zuerst den Schlüssel eintragen."
            fResult.setTextColor(pal.warn)
            return
        }
        fResult.text = "Frage Claude ..."
        val model = Config.MODELS[prefs.model]
        val app = Prefs(applicationContext)
        pool.execute {
            val msg: Pair<String, Boolean> = try {
                val u = PriceSearch.test(key, model)
                app.addCost(LogEntry(System.currentTimeMillis(), "Schlüssel-Test", model.id, u.inTokens, u.outTokens,
                    0, u.cost, true))
                Pair("Verbindung OK - Schlüssel funktioniert (${model.label.substringBefore(" (")}).", true)
            } catch (e: SearchException) {
                Pair(e.message ?: "Fehler", false)
            } catch (e: Exception) {
                Pair("Fehler: ${e.javaClass.simpleName}", false)
            }
            handler.post {
                if (isDestroyed) return@post
                fResult.text = msg.first
                fResult.setTextColor(if (msg.second) pal.acc else pal.warn)
            }
        }
    }

    private fun chooseDesign(i: Int) {
        prefs.themeName = Themes.all[i].name
        recreate()
    }
}
