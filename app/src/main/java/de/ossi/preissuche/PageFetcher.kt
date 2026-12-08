package de.ossi.preissuche

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject

/** Eine geladene Seite: sichtbarer Text + Links (Text -> Adresse). */
class Page(val name: String, val url: String, val text: String, val links: String, val error: String = "") {
    /** 1.0.31: Zusatz fuer das Protokoll (z.B. Geizhals: welches Produkt angesprungen wurde) */
    var note: String = ""
    val ok: Boolean get() = text.length > 200
    /** Echte Trefferliste (kurze Seiten sind meist Robot-Pruefung, Cookie-Abfrage oder "keine Ergebnisse"). */
    val full: Boolean get() = text.length >= Config.PAGE_FULL_CHARS
}

/**
 * Laedt die Suchseiten der Shops AUF DEM HANDY (unsichtbare WebViews, wie ein normaler Browser aus Italien)
 * und holt den sichtbaren Text. Die Shops blockieren Abrufe von Anthropics Servern, das Handy aber nicht.
 * Es gibt keine festen Ausleseregeln: den Text liest danach Claude (geht nicht kaputt, wenn eine Seite anders aussieht).
 * Muss im Haupt-Thread benutzt werden; done kommt im Haupt-Thread.
 */
class PageFetcher(private val ctx: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val views = ArrayList<WebView>()

    @SuppressLint("SetJavaScriptEnabled")
    fun fetchAll(links: List<ShopLinks.Link>, js: String = JS, done: (List<Page>) -> Unit) {
        // Google: Cookie-Abfrage vorab mit "Alle ablehnen" beantworten (SOCS=CAI), sonst kommt nur die Abfrage-Seite
        try {
            val cm = android.webkit.CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setCookie("https://www.google.it", "SOCS=CAI; Domain=.google.it; Path=/; Secure")
        } catch (_: Exception) { }
        val results = arrayOfNulls<Page>(links.size)
        val notes = arrayOfNulls<String>(links.size)
        var open = links.size
        fun finish(i: Int, p: Page) {
            if (results[i] != null) return
            p.note = listOfNotNull(notes[i], p.note.ifBlank { null }).joinToString(" | ")
            results[i] = p
            open--
            if (open == 0) {
                destroy()
                done(results.map { it!! })
            }
        }
        links.forEachIndexed { i, l ->
            val wv = WebView(ctx)
            views.add(wv)
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.settings.loadsImagesAutomatically = false
            wv.settings.blockNetworkImage = true
            wv.settings.userAgentString = Config.BROWSER_UA
            // Offscreen in Handygroesse auslegen, damit die Seite die Handy-Ansicht liefert
            val w = (Config.PAGE_WIDTH_DP * ctx.resources.displayMetrics.density).toInt()
            val h = (Config.PAGE_HEIGHT_DP * ctx.resources.displayMetrics.density).toInt()
            wv.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            wv.layout(0, 0, w, h)
            var started = false
            var followed = false      // Geizhals: Produktseite wird geladen
            var afterFollow = false
            wv.webViewClient = object : WebViewClient() {
                // Nur http(s) laden: Spruenge in Apps (aliexpress://, intent://) sperren, Seite bleibt stehen
                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                    val sch = request.url.scheme ?: ""
                    return sch != "http" && sch != "https"
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (started) {
                        // 1.0.26: nach dem Sprung auf die Produktseite (follow) diese lesen
                        if (followed && !afterFollow) {
                            afterFollow = true
                            handler.postDelayed({ grab(view, i, l, js, ::finish) }, Config.PAGE_SETTLE_MS)
                        }
                        return
                    }
                    started = true
                    val fol = l.follow
                    if (fol != null) {
                        handler.postDelayed({
                            try {
                                view.evaluateJavascript(followJs(fol)) { raw ->
                                    val href = try { JSONArray("[$raw]").getString(0) } catch (_: Exception) { "" }
                                    if (href.startsWith("http")) {
                                        notes[i] = "Produkt geoeffnet: " + href.substringAfterLast('/').take(70)
                                        followed = true; view.loadUrl(href)
                                    } else {
                                        val n = href.removePrefix("x|").split('|')
                                        notes[i] = "kein Produkt-Link gefunden (" + n.getOrElse(0) { "?" } +
                                            " Links, Beispiel: " + n.getOrElse(1) { "-" }.take(70) + ")"
                                        grab(view, i, l, js, ::finish)
                                    }
                                }
                                            } catch (_: Exception) { notes[i] = "Sprung-Fehler"; grab(view, i, l, js, ::finish) }
                        }, l.waitMs ?: Config.PAGE_SETTLE_MS)
                        return
                    }
                    val fill = l.fill
                    if (fill != null) {
                        // Seite ohne Such-Adresse (second-hand.it): Begriff ins Suchfeld schreiben, "finden" druecken,
                        // dann warten, bis die Treffer da sind
                        handler.postDelayed({
                            try { view.evaluateJavascript(fillJs(fill), null) } catch (_: Exception) { }
                            handler.postDelayed({ grab(view, i, l, js, ::finish) }, Config.FILL_WAIT_MS)
                        }, Config.PAGE_SETTLE_MS)
                        return
                    }
                    // Seiten laden Preise oft per JavaScript nach: kurz warten, dann Text holen
                    if (l.scroll) {
                        // 1.0.24: nach unten scrollen (in 4 Schritten), damit nachgeladene Treffer kommen, dann lesen
                        handler.postDelayed({
                            // 1.0.33: zuerst Cookie-Abfrage ablehnen (nie annehmen), Ergebnis ins Protokoll
                            if (l.consent) try {
                                view.evaluateJavascript(CONSENT_JS) { raw ->
                                    notes[i] = "Cookies: " + (try { JSONArray("[$raw]").getString(0) } catch (_: Exception) { "?" })
                                }
                            } catch (_: Exception) { notes[i] = "Cookies: Fehler" }
                            handler.postDelayed({
                                try { view.evaluateJavascript(SCROLL_JS, null) } catch (_: Exception) { }
                                handler.postDelayed({ grab(view, i, l, js, ::finish) }, Config.SCROLL_WAIT_MS)
                            }, if (l.consent) CONSENT_WAIT_MS else 0L)
                        }, l.waitMs ?: Config.PAGE_SETTLE_MS)
                        return
                    }
                    handler.postDelayed({ grab(view, i, l, js, ::finish) }, l.waitMs ?: Config.PAGE_SETTLE_MS)
                }
            }
            // Notbremse: nach PAGE_TIMEOUT_MS nehmen, was da ist
            handler.postDelayed({ grab(wv, i, l, js, ::finish) }, Config.PAGE_TIMEOUT_MS)
            wv.loadUrl(l.url)
        }
        if (links.isEmpty()) done(emptyList())
    }

    private fun grab(wv: WebView, i: Int, l: ShopLinks.Link, js: String, finish: (Int, Page) -> Unit) {
        try {
            wv.evaluateJavascript(js) { raw ->
                val p = try {
                    // evaluateJavascript liefert den String JSON-kodiert zurueck
                    val s = JSONArray("[$raw]").getString(0)
                    val o = JSONObject(s)
                    // 1.0.35: echte Adresse nach dem Laden (Geizhals: Produktseite statt Suchseite)
                    Page(l.name, wv.url?.takeIf { it.startsWith("http") } ?: l.url, o.optString("t").replace(Regex("[ \\t]+"), " ")
                        .replace(Regex("\\n\\s*\\n+"), "\n").trim(), o.optString("a")).also { pg ->
                        // 1.0.38: Protokoll "nur Trefferkaesten (n)" (Amazon)
                        if (o.optInt("k", 0) > 0) pg.note = "nur Trefferkaesten (${o.optInt("k")})"
                    }
                } catch (e: Exception) {
                    Page(l.name, l.url, "", "", "nicht lesbar")
                }
                finish(i, p)
            }
        } catch (e: Exception) {
            finish(i, Page(l.name, l.url, "", "", e.javaClass.simpleName))
        }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        views.forEach {
            try {
                it.stopLoading(); it.destroy()
            } catch (_: Exception) {
            }
        }
        views.clear()
    }

    companion object {
        /** In 4 Schritten bis ganz nach unten scrollen (Treffer werden beim Scrollen nachgeladen). */
        const val SCROLL_JS = "(function(){var i=0;var t=setInterval(function(){i++;" +
            "var h=Math.max(document.body.scrollHeight,document.documentElement.scrollHeight);" +
            "window.scrollTo(0,h*i/4);if(i>=4)clearInterval(t);},400);return 'ok';})()"

        const val CONSENT_WAIT_MS = 2000L

        /** 1.0.33: Knopf "Rifiuta / Ablehnen / Reject / Continua senza accettare" suchen und druecken (nie Annehmen).
         *  Kein Knopf -> die gesehenen Cookie-Knoepfe fuer das Protokoll zurueckgeben. */
        val CONSENT_JS = """
(function(){
 var re = /^(rifiuta|rifiuto|nega|non accetto|continua senza|solo necessari|solo i necessari|reject|decline|ablehnen|alle ablehnen|nur notwendige)/i;
 var bs = document.querySelectorAll('button,a,[role=button],input[type=button],input[type=submit]');
 var seen = [];
 for (var i = 0; i < bs.length; i++) {
  var t = (bs[i].innerText || bs[i].value || bs[i].getAttribute('aria-label') || '').trim();
  if (!t) continue;
  if (re.test(t)) { bs[i].click(); return 'abgelehnt (' + t.slice(0, 30) + ')'; }
  if (seen.length < 6 && /cookie|accett|personaliz|chiudi|close|salva/i.test(t)) seen.push(t.slice(0, 25));
 }
 return 'kein Ablehnen-Knopf, gesehen: ' + (seen.join(' / ') || '-');
})()
""".trim()

        /** Geizhals: Link zum Produkt (".../...-a1234567.html"), dessen Text die meisten Suchwoerter enthaelt. */
        fun followJs(term: String): String {
            val q = JSONObject.quote(term.lowercase().replace('/', ' '))
            // 1.0.32: Geizhals-Produkte jetzt auch als "/6000133848" (nur Nummer)
            // 1.0.31: Muster lockerer (a1234567.html auch ohne Bindestrich davor), "/" im Begriff wie Leerzeichen.
            // Nichts gefunden -> "x|<Anzahl Links>|<Beispiel-Link mit Suchwort>" fuer das Protokoll
            return """
(function(){
 var w = $q.split(/\s+/).filter(function(x){ return x.length > 1; });
 var best = '', bs = 0, ex = '', as = document.querySelectorAll('a[href]');
 for (var i = 0; i < as.length; i++) {
  var h = as[i].href;
  var t = (as[i].innerText || as[i].getAttribute('title') || '').toLowerCase(), s = 0;
  for (var k = 0; k < w.length; k++) if (t.indexOf(w[k]) >= 0) s++;
  if (s > 0 && !ex) ex = h.replace(/^https?:\/\/[^\/]+/, '');
  var pa = h.replace(/^https?:\/\/[^\/]+/, '').split('?')[0];
  if (!/a\d{4,}\.html/.test(h) && !/^\/\d{6,}\/?$/.test(pa)) continue;
  if (s > bs) { bs = s; best = h; }
 }
 return best || ('x|' + as.length + '|' + ex);
})()
""".trim()
        }

        /** Suchfeld fuellen und absenden (fuer Seiten ohne Such-Adresse). */
        fun fillJs(term: String): String {
            val q = JSONObject.quote(term)
            return """
(function(){
 var i = document.querySelector('input[placeholder*="finden"],input[type=search],input[name=q],input[name=search],input[type=text]');
 if (!i) return 'kein Feld';
 i.focus(); i.value = $q;
 i.dispatchEvent(new Event('input', {bubbles:true})); i.dispatchEvent(new Event('change', {bubbles:true}));
 var f = i.form; var b = (f && f.querySelector('button,[type=submit]')) || document.querySelector('button[aria-label*="finden"]');
 if (b) { b.click(); return 'geklickt'; }
 if (f) { f.submit(); return 'gesendet'; }
 i.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', keyCode:13, which:13, bubbles:true}));
 return 'enter';
})()
""".trimIndent()
        }

        /**
         * eBay-Angebotsseite: zuerst der Haendlerkasten (Elemente mit "seller" in der Klasse/Test-ID), dann die
         * ganze Seite (bis SELLER_MAX_CHARS) - der Kasten steht auf der Webseite weit unten (1.0.17 fand nichts).
         */
        val SELLER_JS = """
(function(){
 var s = []; var es = document.querySelectorAll('[class*="seller"],[data-testid*="seller"],[class*="store-info"]');
 for (var i = 0; i < es.length && s.length < 6; i++) {
  var x = (es[i].innerText || '').trim();
  if (x.length > 5 && x.length < 600 && s.indexOf(x) < 0) s.push(x);
 }
 var t = document.body ? (document.body.innerText || '') : '';
 return JSON.stringify({ t: s.join('\n') + '\n=====\n' + t.substring(0, ${Config.SELLER_MAX_CHARS}), a: '' });
})()
""".trimIndent()

        /** 1.0.41 Produktseite (Amazon/eBay): nur Bereiche mit Groessen-Auswahl, Preis und Mengenrabatt, sonst ganze
         *  Seite. Fuer PriceSearch.packs (andere Packungsgroessen, "Risparmia 5% su 2", "Mehr kaufen, mehr sparen"). */
        val PACK_JS = """
(function(){
 var re = /twister|variation|size_name|quantit|volume|multi.?buy|promo|saving|tier|bundle|coreprice|price/i;
 var els = document.querySelectorAll('[id],[class]'); var parts = []; var used = []; var n = 0;
 for (var i = 0; i < els.length && n < 40; i++) {
  var e = els[i]; var key = (e.id || '') + ' ' + (typeof e.className == 'string' ? e.className : '');
  if (!re.test(key)) continue;
  var inside = false; for (var j = 0; j < used.length; j++) { if (used[j].contains(e)) { inside = true; break; } }
  if (inside) continue;
  var t = (e.innerText || '').trim().replace(/\s+/g, ' ');
  if (t.length < 4 || t.length > 1500) continue;
  used.push(e); parts.push(t); n++;
 }
 var out = parts.join('\n');
 if (out.length < 200) out = document.body ? (document.body.innerText || '') : '';
 return JSON.stringify({ t: out.substring(0, ${Config.PACK_MAX_CHARS}), a: '', k: 0 });
})()
""".trimIndent()

        /** Sichtbarer Text der Seite (gekuerzt) + Links mit Text (fuer die Angebots-Adressen). */
        private val JS = """
(function(){
 var t = document.body ? (document.body.innerText || document.body.textContent || '') : '';
 // 1.0.38: Amazon - nur die Trefferkaesten lesen (vorne stehen Menue und Filter, die 12.000 Zeichen waren damit voll
 // und die Treffer abgeschnitten, Amazon.it lieferte bei "MX Brio" nie ein Angebot)
 var R = document.querySelectorAll('[data-component-type="s-search-result"]'); var k = 0;
 if (R.length > 0) { var parts = []; for (var j = 0; j < R.length; j++) { var q = (R[j].innerText || '').trim();
   if (q) parts.push(q); } if (parts.length) { t = parts.join('\n---\n'); k = parts.length; } }
 // Angebotslinks (eBay /itm/, Amazon /dp/, AliExpress /item/, Kleinanzeigen /s-anzeige/, second-hand.it /ad/,
 // Subito ...-123.htm) ZUERST, dann der Rest - sonst fuellen Menue-Links die 60 Plaetze (1.0.19: keine /itm/-Links)
 var P = /\/itm\/|\/dp\/|\/gp\/product\/|\/item\/|\/s-anzeige\/|\/ad\/\d|-\d{6,}\.htm|\/p\/|\/prodotti\/|\/product/i;
 var first = [], rest = [], seen = {}; var ls = document.querySelectorAll('a[href]');
 for (var i = 0; i < ls.length; i++) {
  var x = ls[i]; var h = x.href.split('#')[0]; if (h.indexOf('http') != 0 || seen[h]) continue;
  var s = (x.innerText || x.getAttribute('aria-label') || '').trim().replace(/\s+/g, ' ');
  if (s.length <= 12) continue;
  seen[h] = 1;
  var line = s.substring(0, 110) + ' -> ' + h.substring(0, 800);
  if (P.test(h)) first.push(line); else rest.push(line);
 }
 var a = first.concat(rest).slice(0, ${Config.PAGE_MAX_LINKS});
 return JSON.stringify({ t: t.substring(0, ${Config.PAGE_MAX_CHARS}), a: a.join('\n'), k: k });
})()
""".trimIndent()
    }
}
