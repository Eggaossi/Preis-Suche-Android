package de.ossi.preissuche

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** 1.0.41: bester Preis einer einzelnen Quelle (Shop) eines beobachteten Produkts. */
class ShopPrice(var price: Double, var prev: Double? = null, var pieces: Int = 1, var shop: String = "", var url: String = "") {
    val change: Double? get() = prev?.let { price - it }
    fun toJson(): JSONObject = JSONObject().put("p", price).put("prev", prev ?: JSONObject.NULL).put("stk", pieces)
        .put("shop", shop).put("url", url)
    companion object {
        fun from(o: JSONObject) = ShopPrice(o.optDouble("p", 0.0), Offer.num(o.opt("prev")), o.optInt("stk", 1),
            o.optString("shop"), o.optString("url"))
    }
}

/**
 * 1.0.40 "Beobachten" (Wunsch Nutzer 08.12.2026, Vorbild Jobsuche): Produkte auf eine Liste setzen, die App prueft sie
 * alle paar Stunden/Tage im Hintergrund (WorkManager) und zeigt Pfeile: runter = billiger, rauf = teurer.
 * Kein Wunschpreis, keine Meldung - nur Pfeile in der Liste und im Widget. Knopf "JETZT PRUEFEN" in App und Widget.
 */
class WatchItem(
    val id: String,
    val name: String,
    val termIt: String,
    val termDe: String,
    val kind: String,
    val wantNew: Boolean,
    val wantUsed: Boolean,
    val onlyLocal: Boolean,
    /** bester Preis je Stueck beim letzten Pruefen (null = noch nichts gefunden) */
    var price: Double? = null,
    /** Preis davor (fuer den Pfeil) */
    var prev: Double? = null,
    var pieces: Int = 1,
    var shop: String = "",
    var url: String = "",
    var checked: Long = 0L,
    var error: String = "",
    /** ganzes Ergebnis der letzten Pruefung (Antippen zeigt die Liste, ohne neue Suche) */
    var resultJson: String = "",
    /** 1.0.41: gewaehlte Shops (Quellen-Namen); leer = nur der beste Preis aller Shops */
    val shops: MutableList<String> = mutableListOf(),
    /** 1.0.41: bester Preis je Quelle bei der letzten Pruefung */
    val perShop: MutableMap<String, ShopPrice> = LinkedHashMap(),
    /** 1.0.41: Preisverlauf (Zeit, bester Preis je Stueck) */
    val history: MutableList<Pair<Long, Double>> = mutableListOf(),
) {
    /** 1.0.41: Tiefstpreis seit Beginn (mit Datum) */
    val low: Pair<Long, Double>? get() = history.minByOrNull { it.second }
    /** aktueller Preis ist der tiefste seit Beginn (und es gibt mehr als eine Pruefung) */
    val atLow: Boolean get() { val p = price ?: return false; val l = low ?: return false
        return history.size > 1 && p <= l.second + 0.004 }

    /** Aenderung seit der Pruefung davor (negativ = billiger) */
    val change: Double? get() { val p = price; val o = prev; return if (p != null && o != null) p - o else null }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("it", termIt).put("de", termDe)
        .put("kind", kind).put("neu", wantNew).put("gebr", wantUsed).put("lokal", onlyLocal)
        .put("p", price ?: JSONObject.NULL).put("prev", prev ?: JSONObject.NULL).put("stk", pieces)
        .put("shop", shop).put("url", url).put("t", checked).put("err", error).put("res", resultJson)
        .put("shops", JSONArray().apply { shops.forEach { put(it) } })
        .put("per", JSONObject().apply { perShop.forEach { (k, v) -> put(k, v.toJson()) } })
        .put("hist", JSONArray().apply { history.forEach { put(JSONArray().put(it.first).put(it.second)) } })

    companion object {
        fun from(o: JSONObject): WatchItem {
            val w = WatchItem(o.optString("id"), o.optString("name"), o.optString("it"),
                o.optString("de"), o.optString("kind"), o.optBoolean("neu", true), o.optBoolean("gebr", false),
                o.optBoolean("lokal", false), Offer.num(o.opt("p")), Offer.num(o.opt("prev")), o.optInt("stk", 1),
                o.optString("shop"), o.optString("url"), o.optLong("t"), o.optString("err"), o.optString("res"))
            o.optJSONArray("shops")?.let { a -> for (i in 0 until a.length()) w.shops.add(a.optString(i)) }
            o.optJSONObject("per")?.let { p -> p.keys().forEach { k -> p.optJSONObject(k)?.let { w.perShop[k] = ShopPrice.from(it) } } }
            o.optJSONArray("hist")?.let { a -> for (i in 0 until a.length()) a.optJSONArray(i)?.let {
                w.history.add(Pair(it.optLong(0), it.optDouble(1))) } }
            // aeltere Eintraege (1.0.40) ohne Verlauf: ersten Preis uebernehmen
            if (w.history.isEmpty() && w.price != null && w.checked > 0) w.history.add(Pair(w.checked, w.price!!))
            return w
        }
    }
}

object Watch {
    /** Abstand der Hintergrund-Pruefung in Stunden (Auswahl in der Liste). */
    val INTERVALS = listOf(6, 12, 24, 72, 168)
    const val DEFAULT_INTERVAL = 24
    private const val WORK_PERIODIC = "beobachten"
    private const val WORK_NOW = "beobachten-jetzt"
    /** Laengstens so lange auf die Shop-Seiten eines Produkts warten */
    private const val FETCH_TIMEOUT_S = 90L

    private val running = AtomicBoolean(false)
    val isRunning: Boolean get() = running.get()

    private fun sp(ctx: Context) = ctx.getSharedPreferences("beobachten", Context.MODE_PRIVATE)

    fun load(ctx: Context): MutableList<WatchItem> = try {
        val a = JSONArray(sp(ctx).getString("liste", "[]") ?: "[]")
        (0 until a.length()).map { WatchItem.from(a.getJSONObject(it)) }.toMutableList()
    } catch (_: Exception) {
        mutableListOf()
    }

    fun save(ctx: Context, list: List<WatchItem>) {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        sp(ctx).edit().putString("liste", a.toString()).apply()
    }

    var Context.watchInterval: Int
        get() = sp(this).getInt("intervall", DEFAULT_INTERVAL).let { if (it in INTERVALS) it else DEFAULT_INTERVAL }
        set(v) = sp(this).edit().putInt("intervall", v).apply()

    fun interval(ctx: Context) = ctx.watchInterval
    fun setInterval(ctx: Context, h: Int) { ctx.watchInterval = h; plan(ctx) }

    fun lastRun(ctx: Context): Long = sp(ctx).getLong("lauf", 0L)

    fun intervalName(h: Int) = when {
        h < 24 -> "$h Std."
        h == 24 -> "1 Tag"
        else -> "${h / 24} Tage"
    }

    /** Bestes Angebot wie in der Anzeige: genau passend + Versand bekannt + kein "Shop pruefen", je Stueck. */
    fun bestOf(offers: List<Offer>): Offer? =
        offers.filter { !it.doubtful && !it.similar && it.shipping != null }.minByOrNull { it.perPiece }
            ?: offers.filter { !it.doubtful && !it.similar }.minByOrNull { it.perPiece }
            ?: offers.filter { !it.doubtful }.minByOrNull { it.perPiece }

    /** Neues Produkt aufnehmen (gleicher Name = ersetzen). Preis aus der gerade angezeigten Liste. */
    fun add(ctx: Context, name: String, termIt: String, termDe: String, kind: String, r: SearchResult?): WatchItem {
        val p = Prefs(ctx)
        val list = load(ctx)
        list.removeAll { it.name.equals(name, true) }
        val w = WatchItem(System.currentTimeMillis().toString(), name, termIt, termDe, kind, p.wantNew, p.wantUsed,
            p.onlyLocalShops)
        if (r != null) apply(w, r)
        list.add(0, w)
        save(ctx, list)
        plan(ctx)
        PriceWidget.renderAll(ctx)
        return w
    }

    fun remove(ctx: Context, id: String) {
        val list = load(ctx)
        list.removeAll { it.id == id }
        save(ctx, list)
        plan(ctx)
        PriceWidget.renderAll(ctx)
    }

    private fun apply(w: WatchItem, r: SearchResult) {
        val local = if (w.onlyLocal) r.offers.filter { o ->
            val code = "IT"
            val c = ShopLinks.countryOf(o.source) ?: ShopLinks.countryOf(o.shop)
            c == null || c == code
        } else r.offers
        val b = bestOf(local)
        if (b != null) {
            if (w.price != null && Math.abs((w.price ?: 0.0) - b.perPiece) > 0.004) w.prev = w.price
            else if (w.price == null) w.prev = null
            w.price = b.perPiece
            w.pieces = b.pieces
            w.shop = if (b.shop.equals(b.source, true) || b.shop.isBlank()) b.source else "${b.source} · ${b.shop}"
            w.url = b.url
            w.error = ""
            w.history.add(Pair(System.currentTimeMillis(), b.perPiece))
            while (w.history.size > Config.HISTORY_MAX) w.history.removeAt(0)
        } else {
            w.error = "nichts gefunden"
        }
        // 1.0.41: bester Preis je Quelle (fuer "Shops auswaehlen"); Pfeil je Shop
        local.groupBy { it.source.ifBlank { it.shop } }.forEach { (src, list) ->
            val sb = bestOf(list) ?: return@forEach
            val old = w.perShop[src]
            if (old == null) w.perShop[src] = ShopPrice(sb.perPiece, null, sb.pieces, sb.shop, sb.url)
            else {
                if (Math.abs(old.price - sb.perPiece) > 0.004) old.prev = old.price
                old.price = sb.perPiece; old.pieces = sb.pieces; old.shop = sb.shop; old.url = sb.url
            }
        }
        w.checked = System.currentTimeMillis()
        w.resultJson = r.toJson()
    }

    /** 1.0.41: gewaehlte Shops eines Produkts speichern */
    fun setShops(ctx: Context, id: String, shops: List<String>) {
        val list = load(ctx)
        list.firstOrNull { it.id == id }?.let { it.shops.clear(); it.shops.addAll(shops) }
        save(ctx, list)
        PriceWidget.renderAll(ctx)
    }

    /** 1.0.41: Durchsichtigkeit des Widgets in Prozent (0 = deckend), wie Jobsuche */
    fun transparency(ctx: Context): Int = sp(ctx).getInt("durchsicht", 0).coerceIn(0, 90)
    fun setTransparency(ctx: Context, v: Int) { sp(ctx).edit().putInt("durchsicht", v.coerceIn(0, 90)).apply(); PriceWidget.renderAll(ctx) }

    /** Hintergrund-Pruefung im eingestellten Abstand planen (leere Liste = abbestellen). */
    fun plan(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (load(ctx).isEmpty()) {
            wm.cancelUniqueWork(WORK_PERIODIC)
            return
        }
        val h = interval(ctx).toLong()
        val req = PeriodicWorkRequestBuilder<WatchWorker>(h, TimeUnit.HOURS)
            .setInitialDelay(h, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        // UPDATE: neuer Abstand ersetzt den alten Plan (wie Jobsuche)
        wm.enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** Widget-Knopf: einmal sofort pruefen (im Hintergrund). */
    fun checkNow(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<WatchWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.KEEP, req)
    }

    /**
     * Alle Produkte nacheinander pruefen. BLOCKIERT - nur aus einem Hintergrund-Thread aufrufen.
     * Die Shop-Seiten laedt das Handy (PageFetcher im Haupt-Thread), Claude (Haiku) liest die Preise - wie die Suche.
     * progress kommt im Hintergrund-Thread. Rueckgabe: Anzahl geprueft (-1 = laeuft schon).
     */
    fun checkAll(ctx: Context, progress: (String) -> Unit = {}): Int {
        if (!running.compareAndSet(false, true)) return -1
        val app = ctx.applicationContext
        try {
            PriceWidget.renderAll(app)
            val prefs = Prefs(app)
            val key = prefs.apiKey
            val list = load(app)
            if (key.isBlank() || list.isEmpty()) return 0
            val main = Handler(Looper.getMainLooper())
            val c = Config.COUNTRIES[prefs.country]
            var n = 0
            list.forEachIndexed { i, w ->
                progress("Prüfe ${i + 1} von ${list.size}: ${w.name}")
                val opt = SearchOptions(key, Config.MODELS[prefs.model], c.first, c.second, prefs.maxSearches,
                    w.wantNew, w.wantUsed, w.onlyLocal, prefs.newTools)
                val links = ShopLinks.forSearch(w.termIt, w.termDe, w.kind, wantNew = w.wantNew, wantUsed = w.wantUsed,
                    onlyCountry = if (w.onlyLocal) c.second else null)
                val latch = CountDownLatch(1)
                var pages: List<Page> = emptyList()
                var fetcher: PageFetcher? = null
                main.post {
                    try {
                        val f = PageFetcher(app)
                        fetcher = f
                        f.fetchAll(links) { p -> pages = p; latch.countDown() }
                    } catch (_: Exception) { latch.countDown() }
                }
                if (!latch.await(FETCH_TIMEOUT_S, TimeUnit.SECONDS)) main.post { fetcher?.destroy() }
                val t0 = System.currentTimeMillis()
                val terms = SearchTerms(w.name, w.termIt, w.termDe, "", w.kind)
                var usage = Usage()
                try {
                    if (pages.isEmpty()) throw SearchException("Seiten nicht geladen", Usage())
                    val r = PriceSearch.extract(terms, pages, null, opt, t0)
                    usage = r.usage
                    apply(w, r)
                    n++
                } catch (e: SearchException) {
                    usage = e.usage
                    w.error = e.message ?: "Fehler"
                    w.checked = System.currentTimeMillis()
                } catch (e: Exception) {
                    w.error = "Fehler: ${e.javaClass.simpleName}"
                    w.checked = System.currentTimeMillis()
                }
                prefs.addCost(LogEntry(System.currentTimeMillis(), "[Beobachten] ${w.name}", "Handy+" + opt.model.id,
                    usage.inTokens, usage.outTokens, 0, usage.cost, w.error.isEmpty(),
                    (usage.debug.toString() + if (w.error.isNotEmpty()) "\nFehler: ${w.error}" else "").trim()))
                // nach jedem Produkt speichern (eine neue Liste aus der App bleibt erhalten: nur dieses ersetzen)
                val now = load(app)
                val idx = now.indexOfFirst { it.id == w.id }
                if (idx >= 0) { now[idx] = w; save(app, now) }
                PriceWidget.renderAll(app)
            }
            sp(app).edit().putLong("lauf", System.currentTimeMillis()).apply()
            return n
        } finally {
            running.set(false)
            PriceWidget.renderAll(app)
        }
    }
}

/** Hintergrund-Auftrag (WorkManager): alle beobachteten Produkte pruefen. */
class WatchWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Watch.checkAll(applicationContext)
        return Result.success()
    }
}
