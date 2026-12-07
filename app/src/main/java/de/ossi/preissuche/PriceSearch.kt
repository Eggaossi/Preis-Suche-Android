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
) {
    val total: Double get() = price + (shipping ?: 0.0)
    val doubtful: Boolean get() = trust.equals("pruefen", true) || trust.equals("prüfen", true)

    fun toJson(): JSONObject = JSONObject().put("shop", shop).put("quelle", source).put("preis", price)
        .put("versand", shipping ?: JSONObject.NULL).put("lieferzeit", delivery).put("zustand", condition)
        .put("url", url).put("hinweis", note).put("vertrauen", trust).put("verkaeufer", seller).put("aehnlich", similar)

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
            )
        }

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
class Usage(var inTokens: Long = 0, var outTokens: Long = 0, var webSearches: Int = 0, var cost: Double = 0.0)

class SearchResult(
    val product: String,
    val offers: List<Offer>,
    val hint: String,
    val usage: Usage,
    val seconds: Int,
    /** Preis, der nur auf dem Screenshot/Foto stand (nicht im Netz bestaetigt) - nur zum Vergleich. */
    val imagePrice: Double? = null,
) {
    fun toJson(): String = JSONObject().put("produkt", product).put("hinweis", hint)
        .put("preis_bild", imagePrice ?: JSONObject.NULL)
        .put("angebote", JSONArray().apply { offers.forEach { put(it.toJson()) } })
        .put("in", usage.inTokens).put("out", usage.outTokens).put("ws", usage.webSearches).put("c", usage.cost)
        .put("s", seconds).toString()

    companion object {
        fun fromJson(s: String): SearchResult? = try {
            val o = JSONObject(s)
            val a = o.optJSONArray("angebote") ?: JSONArray()
            SearchResult(o.optString("produkt"), (0 until a.length()).mapNotNull { Offer.from(a.getJSONObject(it)) },
                o.optString("hinweis"), Usage(o.optLong("in"), o.optLong("out"), o.optInt("ws"), o.optDouble("c", 0.0)),
                o.optInt("s"), Offer.num(o.opt("preis_bild")))
        } catch (_: Exception) {
            null
        }
    }
}

/** Fehler mit dem bis dahin angefallenen Verbrauch (der kostet trotzdem). */
class SearchException(msg: String, val usage: Usage) : Exception(msg)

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
)

/** Preissuche ueber die Claude API mit Websuche. Claude antwortet am Ende mit JSON. */
object PriceSearch {

    /** imageJpegB64: Screenshot/Foto als JPEG in Base64 (oder null). */
    fun run(query: String, imageJpegB64: String?, opt: SearchOptions): SearchResult {
        val start = System.currentTimeMillis()
        val usage = Usage()
        // Bild: zuerst Sonnet erkennen lassen (ohne Websuche), dann sucht Haiku nur mit Text
        var rec: Recognition? = null
        val content: String = if (imageJpegB64 == null) userPrompt(query, opt) else {
            val r = recognize(imageJpegB64, query, opt.key, usage)
            rec = r
            recognizedPrompt(r, query, opt)
        }
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
        var last: JSONObject? = null
        for (round in 1..Config.MAX_ROUNDS) {
            val body = JSONObject()
                .put("model", opt.model.id)
                .put("max_tokens", Config.MAX_TOKENS)
                .put("system", systemPrompt(opt))
                .put("messages", messages)
                .put("tools", JSONArray().put(tool(opt)).put(fetchTool()))
            val resp = post(body, opt.key, usage)
            addUsage(resp, opt.model, usage)
            last = resp
            if (resp.optString("stop_reason") == "pause_turn") {
                // Lange Suche: Antwort unveraendert zurueckgeben, dann macht Claude weiter
                messages.put(JSONObject().put("role", "assistant").put("content", resp.optJSONArray("content") ?: JSONArray()))
                continue
            }
            break
        }
        val text = textOf(last)
        val json = extractJson(text)
            ?: throw SearchException("Claude hat keine lesbare Liste geschickt. Bitte nochmal suchen oder genauer eingeben.", usage)
        val arr = json.optJSONArray("angebote") ?: JSONArray()
        val offers = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> Offer.from(o) } }
            .sortedWith(compareBy<Offer>({ it.shipping == null }, { it.total }))
        val secs = ((System.currentTimeMillis() - start) / 1000).toInt()
        val product = json.optString("produkt").ifBlank { rec?.name ?: query }
        val hint = listOfNotNull(rec?.let { if (!it.sure) "Bild nicht eindeutig erkannt." else null },
            json.optString("hinweis").takeIf { it.isNotBlank() }).joinToString(" ")
        return SearchResult(product, offers, hint, usage, secs, rec?.imagePrice ?: Offer.num(json.opt("preis_bild")))
    }

    /** Was Sonnet auf dem Bild erkannt hat. */
    class Recognition(
        val name: String,
        val brand: String,
        val model: String,
        val typeDe: String,
        val typeIt: String,
        val features: String,
        val sure: Boolean,
        val imagePrice: Double?,
    )

    private fun recognize(img: String, query: String, key: String, usage: Usage): Recognition {
        val m = Config.RECOGNIZE_MODEL
        val extra = if (query.isNotBlank()) "Zusatz von mir: $query" else ""
        val prompt = """
Auf dem Bild (Foto oder Screenshot) ist ein Produkt, das ich günstig kaufen möchte.
$extra
Erkenne es so genau wie möglich: Marke, Modell/Artikelnummer (Text auf dem Bild, Etikett, Verpackung, Form, typische Merkmale).
Ist keine Marke zu sehen, beschreibe die Produktart genau (wofür, Größe/Maße geschätzt, Material, besondere Merkmale),
damit man ähnliche Produkte findet. Ein Preis auf dem Bild nur in "preis_bild".
Antworte NUR mit JSON:
{"produkt":"bester Suchname","marke":"","modell":"","art_de":"Produktart auf Deutsch","art_it":"Produktart auf Italienisch",
 "merkmale":"kurz","sicher":true,"preis_bild":null}
""".trim()
        val body = JSONObject().put("model", m.id).put("max_tokens", Config.RECOGNIZE_MAX_TOKENS)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray()
                .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64")
                    .put("media_type", "image/jpeg").put("data", img)))
                .put(JSONObject().put("type", "text").put("text", prompt)))))
        val resp = post(body, key, usage)
        addUsage(resp, m, usage)
        val j = extractJson(textOf(resp)) ?: JSONObject()
        return Recognition(
            name = j.optString("produkt").ifBlank { query.ifBlank { "Produkt auf dem Bild" } },
            brand = j.optString("marke"),
            model = j.optString("modell"),
            typeDe = j.optString("art_de"),
            typeIt = j.optString("art_it"),
            features = j.optString("merkmale"),
            sure = j.optBoolean("sicher", false),
            imagePrice = Offer.num(j.opt("preis_bild")),
        )
    }

    private fun recognizedPrompt(r: Recognition, query: String, opt: SearchOptions): String {
        val sb = StringBuilder("Produkt (von einem Foto erkannt): ${r.name}\n")
        if (r.brand.isNotBlank()) sb.append("Marke: ${r.brand}\n")
        if (r.model.isNotBlank()) sb.append("Modell/Artikelnummer: ${r.model}\n")
        if (r.typeDe.isNotBlank()) sb.append("Produktart deutsch: ${r.typeDe}\n")
        if (r.typeIt.isNotBlank()) sb.append("Produktart italienisch: ${r.typeIt}\n")
        if (r.features.isNotBlank()) sb.append("Merkmale: ${r.features}\n")
        if (query.isNotBlank()) sb.append("Zusatz von mir: $query\n")
        sb.append("\nSuche die günstigsten Angebote mit Lieferung nach ${opt.countryName}.")
        if (r.brand.isBlank() || r.model.isBlank() || !r.sure)
            sb.append(" Marke/Modell sind nicht sicher bekannt: suche nach der Produktart und zeige die günstigsten " +
                "passenden Produkte mit \"aehnlich\": true.")
        return sb.toString()
    }

    private fun tool(opt: SearchOptions): JSONObject {
        val loc = JSONObject().put("type", "approximate").put("country", opt.countryCode)
        if (opt.countryCode == "IT") loc.put("city", Config.DEFAULT_CITY).put("region", Config.DEFAULT_REGION)
        return JSONObject()
            .put("type", Config.WEB_SEARCH_TOOL)
            .put("name", "web_search")
            .put("max_uses", opt.maxSearches)
            .put("user_location", loc)
    }

    private fun fetchTool(): JSONObject = JSONObject()
        .put("type", Config.WEB_FETCH_TOOL)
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
Suche mit der Websuche aktuelle Angebote für das genannte Produkt. Nutze Preisvergleichsseiten
(z.B. trovaprezzi.it, idealo.it, idealo.de, geizhals.at, geizhals.de, google shopping) und große Shops.
SUCHBEGRIFFE: Suche mit Marke + Modellnummer UND mit dem Produktnamen in der jeweiligen Landessprache:
italienisch für .it-Seiten (z.B. "levigatrice manuale wolfcraft 2891000"), deutsch für .de/.at-Seiten.
Mache immer auch gezielte Suchen nur auf den Marktplätzen, z.B. "<Begriff italienisch> site:amazon.it",
"<Begriff deutsch> site:amazon.de", "<Begriff italienisch> site:ebay.it", "<Begriff deutsch> site:ebay.de".
Amazon.de ist mit Versand oft billiger als Amazon.it.

Regeln:
- Genau dasselbe Produkt bzw. Modell. Kein Zubehör, keine anderen Sets/Varianten. Weicht ein Angebot ab (z.B. ohne Akku), schreibe das in "hinweis".
- Ist keine Marke/kein Modell bekannt: NICHT aufgeben, sondern nach der Produktart suchen (deutsch und italienisch)
  und die günstigsten passenden Produkte mit "aehnlich": true liefern. Bei genau passenden Angeboten "aehnlich": false.
- Zustand: $zustand.
- $shops Nur Angebote, die nach $land liefern.
- Preise in Euro inklusive MwSt. Versandkosten nach $land sind PFLICHT für einen fairen Vergleich:
  Öffne mit web_fetch die Angebotsseiten der günstigsten Kandidaten (zuerst die billigsten) und lies dort
  Preis, Versandkosten nach $land und Lieferzeit ab. Bei amazon.de/amazon.at prüfe ausdrücklich, ob nach
  $land geliefert wird und was der Versand dorthin kostet (kleine Artikel haben oft hohe Auslandsversandkosten).
  Nur wenn die Versandkosten wirklich nicht zu finden sind: "versand": null.
- Ein Preis, der NUR auf dem mitgeschickten Bild steht, ist KEIN Angebot. Trage ihn nur in "preis_bild" ein.
  Jedes Angebot muss im Netz gefunden und bestätigt sein.
- Erfinde NIE Preise, Shops oder Links. Nimm nur, was in den Suchergebnissen steht. Lieber weniger Angebote als falsche.
- "url": die Seite des Angebots oder der Vergleichsseite aus den Suchergebnissen.
- Bei eBay nur "Sofort-Kaufen", keine laufenden Auktionen. Gib bei eBay "verkaeufer" an: "gewerblich" oder "privat".
- FAKE-SHOP-SCHUTZ: Lass Shops weg, die verdächtig sind (Preis weit unter allen anderen, kein Impressum,
  ganz neue Domain, Warnungen im Netz, z.B. Watchlist Internet oder Verbraucherzentrale).
  "vertrauen": "ok" bei bekannten Shops/Marktplätzen oder Shops mit Gütesiegel (Trusted Shops, Trustpilot,
  eKomi, idealo-Bewertungen); "pruefen" bei unbekannten Shops ohne solche Hinweise. Grund kurz in "hinweis".
- Höchstens 12 Angebote, je Shop nur das günstigste (amazon.it und amazon.de zählen als verschiedene Shops).
- Mach nicht mehr Websuchen und Seitenabrufe als nötig.

Antworte am Ende NUR mit diesem JSON, ohne Text davor oder danach:
{"produkt":"genauer Produktname","hinweis":"kurzer Hinweis auf Deutsch oder leer","preis_bild":null,
 "angebote":[{"shop":"Shopname","quelle":"z.B. Idealo, Trovaprezzi, Geizhals oder Shop direkt",
 "preis":89.90,"versand":0,"lieferzeit":"2-3 Tage","zustand":"neu","url":"https://...","hinweis":"",
 "vertrauen":"ok","verkaeufer":"","aehnlich":false}]}
""".trim()
    }

    private fun imagePrompt(query: String, opt: SearchOptions): String =
        "Auf diesem Bild (Screenshot oder Foto) ist ein Produkt zu sehen. Erkenne Marke und genaues Modell " +
            "(Text auf dem Bild, Verpackung, Typenschild) und suche dann die günstigsten Angebote mit Lieferung nach " +
            "${opt.countryName}." + (if (query.isNotBlank()) "\nZusatz von mir: $query" else "") +
            "\nSteht auf dem Bild ein Preis, trage ihn nur in \"preis_bild\" ein (nicht als Angebot)." +
            "\nWenn du das Produkt nicht sicher erkennst, schreibe das in \"hinweis\" und suche nach der besten Vermutung."

    private fun userPrompt(query: String, opt: SearchOptions): String =
        if (query.contains("http://") || query.contains("https://"))
            "Dieses Produkt wurde mir aus einer App geteilt (Titel und/oder Link):\n$query\n\n" +
                "Finde heraus, welches Produkt das ist, und suche die günstigsten Angebote mit Lieferung nach ${opt.countryName}."
        else
            "Produkt: $query\n\nSuche die günstigsten Angebote mit Lieferung nach ${opt.countryName}."

    private fun post(body: JSONObject, key: String, usage: Usage): JSONObject {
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
            throw SearchException(errorText(code, apiMsg), usage)
        } catch (e: SearchException) {
            throw e
        } catch (e: UnknownHostException) {
            throw SearchException("Kein Internet (Server nicht gefunden).", usage)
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
