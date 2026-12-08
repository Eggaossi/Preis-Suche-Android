package de.ossi.preissuche

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Ein Angebot. versand = null heisst unbekannt. */
class Offer(
    val shop: String,
    val source: String,
    val price: Double,
    val shipping: Double?,
    val delivery: String,
    val condition: String,
    val url: String,
    val note: String,
    /** "ok" oder "pruefen" (unbekannter Shop, keine Bewertungen/Guetesiegel) */
    val trust: String = "ok",
    /** bei eBay & Co: "gewerblich" oder "privat", sonst leer */
    val seller: String = "",
    /** true = nicht genau das gesuchte Produkt, sondern ein aehnliches (wenn keine Marke erkannt) */
    val similar: Boolean = false,
    /** Haendlerbewertung von der Angebotsseite (eBay), z.B. "sinergeek · 757 Bewertungen · 100 %" - wird nachgeladen */
    var rating: String = "",
    /** 1.0.40: Stueck in der Packung (1 = einzeln/unbekannt) - fuer den Stueckpreis */
    val pieces: Int = 1,
) {
    val total: Double get() = price + (shipping ?: 0.0)
    /** 1.0.40: Gesamtpreis je Stueck */
    val perPiece: Double get() = total / pieces.coerceAtLeast(1)
    /** eBay/Amazon: Marktplatz mit Kaeuferschutz */
    val marketplace: Boolean get() = isMarket(source) || isMarket(shop)
    val doubtful: Boolean get() = trust.equals("pruefen", true) || trust.equals("prüfen", true)

    fun toJson(): JSONObject = JSONObject().put("shop", shop).put("quelle", source).put("preis", price)
        .put("versand", shipping ?: JSONObject.NULL).put("lieferzeit", delivery).put("zustand", condition)
        .put("url", url).put("hinweis", note).put("vertrauen", trust).put("verkaeufer", seller).put("aehnlich", similar).put("bewertung", rating).put("stueck", pieces)

    companion object {
        fun from(o: JSONObject): Offer? {
            val price = num(o.opt("preis")) ?: return null
            if (price <= 0.0) return null
            return Offer(
                shop = o.optString("shop").ifBlank { "Shop" },
                source = o.optString("quelle"),
                price = price,
                shipping = num(o.opt("versand")),
                delivery = o.optString("lieferzeit"),
                condition = o.optString("zustand"),
                url = o.optString("url"),
                note = o.optString("hinweis"),
                trust = o.optString("vertrauen").ifBlank { "ok" },
                seller = o.optString("verkaeufer"),
                similar = o.optBoolean("aehnlich", false),
                rating = o.optString("bewertung"),
                pieces = o.optInt("stueck", 1).coerceIn(1, 1000),
            )
        }

        fun isMarket(s: String): Boolean = s.lowercase().let { it.startsWith("ebay") || it.startsWith("amazon") }

        /** Zahl auch aus "89,90 €" oder "1.299,00" lesen. */
        fun num(v: Any?): Double? = when (v) {
            null, JSONObject.NULL -> null
            is Number -> v.toDouble()
            is String -> {
                var s = v.replace("€", "").replace("EUR", "").replace(" ", "").trim()
                if (s.contains(',')) s = s.replace(".", "").replace(',', '.')
                s.toDoubleOrNull()
            }
            else -> null
        }
    }
}

/** Verbrauch einer Preissuche (zum Gegenpruefen). */
class Usage(var inTokens: Long = 0, var outTokens: Long = 0, var webSearches: Int = 0, var cost: Double = 0.0) {
    /** Ablauf der Suche fuer das Protokoll (Runden, Abbruchgrund, letzte Worte von Claude). */
    val debug = StringBuilder()

    fun note(s: String) {
        if (debug.isNotEmpty()) debug.append('\n')
        debug.append(s)
    }
}

class SearchResult(
    val product: String,
    val offers: List<Offer>,
    val hint: String,
    val usage: Usage,
    val seconds: Int,
    /** Preis, der nur auf dem Screenshot/Foto stand (nicht im Netz bestaetigt) - nur zum Vergleich. */
    val imagePrice: Double? = null,
    /** Beste Suchbegriffe (fuer "Selbst schauen") */
    val termIt: String = "",
    val termDe: String = "",
    /** Status je geladener Seite (Suchart Handy): Name -> geladen ja/nein */
    val sources: List<Pair<String, Boolean>> = emptyList(),
) {
    fun toJson(): String = JSONObject().put("produkt", product).put("hinweis", hint)
        .put("preis_bild", imagePrice ?: JSONObject.NULL)
        .put("begriff_it", termIt).put("begriff_de", termDe)
        .put("quellen", JSONArray().apply { sources.forEach { put(JSONObject().put("n", it.first).put("ok", it.second)) } })
        .put("angebote", JSONArray().apply { offers.forEach { put(it.toJson()) } })
        .put("in", usage.inTokens).put("out", usage.outTokens).put("ws", usage.webSearches).put("c", usage.cost)
        .put("s", seconds).toString()

    companion object {
        fun fromJson(s: String): SearchResult? = try {
            val o = JSONObject(s)
            val a = o.optJSONArray("angebote") ?: JSONArray()
            SearchResult(o.optString("produkt"), (0 until a.length()).mapNotNull { Offer.from(a.getJSONObject(it)) },
                o.optString("hinweis"), Usage(o.optLong("in"), o.optLong("out"), o.optInt("ws"), o.optDouble("c", 0.0)),
                o.optInt("s"), Offer.num(o.opt("preis_bild")), o.optString("begriff_it"), o.optString("begriff_de"),
                o.optJSONArray("quellen")?.let { q ->
                    (0 until q.length()).mapNotNull { q.optJSONObject(it) }.map { Pair(it.optString("n"), it.optBoolean("ok")) }
                } ?: emptyList())
        } catch (_: Exception) {
            null
        }
    }
}

/** Fehler mit dem bis dahin angefallenen Verbrauch (der kostet trotzdem). code = HTTP-Code (0 = kein HTTP-Fehler). */
class SearchException(msg: String, val usage: Usage, val code: Int = 0) : Exception(msg)

/** Einstellungen fuer eine Suche (Kopie, damit der Hintergrund-Thread nicht auf Prefs zugreift). */
class SearchOptions(
    val key: String,
    val model: Config.Model,
    val countryName: String,
    val countryCode: String,
    val maxSearches: Int,
    val wantNew: Boolean,
    val wantUsed: Boolean,
    val onlyLocal: Boolean,
    /** true = neue Websuche mit Filterung (dynamic filtering), false = Grundversion */
    val newTools: Boolean,
)

/** Was Sonnet auf dem Bild erkannt hat (wird dem Nutzer zur Bestaetigung gezeigt). */
class Recognition(
    val name: String,
    val brand: String,
    val model: String,
    val typeDe: String,
    val typeIt: String,
    val features: String,
    val sure: Boolean,
    val imagePrice: Double?,
    /** 2-3 andere Moeglichkeiten, wenn unsicher */
    val alternatives: List<String>,
    val usage: Usage,
    /** Produktart: werkzeug, technik, pc, sonst */
    val kind: String = "",
)

/** Suchbegriffe fuer eine Suche (aus Eingabe oder bestaetigter Bild-Erkennung). */
/** kind = Produktart fuer die Seitenauswahl: werkzeug, technik, pc, sonst (leer = sonst). */
class SearchTerms(val main: String, val itTerm: String = "", val deTerm: String = "", val extra: String = "",
                  val kind: String = "") {
    val termIt: String get() = itTerm.ifBlank { main }
    val termDe: String get() = deTerm.ifBlank { main }
}

/** Preissuche ueber die Claude API mit Websuche und Seitenabruf. Claude antwortet am Ende mit JSON. */
object PriceSearch {

    /** Bild erkennen (Sonnet, ohne Websuche). Ergebnis zeigt die App zur Bestaetigung. */
    /**
     * Aus getipptem Text kurze Shop-Suchbegriffe machen (deutsch + italienisch, 1-4 Woerter, ohne Klammern).
     * Haiku, kostet ca. 0,01 Cent. Bei Fehler: Text ohne Klammern, gekuerzt.
     */
    /** eBay-Werbe-Kennzeichen (auch rueckwaerts geschrieben, so versteckt eBay sie) - kein Haendlername. */
    private val AD_WORDS = listOf("anzeige", "sponsorizzato", "sponsored", "gesponsert", "sponsorisé")
    /** 1.0.40: "Variante 705 for Business", "Variante Grafit", "Variante 960-001559" = gleiches Produkt (nur Ausfuehrung,
     *  Farbe oder Artikelnummer). Alle Woerter nach "Variante" muessen in dieser Liste stehen. */
    private val SAME_WORDS = setOf("705", "for", "business", "mx", "brio", "graphite", "graphit", "grafit", "grafite",
        "nero", "black", "schwarz", "weiss", "weiß", "white", "bianco", "grau", "hellgrau", "grey", "gray", "pale",
        "grigio", "farbe", "colore", "color", "edition", "version", "(", ")")
    fun sameVariant(note: String): Boolean {
        val m = Regex("^\\s*Variante\\s+(.+)$", RegexOption.IGNORE_CASE).find(note.trim()) ?: return false
        val words = m.groupValues[1].lowercase().replace(Regex("[(),/]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
        return words.isNotEmpty() && words.all { w -> w in SAME_WORDS || Regex("^\\d{3}-\\d{6}$").matches(w) }
    }

    /** 1.0.42: Hinweis sagt, dass es nur Zubehoer ist ("Halterung ...", "kein Relais", "nur Gehaeuse"). */
    fun isAccessory(note: String): Boolean {
        val n = note.lowercase()
        if (Config.ACCESSORY_WORDS.any { n.contains(it) }) return true
        // "kein Relais", "kein Gerät" (eng gefasst - "keine Rücknahme" o.ae. darf ein Angebot nicht loeschen)
        return Regex("\\bkein(e|en)?\\s+(relais|gerät|geraet|produkt|hauptgerät|webcam|kamera|pumpe|schalter)\\b").containsMatchIn(n)
    }

    fun isAdWord(s: String): Boolean {
        val a = s.lowercase().replace(Regex("[^a-zà-ÿ]"), "")
        val r = a.reversed()
        return AD_WORDS.any { a.contains(it) || r.contains(it) }
    }

    /**
     * 1.0.41 Packungen + Mengenrabatt: die Produktseiten der besten Amazon-/eBay-Angebote (Handy-WebView, PACK_JS)
     * auf andere Packungsgroessen ("2 Pezzi 27,65") und Mengenrabatt ("Risparmia 5% su 2", "Mehr kaufen, mehr sparen")
     * lesen. Liefert neue Angebote (stueck = n), nur wenn je Stueck billiger als das Ausgangsangebot.
     */
    fun packs(product: String, base: List<Offer>, pages: List<Page>, key: String): Pair<List<Offer>, Usage> {
        val usage = Usage()
        val good = pages.mapIndexedNotNull { i, p -> if (p.ok) Pair(i, p) else null }
        if (good.isEmpty()) { usage.note("keine Produktseite lesbar"); return Pair(emptyList(), usage) }
        val m = Config.MODELS[0]
        val system = """
Du bekommst den Text von Produktseiten aus Online-Shops (Amazon, eBay) zum Produkt "$product".
Suche NUR nach: (a) anderen Packungsgroessen/Stueckzahlen DESSELBEN Produkts mit Preis (z.B. "1 Pezzo 17,49 € /
2 Pezzi 27,65 €", "Anzahl: 4 Stück", "Confezione da 2"), (b) Mengenrabatt ("Risparmia 5% acquistando 2",
"Mehr kaufen, mehr sparen: 2 Stück je 15,90 €", "Acquista di più e risparmia", Staffelpreise).
Gib je Fund den GESAMTPREIS fuer diese Menge ("preis") und die Stueckzahl ("stueck"). Bei Rabatt "x% ab 2": rechne
den Preis fuer 2 Stueck aus. Versand: wie auf der Seite fuer die Menge, sonst wie beim Einzelstueck, sonst null.
Nichts erfinden. Andere Produkte, Zubehoer, Bundles mit anderen Teilen: weglassen. Nichts gefunden: leere Liste.
Antworte NUR mit JSON: {"angebote":[{"seite":1,"preis":0,"stueck":2,"versand":null,"hinweis":"2er-Packung"}]}
""".trim()
        val sb = StringBuilder()
        good.forEach { (i, p) ->
            val b = base.getOrNull(i)
            sb.append("\n===== Seite ${i + 1}: ${p.name}")
            if (b != null) sb.append(" (Einzelangebot: ${b.price} €, Versand ${b.shipping ?: "unbekannt"}, ${b.pieces} Stueck)")
            sb.append(" =====\n").append(p.text.take(Config.PACK_MAX_CHARS)).append("\n")
        }
        return try {
            val body = JSONObject().put("model", m.id).put("max_tokens", Config.PACK_MAX_TOKENS)
                .put("thinking", JSONObject().put("type", "disabled"))
                .put("system", system)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", sb.toString())))
            val resp = post(body, key, usage)
            addUsage(resp, m, usage)
            val txt = textOf(resp)
            usage.note(resp.optString("stop_reason") + ": \"" + txt.replace(Regex("\\s+"), " ").take(Config.ANSWER_START_CHARS) + "\"")
            val arr = extractJson(txt)?.optJSONArray("angebote") ?: JSONArray()
            val out = ArrayList<Offer>()
            for (k in 0 until arr.length()) {
                val o = arr.optJSONObject(k) ?: continue
                val idx = o.optInt("seite", 0) - 1
                val b = base.getOrNull(idx) ?: continue
                val page = pages.getOrNull(idx) ?: continue
                val n = o.optInt("stueck", 1)
                val price = Offer.num(o.opt("preis")) ?: continue
                if (n < 2 || price <= 0.0) continue
                val ship = Offer.num(o.opt("versand")) ?: b.shipping
                val offer = Offer(b.shop, b.source, price, ship, b.delivery, b.condition, page.url,
                    o.optString("hinweis").ifBlank { "${n}er-Packung" }, b.trust, b.seller, b.similar, b.rating, n)
                // nur wenn je Stueck wirklich billiger
                if (offer.perPiece < b.perPiece - 0.01) out.add(offer)
            }
            usage.note("${out.size} billigere Packung(en)/Mengenrabatt")
            Pair(out, usage)
        } catch (e: Exception) {
            usage.note("Fehler: " + (e.message ?: e.javaClass.simpleName).take(120))
            Pair(emptyList(), usage)
        }
    }

    fun shortTerms(q: String, key: String): Pair<SearchTerms, Usage> {
        val usage = Usage()
        val fallback = q.replace(Regex("\\(.*?\\)"), " ").replace(Regex("\\s+"), " ").trim()
            .split(" ").take(4).joinToString(" ").ifBlank { q }
        return try {
            val m = Config.MODELS[0]
            // 1.0.25: Regeln als "system", die Eingabe allein als Nachricht - vorher hielt Haiku die Eingabe mitten in
            // der Anleitung fuer fehlenden Text und fragte nach ("Ich benoetige den Text ...")
            val prompt = """
Du bekommst als Nachricht einen Produktnamen oder eine Produktbeschreibung, die jemand in eine Preis-Such-App getippt
hat (auch kurze Modellbezeichnungen wie "Alpha2 25-40 180" sind vollständig). Mache daraus Suchbegriffe für
Online-Shops (Amazon, eBay, Preisvergleiche).
Je 1-4 Wörter, keine Klammern, keine Beschreibung. Marke + Modell behalten, wenn genannt. Fehlt die Marke und du
kennst sie SICHER (z.B. "Alpha2 25-40 180" = Grundfos, "Z300-0dB" = MINIX), setze sie davor; sonst nichts erfinden.
Nimm jeweils den GÄNGIGSTEN Begriff, unter dem Shops das Produkt verkaufen (wie in den Produkttiteln bei Amazon.it
bzw. Amazon.de), keinen umschreibenden oder erfundenen Ausdruck.
"art": werkzeug (Werkzeug, Heimwerken, Haushalt, Garten), technik (Elektronik, Elektro, Haushaltsgeraete, Kamera),
pc (Computer, Notebook, PC-Teile, Handy, Tablet, Smartwatch) oder sonst.
Beispiele für "art": Mini-PC, Notebook, Grafikkarte, SSD, Handy, iPhone, Tablet = pc; Lötkolben, Multimeter, Kopfhörer,
Fernseher, Kaffeemaschine = technik; Schleifklotz, Akkuschrauber, Zange, Dübel = werkzeug. Kennst du ein Modell
(z.B. "MINIX Z300-0dB" = Mini-PC), nimm die Art des Produkts.
Kennst du das Produkt nicht oder ist der Text unklar: nimm den Text unverändert als Begriff ("de" und "it") und
"art":"sonst". NIE nachfragen, NIE Erklärungen, auf Deutsch nichts schreiben ausser dem JSON.
Antworte NUR mit dem JSON, ohne Erklärung: {"de":"Suchbegriff deutsch","it":"Suchbegriff italienisch","art":"pc"}
""".trim()
            // 1.0.22: ohne "Nachdenken" - vorher kam einmal max_tokens mit LEERER Antwort (1000 Tokens verbraucht,
            // vermutlich alles im Denk-Block). Lehnt die API den Schalter ab, einmal ohne ihn.
            val body = JSONObject().put("model", m.id).put("max_tokens", Config.TERMS_MAX_TOKENS)
                .put("thinking", JSONObject().put("type", "disabled"))
                .put("system", prompt)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", q)))
            val resp = try { post(body, key, usage) } catch (e: Exception) {
                usage.note("ohne thinking-Schalter neu: " + (e.message ?: "").take(80))
                body.remove("thinking"); body.put("max_tokens", Config.TERMS_MAX_TOKENS_FALLBACK); post(body, key, usage)
            }
            addUsage(resp, m, usage)
            val txt = textOf(resp)
            val types = resp.optJSONArray("content")?.let { c -> (0 until c.length()).joinToString(",") {
                c.optJSONObject(it)?.optString("type") ?: "" } } ?: ""
            usage.note(resp.optString("stop_reason") + " [" + types + "]: \"" + txt.replace(Regex("\\s+"), " ").take(Config.ANSWER_START_CHARS) + "\"")
            val j = extractJson(txt) ?: JSONObject()
            if (j.length() == 0) usage.note("Kein JSON - nehme den Text als Begriff")
            val de = j.optString("de").trim().ifBlank { fallback }
            val it = j.optString("it").trim().ifBlank { de }
            Pair(SearchTerms(q, it, de, kind = j.optString("art").trim().lowercase()), usage)
        } catch (e: Exception) {
            Pair(SearchTerms(q, fallback, fallback), usage)
        }
    }

    fun recognize(img: String, query: String, key: String): Recognition {
        val usage = Usage()
        val m = Config.RECOGNIZE_MODEL
        val extra = if (query.isNotBlank()) "Zusatz von mir: $query" else ""
        val prompt = """
Auf dem Bild (Foto oder Screenshot) ist ein Produkt, das ich günstig kaufen möchte.
$extra
Erkenne es so genau wie möglich: Marke, Modell/Artikelnummer (Text auf dem Bild, Etikett, Verpackung, Form, typische Merkmale).
Achte auf das ganze Gerät, nicht nur auf Verbrauchsmaterial daran (z.B. Schleifklotz MIT eingespanntem Schleifpapier = Schleifklotz).
Ist keine Marke zu sehen, beschreibe die Produktart genau, damit man es im Shop findet.
Gib 2-3 andere Möglichkeiten an, falls du nicht sicher bist. Ein Preis auf dem Bild nur in "preis_bild".
WICHTIG: "produkt", "art_de", "art_it" und die Alternativen sind SUCHBEGRIFFE für Shops: 1-3 Wörter, keine Klammern,
keine Beschreibung (z.B. "wolfcraft Schleifklotz", "Schleifklotz", "tampone abrasivo"). Mit Marke/Modell: Marke + Modell.
Die Beschreibung gehört nur in "merkmale". "art_de"/"art_it": der GÄNGIGSTE Begriff, unter dem Shops es verkaufen.
"art": werkzeug (Werkzeug, Heimwerken, Haushalt, Garten), technik (Elektronik, Elektro, Haushaltsgeraete, Kamera),
pc (Computer, Notebook, PC-Teile, Handy, Tablet, Smartwatch) oder sonst.
Antworte NUR mit JSON:
{"produkt":"kurzer Suchname deutsch","marke":"","modell":"","art_de":"kurzer Suchbegriff deutsch","art_it":"kurzer Suchbegriff italienisch",
 "art":"werkzeug","merkmale":"kurze Beschreibung","sicher":true,"alternativen":["...","..."],"preis_bild":null}
""".trim()
        val body = JSONObject().put("model", m.id).put("max_tokens", Config.RECOGNIZE_MAX_TOKENS)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray()
                .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64")
                    .put("media_type", "image/jpeg").put("data", img)))
                .put(JSONObject().put("type", "text").put("text", prompt)))))
        val resp = post(body, key, usage)
        addUsage(resp, m, usage)
        val j = extractJson(textOf(resp)) ?: JSONObject()
        val alt = j.optJSONArray("alternativen")
        val alts = if (alt == null) emptyList() else (0 until alt.length()).map { alt.optString(it) }.filter { it.isNotBlank() }
        return Recognition(
            name = j.optString("produkt").ifBlank { query.ifBlank { "Produkt auf dem Bild" } },
            brand = j.optString("marke"),
            model = j.optString("modell"),
            typeDe = j.optString("art_de"),
            typeIt = j.optString("art_it"),
            features = j.optString("merkmale"),
            sure = j.optBoolean("sicher", false),
            imagePrice = Offer.num(j.opt("preis_bild")),
            alternatives = alts.take(3),
            usage = usage,
            kind = j.optString("art").trim().lowercase(),
        )
    }

    /**
     * Preissuche. Versucht zuerst die neue Websuche mit Filterung; lehnt die API das ab (400),
     * wird automatisch mit der Grundversion wiederholt (onFallback meldet das, damit es gespeichert wird).
     */
    fun run(terms: SearchTerms, imagePrice: Double?, opt: SearchOptions, onFallback: () -> Unit): SearchResult {
        val start = System.currentTimeMillis()
        val usage = Usage()
        var newTools = opt.newTools
        val json: JSONObject = try {
            search(terms, opt, newTools, usage)
        } catch (e: SearchException) {
            if (newTools && e.code == 400) {
                usage.note("Neue Werkzeuge abgelehnt: ${e.message} -> Grundversion")
                newTools = false
                onFallback()
                search(terms, opt, false, usage)
            } else throw e
        }
        val arr = json.optJSONArray("angebote") ?: JSONArray()
        val offers = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> Offer.from(o) } }
            .sortedWith(compareBy<Offer>({ it.shipping == null }, { it.total }))
        val secs = ((System.currentTimeMillis() - start) / 1000).toInt()
        return SearchResult(json.optString("produkt").ifBlank { terms.main }, offers, json.optString("hinweis"),
            usage, secs, imagePrice, json.optString("begriff_it").ifBlank { terms.termIt },
            json.optString("begriff_de").ifBlank { terms.termDe })
    }

    /**
     * Suchart "Handy": die Seiten hat das Handy geladen (PageFetcher), Claude liest nur den Text heraus.
     * Keine Websuche, keine Seitenabrufe -> billig und nicht blockiert.
     */
    fun extract(terms: SearchTerms, pages: List<Page>, imagePrice: Double?, opt: SearchOptions,
                startMs: Long = System.currentTimeMillis()): SearchResult {
        val start = startMs
        val usage = Usage()
        pages.forEach { p ->
            usage.note("${p.name}: " + when {
                p.full -> "${p.text.length} Zeichen"
                p.ok -> p.text.replace(Regex("\\s+"), " ").let { t ->
                    // 1.0.32: auch das ENDE der Seite (dort steht oft "nessun risultato" oder eine Robot-Pruefung)
                    "nur ${p.text.length} Zeichen: \"" + t.take(Config.PAGE_SNIPPET_CHARS) + "\" ... Ende: \"" +
                        t.takeLast(Config.PAGE_SNIPPET_CHARS) + "\""
                }
                else -> "leer/blockiert ${p.error}".trim()
            } + if (p.note.isNotEmpty()) " | ${p.note}" else "")
        }
        val good = pages.filter { it.ok }
        if (good.isEmpty())
            throw SearchException("Keine Shop-Seite ließ sich laden (Internet? Seiten blockiert?). " +
                "Probier SELBST SCHAUEN oder die KI-Websuche in den Einstellungen.", usage)
        val land = opt.countryName
        val zustand = when {
            opt.wantNew && opt.wantUsed -> "Neuware und gebrauchte Ware"
            opt.wantUsed -> "nur gebrauchte/generalüberholte Ware"
            else -> "nur Neuware"
        }
        val system = """
Du bist ein Preisvergleichs-Assistent für einen Käufer in $land. Ich schicke dir den sichtbaren Text von
Suchergebnis-Seiten (Preisvergleiche und Marktplätze), die mein Handy in $land geladen hat, dazu nummerierte Links
("[17] Linktext").
Lies daraus die Angebote für das gesuchte Produkt heraus, wie ein Mensch, der die Seite anschaut.

REGELN:
- Nur Angebote, die zum gesuchten Produkt passen. Kein Zubehör/Verbrauchsmaterial dafür, keine ganz anderen Produkte.
  Ist das Produkt nur als Art bekannt (keine Marke), nimm passende Produkte dieser Art mit "aehnlich": true.
  "aehnlich": false, wenn Modell/Typbezeichnung gleich ist (z.B. "Alpha2 25-40 180"), auch wenn der Hersteller im
  Angebot fehlt oder anders geschrieben ist. "aehnlich": true bei anderer Baugroesse/Serie, Nachbau ("kompatibel",
  "Ersatz fuer") und IMMER bei einem Zusatz im Modellnamen, der in der Suche fehlt (z.B. "GO", "N", "L", "PRO", "Plus",
  "Mini") - dann "hinweis" z.B. "Variante GO". Gleiche Angebote immer gleich einstufen, egal von welcher Seite.
  KEIN Zusatz sind: Farbe, Artikelnummer (z.B. 960-001559), Firmen-Ausfuehrung ("for Business", "705" bei MX Brio).
- Passt ein Angebot NICHT zum Produkt (andere Marke, anderes Geraet, Fremdmarke), dann lass es WEG - nie mit
  "passt nicht" im hinweis aufnehmen.
- Zubehör (Halterung, Hülle, Kabel, Ersatzteil, Gehäuse, Abdeckung) für das Produkt ist KEIN Angebot - weglassen.
- "stueck": Anzahl Stück in der Packung/im Angebot (z.B. "2er Pack", "Set da 4", "2 Stück" = 2), sonst 1.
  Eine andere Stückzahl als gesucht macht ein Angebot NICHT "aehnlich" - die App rechnet je Stück.
- Zustand: $zustand. Bei eBay keine laufenden Auktionen ("Sofort-Kaufen" ist ok); "verkaeufer": gewerblich/privat wenn erkennbar.
- Preis in Euro so wie angezeigt. "versand": Versandkosten nach $land, wenn auf der Seite steht (z.B. "spedizione gratuita" = 0,
  "+ 4,90 € spedizione", "Versand nach Italien"); sonst null. Bei amazon.de: Lieferung nach $land nur, wenn erkennbar.
- "link": NUR die Nummer des passenden Links zum Angebot (z.B. 17), KEINE Adresse schreiben. Passt keiner: 0.
- Halte alles knapp: "hinweis" je Angebot hoechstens 8 Woerter, oft leer. Keine Erklaerungen ausserhalb des JSON.
- "quelle": Name der Seite (z.B. Trovaprezzi, eBay.it); "shop": Händler, wenn genannt, sonst die Seite.
- Flohmärkte (second-hand.it, Subito.it, Kleinanzeigen, Facebook): "zustand" "gebraucht" (außer "neu"/"OVP" steht dabei),
  "verkaeufer" "privat" oder "gewerblich", "shop" = Ort des Verkäufers (z.B. "Gsies", "Bruneck (BZ)").
  second-hand.it und Subito Südtirol/Trentino: "versand" 0 und "lieferzeit" "Abholung in <Ort>", wenn kein Versand genannt.
  Kleinanzeigen (Deutschland): "versand" null, "hinweis" "Versand nach Italien nach Absprache".
  Gesuche ("Suche ...", "cerco ...") und Mietangebote sind KEINE Angebote. Platzhalterpreise (0 €, 1 €, 123 €, 1.234 €,
  99.999 €) nicht nehmen.
- Link: nimm bei jedem Angebot die Nummer des Links zum EINZELNEN Angebot (eBay "/itm/", Amazon "/dp/",
  Kleinanzeigen "/s-anzeige/", second-hand.it "/ad/"), nicht die Suchseite.
  ACHTUNG eBay: Wörter wie "Anzeige", "Sponsorizzato", "Gesponsert" (auch rückwärts geschrieben, z.B. "egieznA",
  "otazzirosnopS") sind Werbe-Kennzeichen, KEIN Händlername.
- Erfinde NIE Preise oder Shops - nur was im Text steht. Lieber weniger Angebote als falsche.
- "vertrauen": "ok" bei bekannten Shops, bei eBay und Amazon IMMER "ok" (Käuferschutz; fehlende Bewertung in der
  Trefferliste ist KEIN Grund); "pruefen" nur bei unbekannten Shops außerhalb der Marktplätze. Schreib bei eBay/Amazon
  nichts wie "Bewertung nicht sichtbar" in "hinweis".
- Aus JEDER Seite höchstens 3 Angebote: die 3 BILLIGSTEN passenden (Gesamtpreis mit Versand) - nicht die ersten,
  nicht die gesponserten. Hat eine Seite passende Treffer (auch nur ähnliche), nimm von ihr MINDESTENS das billigste -
  keine Seite mit Treffern weglassen.
- Geizhals-Produktseite: die Händler-Liste mit Preisen und Versand nach $land nehmen ("shop" = Name des Händlers
  genau wie dort, z.B. "computeruniverse.at", NIE "Geizhals Händler"). Geizhals ist eine Seite aus Österreich: die
  Versandkosten dort gelten für Österreich - "versand" NUR setzen, wenn ausdrücklich Italien dabeisteht, sonst null. Die App hat
  dort schon das passende Produkt geöffnet: diese Händler sind "aehnlich": false (außer der Produktname oben auf der
  Seite hat eine andere Baugröße/Serie als die Suche). Vergleiche nur im Kopf, schreib KEINEN Vergleich und keine Überlegungen auf.
  Insgesamt höchstens ${Config.EXTRACT_MAX_OFFERS}. "quelle" muss genau der Seitenname aus "=====" sein.
- REIHENFOLGE in "angebote": abwechselnd nach Seiten - zuerst von JEDER Seite das billigste, dann von jeder Seite das
  zweitbilligste, dann das drittbilligste. So kommt jede Seite vor.
- AliExpress: lange Lieferzeit (über 1 Woche) in "hinweis" mit "lange Lieferung" vermerken.
- In "hinweis" (oben) kurz, welche Seiten nichts brauchbares hatten (z.B. Robot-Prüfung).

Antworte NUR mit diesem JSON, beginne sofort mit {:
{"produkt":"genauer Produktname","hinweis":"","begriff_it":"","begriff_de":"",
 "angebote":[{"shop":"","quelle":"","preis":0,"versand":null,"lieferzeit":"","zustand":"neu","link":0,"hinweis":"",
 "vertrauen":"ok","verkaeufer":"","aehnlich":false,"stueck":1}]}
""".trim()
        val sb = StringBuilder()
        sb.append("Gesuchtes Produkt: ${terms.main}\n")
        if (terms.itTerm.isNotBlank()) sb.append("Suchbegriff italienisch: ${terms.itTerm}\n")
        if (terms.deTerm.isNotBlank()) sb.append("Suchbegriff deutsch: ${terms.deTerm}\n")
        if (terms.extra.isNotBlank()) sb.append(terms.extra).append("\n")
        // Links nummerieren: Claude schreibt nur die Nummer, die App setzt die Adresse ein (spart Tokens,
        // keine langen/kaputten Adressen mehr - 1.0.15 lief bei max_tokens ueber)
        val linkUrls = HashMap<Int, String>()
        val pageUrls = HashMap<String, String>()
        var nr = 0
        good.forEach { p ->
            pageUrls[p.name] = p.url
            sb.append("\n===== ${p.name} =====\n").append(p.text)
            val lines = p.links.lines().mapNotNull { ln ->
                val k = ln.lastIndexOf(" -> ")
                if (k <= 0) null else Pair(ln.substring(0, k).trim(), ln.substring(k + 4).trim())
            }.filter { it.second.startsWith("http") }
            if (lines.isNotEmpty()) {
                sb.append("\n--- Links ---\n")
                lines.forEach { (txt, u) ->
                    nr++
                    linkUrls[nr] = u
                    sb.append("[").append(nr).append("] ").append(txt).append("\n")
                }
            }
            sb.append("\n")
        }
        val body = JSONObject()
            .put("model", opt.model.id)
            .put("max_tokens", Config.EXTRACT_MAX_TOKENS)
            // 1.0.30: "temperature" entfernt - Haiku 5.5 lehnt es ab (Fehler 400 "deprecated")
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", sb.toString())))
        val resp = post(body, opt.key, usage)
        addUsage(resp, opt.model, usage)
        val text = textOf(resp)
        usage.note(String.format(java.util.Locale.GERMANY, "Auslesen: %s, %,d Tokens ein, %.3f \$",
            resp.optString("stop_reason"), usage.inTokens, usage.cost))
        usage.note("Antwort beginnt: \"" + text.replace(Regex("\\s+"), " ").take(Config.ANSWER_START_CHARS) + "\"")
        val json = extractJson(text) ?: repairJson(text)?.also {
            usage.note("Antwort war abgeschnitten (${resp.optString("stop_reason")}) - vollstaendige Angebote gerettet")
        } ?: run {
            usage.note("Keine Liste: " + text.takeLast(Config.DEBUG_TEXT_CHARS).ifBlank { "(kein Text)" })
            throw SearchException("Claude hat keine lesbare Liste geschickt. Details im Kosten-Protokoll.", usage)
        }
        if (resp.optString("stop_reason") == "max_tokens")
            usage.note("Antwort endet: \"" + text.replace(Regex("\\s+"), " ").takeLast(Config.ANSWER_START_CHARS) + "\"")
        val arr = json.optJSONArray("angebote") ?: JSONArray()
        val offers = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o ->
            // Link-Nummer -> Adresse (sonst Suchseite der Quelle)
            if (o.optString("url").isBlank()) {
                val n = o.optInt("link", 0)
                o.put("url", linkUrls[n] ?: pageUrls[o.optString("quelle")] ?: "")
            }
            // 1.0.35: Geizhals-Haendler-Links fuehrten auf leere Shopseiten (Galaxus) -> Geizhals-Produktseite
            // mit allen Haendlern oeffnen (dort funktionieren die Weiterleitungen)
            if (o.optString("quelle").equals("Geizhals", true) && !o.optString("url").contains("geizhals.", true))
                pageUrls["Geizhals"]?.let { o.put("url", it) }
            // eBay/Amazon: Kaeuferschutz -> nie "pruefen" (die Trefferliste zeigt keine Bewertungen)
            val src = o.optString("quelle"); val shp = o.optString("shop")
            if (Offer.isMarket(src) || Offer.isMarket(shp)) {
                o.put("vertrauen", "ok")
                // Haendlername steht nicht in der Trefferliste: kein "Haendler eBay", nur die Quelle
                if (shp.contains("ebay", true) || shp.contains("ändler", true) || shp.contains("andler", true)
                    || shp.contains("verkäufer", true) || shp.isBlank() || isAdWord(shp)) o.put("shop", src)
                val h = o.optString("hinweis")
                if (h.contains("Bewertung", true) || h.contains("unbekannt", true)) o.put("hinweis", "")
            }
            // 1.0.41: Geizhals-Versand gilt fuer Oesterreich ("Versand gratis" = innerhalb AT) -> unbekannt, ausser
            // Italien steht ausdruecklich dabei (BESTER war "Elektroshop Wagner AT 12,05 Versand gratis")
            if (src.equals("Geizhals", true) && !Regex("ital", RegexOption.IGNORE_CASE)
                    .containsMatchIn(o.optString("lieferzeit") + " " + o.optString("hinweis"))) o.put("versand", JSONObject.NULL)
            // 1.0.40: Geizhals ohne Haendlernamen ("Geizhals Händler") -> nur die Quelle zeigen
            if (src.equals("Geizhals", true) && (shp.contains("geizhals", true) || shp.contains("ändler", true) ||
                    shp.contains("andler", true))) o.put("shop", src)
            // 1.0.40: "Variante 705 for Business" / Farbe / Artikelnummer ist KEINE andere Variante (Claude hielt sich
            // nicht an die Regel) -> genau passend
            if (o.optBoolean("aehnlich", false) && sameVariant(o.optString("hinweis"))) {
                o.put("aehnlich", false); o.put("hinweis", "")
            }
            // 1.0.38: Claude nahm manchmal Angebote mit "passt nicht" auf (AliExpress Fremdmarke) -> weg
            if (Regex("passt nicht|nicht passend|falsches produkt|non corrisponde", RegexOption.IGNORE_CASE)
                    .containsMatchIn(o.optString("hinweis"))) return@let null
            // 1.0.42: Zubehoer rutschte durch ("Halterung fuer Shelly-Relais, kein Relais") -> weg
            if (isAccessory(o.optString("hinweis"))) return@let null
            Offer.from(o)
        } }
            // Doppelte (gleicher Shop, gleicher Gesamtpreis, z.B. AliExpress ueber Trovaprezzi und direkt):
            // das direkte Angebot behalten
            .sortedBy { if (it.source.equals(it.shop, true)) 0 else 1 }
            // eBay.it und eBay.de zeigen oft dasselbe Angebot: gleiche Artikelnummer oder gleicher Preis = doppelt (1.0.20)
            .distinctBy { o ->
                val itm = Regex("/itm/(?:[^/?]*/)?(\\d{9,})").find(o.url)?.groupValues?.get(1)
                when {
                    itm != null -> "ebay-itm|$itm"
                    o.source.startsWith("ebay", true) && o.shop.startsWith("ebay", true) -> "ebay|" + Math.round(o.total * 100)
                    else -> o.shop.lowercase().replace(Regex("[^a-z0-9]"), "") + "|" + Math.round(o.total * 100)
                }
            }
            // 1.0.40: je Stueck sortieren (gleich wie Gesamtpreis, wenn alles Einzelstuecke sind)
            .sortedWith(compareBy<Offer>({ it.shipping == null }, { it.perPiece }))
        // 1.0.37: Angebote je Seite ins Protokoll; volle Seite ohne Angebot markieren (z.B. Amazon.it bei MX Brio fehlte:
        // war die Seite leer oder hat Claude die Treffer nicht genommen?)
        usage.note("Angebote je Seite: " + pages.joinToString(", ") { p ->
            val n = offers.count { it.source.equals(p.name, true) }
            p.name + " " + n + if (n == 0 && p.full) " (Seite voll, ${p.text.length} Zeichen, KEIN Angebot genommen)" else ""
        })
        val secs = ((System.currentTimeMillis() - start) / 1000).toInt()
        return SearchResult(json.optString("produkt").ifBlank { terms.main }, offers, json.optString("hinweis"),
            usage, secs, imagePrice, terms.termIt, terms.termDe,
            // Haken auch bei kurzer Seite, wenn sie ein Angebot geliefert hat (z.B. Geizhals mit 1 Treffer)
            pages.map { p -> Pair(p.name, p.full || offers.any { it.source.equals(p.name, true) }) })
    }

    private fun search(terms: SearchTerms, opt: SearchOptions, newTools: Boolean, usage: Usage): JSONObject {
        usage.note("Werkzeuge: " + (if (newTools) "neu (mit Filterung)" else "Grundversion") + ", Modell ${opt.model.id}")
        val tools = JSONArray().put(searchTool(opt, newTools)).put(fetchTool(newTools))
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", userPrompt(terms, opt)))
        var last: JSONObject? = null
        var rounds = 0
        while (rounds < Config.MAX_ROUNDS) {
            rounds++
            val body = JSONObject()
                .put("model", opt.model.id)
                .put("max_tokens", Config.MAX_TOKENS)
                .put("system", systemPrompt(opt))
                .put("messages", messages)
                .put("tools", tools)
            val before = usage.cost
            val resp = post(body, opt.key, usage)
            addUsage(resp, opt.model, usage)
            last = resp
            val stop = resp.optString("stop_reason")
            usage.note(String.format(java.util.Locale.GERMANY, "Runde %d: %s, %s, %.3f \$", rounds, stop,
                toolCount(resp), usage.cost - before))
            if (stop == "pause_turn") {
                // Lange Suche: Antwort unveraendert zurueckgeben, dann macht Claude weiter
                messages.put(JSONObject().put("role", "assistant").put("content", resp.optJSONArray("content") ?: JSONArray()))
                continue
            }
            break
        }
        val text = textOf(last)
        extractJson(text)?.let { return it }

        // Rettung: keine Liste -> einmal nachfragen, ohne neue Suche (Werkzeuge gesperrt)
        usage.note("Keine Liste. Letzte Worte: " + text.takeLast(Config.DEBUG_TEXT_CHARS).ifBlank { "(kein Text)" })
        last?.optJSONArray("content")?.let { c ->
            if (c.length() > 0) messages.put(JSONObject().put("role", "assistant").put("content", c))
        }
        messages.put(JSONObject().put("role", "user").put("content",
            "Keine weiteren Suchen. Gib jetzt NUR das JSON mit allen Angeboten aus, die du bisher gefunden hast " +
                "(auch wenn es wenige sind oder Versand fehlt). Kein Text davor oder danach."))
        val body = JSONObject()
            .put("model", opt.model.id)
            .put("max_tokens", Config.MAX_TOKENS)
            .put("system", systemPrompt(opt))
            .put("messages", messages)
            .put("tools", tools)
            .put("tool_choice", JSONObject().put("type", "none"))
        val before = usage.cost
        val resp = try {
            post(body, opt.key, usage)
        } catch (e: SearchException) {
            usage.note("Rettung fehlgeschlagen: ${e.message}")
            throw SearchException("Claude hat keine lesbare Liste geschickt (Rettung ging auch nicht).", usage)
        }
        addUsage(resp, opt.model, usage)
        val text2 = textOf(resp)
        usage.note(String.format(java.util.Locale.GERMANY, "Rettung: %s, %.3f \$", resp.optString("stop_reason"),
            usage.cost - before))
        return extractJson(text2) ?: run {
            usage.note("Rettung ohne Liste: " + text2.takeLast(Config.DEBUG_TEXT_CHARS).ifBlank { "(kein Text)" })
            throw SearchException("Claude hat keine lesbare Liste geschickt. Details im Kosten-Protokoll (Einstellungen).", usage)
        }
    }

    /** Wie viele Suchen/Seitenabrufe in dieser Antwort stecken (fuer das Protokoll). */
    private fun toolCount(resp: JSONObject): String {
        val c = resp.optJSONArray("content") ?: return "0 Werkzeuge"
        var ws = 0
        var wf = 0
        for (i in 0 until c.length()) {
            val b = c.optJSONObject(i) ?: continue
            if (b.optString("type") == "server_tool_use") {
                when (b.optString("name")) {
                    "web_search" -> ws++
                    "web_fetch" -> wf++
                }
            }
        }
        return "$ws Suchen, $wf Seiten"
    }

    private fun searchTool(opt: SearchOptions, newTools: Boolean): JSONObject {
        val loc = JSONObject().put("type", "approximate").put("country", opt.countryCode)
        if (opt.countryCode == "IT") loc.put("city", Config.DEFAULT_CITY).put("region", Config.DEFAULT_REGION)
        return JSONObject()
            .put("type", if (newTools) Config.WEB_SEARCH_TOOL_NEW else Config.WEB_SEARCH_TOOL)
            .put("name", "web_search")
            .put("max_uses", opt.maxSearches)
            .put("user_location", loc)
    }

    private fun fetchTool(newTools: Boolean): JSONObject = JSONObject()
        .put("type", if (newTools) Config.WEB_FETCH_TOOL_NEW else Config.WEB_FETCH_TOOL)
        .put("name", "web_fetch")
        .put("max_uses", Config.MAX_FETCHES)
        .put("max_content_tokens", Config.FETCH_MAX_TOKENS)

    private fun systemPrompt(opt: SearchOptions): String {
        val land = opt.countryName
        val zustand = when {
            opt.wantNew && opt.wantUsed -> "Neuware und gebrauchte/generalüberholte Ware"
            opt.wantUsed -> "nur gebrauchte oder generalüberholte Ware"
            else -> "nur Neuware"
        }
        val shops = if (opt.onlyLocal) "Nur Shops mit Sitz in $land." else "Shops aus ganz Europa, wenn sie nach $land liefern."
        return """
Du bist ein Preisvergleichs-Assistent für einen Käufer in $land.

VORGEHEN:
1. Öffne mit web_fetch ZUERST die Such-Links aus meiner Nachricht (Preisvergleiche und Marktplätze). Dort stehen echte
   Angebote mit Preisen. Nimm die passenden günstigsten Treffer daraus.
2. Ergänze mit web_search (Marke + Modell, deutsch UND italienisch, auch "site:amazon.it", "site:ebay.it" usw.).
3. Öffne die Seiten der günstigsten Kandidaten mit web_fetch und lies Preis, Versandkosten nach $land und Lieferzeit ab.
   Bei amazon.de/amazon.at prüfe ausdrücklich, ob nach $land geliefert wird und was der Versand kostet.
Gibt eine Seite nichts her (blockiert, leer), mach mit der nächsten weiter - nicht aufgeben.

REGELN:
- Genau dasselbe Produkt bzw. Modell. Kein Zubehör, keine anderen Sets/Varianten. Abweichungen in "hinweis".
- Ist keine Marke/kein Modell bekannt: nach der Produktart suchen und die günstigsten passenden Produkte mit
  "aehnlich": true liefern (nur echte Produkte dieser Art, kein Zubehör/Verbrauchsmaterial dafür).
- Zustand: $zustand.
- $shops Nur Angebote, die nach $land liefern.
- Preise in Euro inklusive MwSt. "versand": Versandkosten nach $land; nur wenn wirklich nicht zu finden: null.
- Erfinde NIE Preise, Shops oder Links. Nimm nur, was du auf den Seiten bzw. in den Suchergebnissen gelesen hast.
- "url": die Seite des Angebots (oder die Vergleichsseite).
- Bei eBay nur "Sofort-Kaufen", keine laufenden Auktionen; "verkaeufer": "gewerblich" oder "privat".
- FAKE-SHOP-SCHUTZ: verdächtige Shops weglassen (Preis weit unter allen anderen, kein Impressum, ganz neue Domain,
  Warnungen im Netz). "vertrauen": "ok" bei bekannten Shops/Marktplätzen oder mit Gütesiegel/Bewertungen,
  "pruefen" bei unbekannten Shops.
- Höchstens 12 Angebote, je Shop das günstigste (amazon.it und amazon.de zählen getrennt).
- "begriff_it"/"begriff_de": die Suchbegriffe, mit denen man das Produkt in italienischen/deutschen Shops am besten findet.

Antworte am Ende NUR mit diesem JSON, ohne Text davor oder danach:
{"produkt":"genauer Produktname","hinweis":"kurzer Hinweis auf Deutsch oder leer","begriff_it":"","begriff_de":"",
 "angebote":[{"shop":"Shopname","quelle":"z.B. Trovaprezzi, Idealo, eBay oder Shop direkt",
 "preis":89.90,"versand":0,"lieferzeit":"2-3 Tage","zustand":"neu","url":"https://...","hinweis":"",
 "vertrauen":"ok","verkaeufer":"","aehnlich":false,"stueck":1}]}
""".trim()
    }

    /** Die Such-Links stehen in der Nutzer-Nachricht, damit Claude sie mit web_fetch oeffnen darf. */
    private fun userPrompt(t: SearchTerms, opt: SearchOptions): String {
        val sb = StringBuilder()
        if (t.main.contains("http://") || t.main.contains("https://"))
            sb.append("Dieses Produkt wurde mir aus einer App geteilt (Titel und/oder Link):\n${t.main}\n")
        else sb.append("Produkt: ${t.main}\n")
        if (t.itTerm.isNotBlank()) sb.append("Suchbegriff italienisch: ${t.itTerm}\n")
        if (t.deTerm.isNotBlank()) sb.append("Suchbegriff deutsch: ${t.deTerm}\n")
        if (t.extra.isNotBlank()) sb.append(t.extra).append('\n')
        sb.append("\nSuche die günstigsten Angebote mit Lieferung nach ${opt.countryName}.\n\nSuch-Links zum Öffnen:\n")
        ShopLinks.forSearch(t.termIt, t.termDe, t.kind).forEach { sb.append("- ${it.name}: ${it.url}\n") }
        return sb.toString()
    }

    /**
     * Bei Netzfehler (Server nicht gefunden / keine Verbindung) einmal nach kurzer Pause neu versuchen.
     * 1.0.23: JEDER Aufruf ohne "Nachdenken" (thinking disabled) - Haiku 5.5 hatte beim Auslesen alle 12.000 Tokens
     * im versteckten Denk-Block verbraucht, Antwort leer. Lehnt die API den Schalter ab (400 mit "thinking"),
     * einmal ohne ihn.
     */
    private fun post(body: JSONObject, key: String, usage: Usage): JSONObject {
        if (!body.has("thinking")) body.put("thinking", JSONObject().put("type", "disabled"))
        // 1.0.30: lehnt die API einen Zusatz-Schalter ab (thinking, temperature, top_p ...), ihn weglassen und neu
        var tries = 0
        while (true) {
            try {
                return postNet(body, key, usage)
            } catch (e: SearchException) {
                val msg = e.message ?: ""
                val bad = listOf("thinking", "temperature", "top_p", "top_k").firstOrNull {
                    body.has(it) && msg.contains(it, true)
                }
                if (e.code != 400 || bad == null || tries >= 3) throw e
                tries++
                usage.note("API lehnt '$bad' ab - ohne: " + msg.take(80))
                body.remove(bad)
                if (bad == "thinking" && body.optInt("max_tokens") == Config.TERMS_MAX_TOKENS)
                    body.put("max_tokens", Config.TERMS_MAX_TOKENS_FALLBACK)
            }
        }
    }

    private fun postNet(body: JSONObject, key: String, usage: Usage): JSONObject {
        return try {
            postOnce(body, key, usage)
        } catch (e: NetRetry) {
            usage.note("Netzfehler (${e.message}) - neuer Versuch in ${Config.NET_RETRY_MS / 1000} s")
            Thread.sleep(Config.NET_RETRY_MS)
            try {
                postOnce(body, key, usage)
            } catch (e2: NetRetry) {
                throw SearchException("Kein Internet (Server nicht gefunden).", usage)
            }
        }
    }

    private class NetRetry(msg: String) : Exception(msg)

    private fun postOnce(body: JSONObject, key: String, usage: Usage): JSONObject {
        val con = try {
            (URL(Config.API_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = Config.CONNECT_TIMEOUT_MS
                readTimeout = Config.READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("content-type", "application/json")
                setRequestProperty("x-api-key", key)
                setRequestProperty("anthropic-version", Config.API_VERSION)
            }
        } catch (e: Exception) {
            throw SearchException("Verbindung nicht möglich: ${e.javaClass.simpleName}", usage)
        }
        try {
            OutputStreamWriter(con.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = con.responseCode
            val stream = if (code in 200..299) con.inputStream else con.errorStream
            val txt = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code in 200..299) return JSONObject(txt)
            val apiMsg = try {
                JSONObject(txt).optJSONObject("error")?.optString("message") ?: ""
            } catch (_: Exception) {
                ""
            }
            throw SearchException(errorText(code, apiMsg), usage, code)
        } catch (e: SearchException) {
            throw e
        } catch (e: UnknownHostException) {
            throw NetRetry("Server nicht gefunden")
        } catch (e: java.net.ConnectException) {
            throw NetRetry("keine Verbindung")
        } catch (e: SocketTimeoutException) {
            throw SearchException("Zeitüberschreitung - Claude hat zu lange gebraucht. Bitte nochmal.", usage)
        } catch (e: Exception) {
            throw SearchException("Fehler: ${e.javaClass.simpleName} ${e.message ?: ""}".trim(), usage)
        } finally {
            con.disconnect()
        }
    }

    private fun errorText(code: Int, apiMsg: String): String {
        val m = apiMsg.lowercase()
        return when {
            code == 401 -> "API-Schlüssel ungültig. Bitte in den Einstellungen prüfen."
            code == 403 -> "Kein Zugriff mit diesem Schlüssel ($apiMsg)."
            m.contains("credit balance") -> "Guthaben in der Claude Console ist aufgebraucht. Bitte aufladen."
            code == 429 -> "Zu viele Anfragen. Bitte kurz warten."
            code == 529 || code == 503 -> "Claude ist gerade überlastet. Bitte gleich nochmal."
            code == 404 -> "Modell nicht gefunden ($apiMsg). Anderes Modell in den Einstellungen wählen."
            else -> "Fehler $code: ${apiMsg.ifBlank { "unbekannt" }}"
        }
    }

    /** Tokens und Websuchen aus der Antwort zaehlen und Kosten berechnen. */
    private fun addUsage(resp: JSONObject, model: Config.Model, usage: Usage) {
        val u = resp.optJSONObject("usage") ?: return
        val input = u.optLong("input_tokens") + u.optLong("cache_creation_input_tokens") + u.optLong("cache_read_input_tokens")
        val output = u.optLong("output_tokens")
        val ws = u.optJSONObject("server_tool_use")?.optInt("web_search_requests") ?: 0
        var inP = model.inPerM
        var outP = model.outPerM
        if (model.id.contains("haiku") && input > Config.HAIKU_LONG_LIMIT) {
            inP = Config.HAIKU_LONG_IN
            outP = Config.HAIKU_LONG_OUT
        }
        usage.inTokens += input
        usage.outTokens += output
        usage.webSearches += ws
        usage.cost += input * inP / 1_000_000.0 + output * outP / 1_000_000.0 + ws * Config.PRICE_PER_WEB_SEARCH
    }

    private fun textOf(resp: JSONObject?): String {
        val content = resp?.optJSONArray("content") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val b = content.optJSONObject(i) ?: continue
            if (b.optString("type") == "text") sb.append(b.optString("text"))
        }
        return sb.toString()
    }

    /** JSON aus dem Text holen (auch wenn Claude doch etwas davor schreibt oder ```json benutzt). */
    fun extractJson(text: String): JSONObject? {
        val fence = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?\\})\\s*```").findAll(text).lastOrNull()
        if (fence != null) {
            try { return JSONObject(fence.groupValues[1]) } catch (_: Exception) { }
        }
        // Letztes Objekt mit "angebote" suchen
        val key = text.lastIndexOf("\"angebote\"")
        if (key >= 0) {
            var startIdx = text.lastIndexOf('{', key)
            while (startIdx >= 0) {
                val end = matchingBrace(text, startIdx)
                if (end > key) {
                    try { return JSONObject(text.substring(startIdx, end + 1)) } catch (_: Exception) { }
                }
                startIdx = if (startIdx > 0) text.lastIndexOf('{', startIdx - 1) else -1
            }
        }
        val a = text.indexOf('{')
        val b = text.lastIndexOf('}')
        if (a >= 0 && b > a) {
            try { return JSONObject(text.substring(a, b + 1)) } catch (_: Exception) { }
        }
        return null
    }

    /**
     * Abgeschnittenes JSON retten (max_tokens erreicht): alles bis zum letzten vollstaendigen Angebot nehmen
     * und die Klammern schliessen.
     */
    fun repairJson(text: String): JSONObject? {
        val start = text.indexOf('{')
        val arr = text.indexOf("\"angebote\"")
        if (start < 0 || arr < 0) return null
        val open = text.indexOf('[', arr)
        if (open < 0) return null
        var lastEnd = -1
        var i = open + 1
        while (i < text.length) {
            val b = text.indexOf('{', i)
            if (b < 0) break
            val e = matchingBrace(text, b)
            if (e < 0) break
            lastEnd = e
            i = e + 1
        }
        val head = text.substring(start, open + 1)
        val body = if (lastEnd > 0) text.substring(open + 1, lastEnd + 1) else ""
        return try {
            JSONObject("$head$body]}")
        } catch (_: Exception) {
            null
        }
    }

    private fun matchingBrace(s: String, open: Int): Int {
        var depth = 0
        var inStr = false
        var esc = false
        for (i in open until s.length) {
            val ch = s[i]
            if (inStr) {
                if (esc) esc = false
                else if (ch == '\\') esc = true
                else if (ch == '"') inStr = false
                continue
            }
            when (ch) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return i }
            }
        }
        return -1
    }

    /** Schluessel pruefen: kleinste Anfrage ohne Websuche (kostet Bruchteile eines Cents). */
    fun test(key: String, model: Config.Model): Usage {
        val usage = Usage()
        val body = JSONObject().put("model", model.id).put("max_tokens", 5)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Sag nur: OK")))
        val resp = post(body, key, usage)
        addUsage(resp, model, usage)
        return usage
    }
}
