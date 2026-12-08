package de.ossi.preissuche

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 1.0.40 Widget "Beobachtet" (Vorbild Jobsuche): Liste der beobachteten Produkte mit bestem Preis und Pfeil
 * (runter gruen = billiger, rauf orange = teurer), Knopf PRUEFEN (sofort im Hintergrund), Antippen oeffnet die App
 * mit der Liste dieses Produkts.
 * 1.0.41: Zeile je gewaehltem Shop, X = entfernen (App fragt), "TIEF" beim Tiefstpreis, Rahmen + Farben wie in der App,
 * Durchsichtigkeit einstellbar.
 */
class PriceWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        Watch.plan(ctx)
        ids.forEach { render(ctx, mgr, it) }
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, newOptions: Bundle) {
        render(ctx, mgr, id)   // neue Groesse -> Rahmen neu zeichnen
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_CHECK) {
            Watch.checkNow(ctx)
            renderAll(ctx, "prüft gleich ...")
        }
    }

    /** Eine Zeile im Widget (ein Produkt oder ein Shop eines Produkts). */
    class Row(val item: WatchItem, val title: String, val price: String, val change: Double?, val info: String,
              val atLow: Boolean)

    companion object {
        const val ACTION_CHECK = "de.ossi.preissuche.PRUEFEN"
        const val EXTRA_WATCH = "watch"
        const val EXTRA_REMOVE = "watchRemove"
        private val loc = Locale.GERMANY
        val GREEN = Color.parseColor("#5BD16E")
        val ORANGE = Color.parseColor("#FFB38A")

        fun euro(v: Double) = String.format(loc, "%.2f €", v)

        /** "Stand 08.12. 14:05" */
        fun stand(t: Long) = if (t == 0L) "noch nicht geprüft"
            else "Stand " + SimpleDateFormat("dd.MM. HH:mm", loc).format(Date(t))

        fun day(t: Long): String = SimpleDateFormat("dd.MM.", loc).format(Date(t))

        /** Pfeil + Betrag, z.B. "▼ 2,50 €" (leer = unveraendert / erste Pruefung) */
        fun arrow(c: Double?): String {
            c ?: return ""
            return when {
                c < -0.004 -> "▼ " + euro(-c)
                c > 0.004 -> "▲ " + euro(c)
                else -> ""
            }
        }

        fun arrow(w: WatchItem): String = arrow(w.change)

        fun priceText(p: Double?, pieces: Int, shipKnown: Boolean = true): String {
            p ?: return "–"
            // 1.0.42: Versand nach Italien unbekannt -> "+ Versand?" (Geizhals 12,05 sah sonst billigster aus)
            return euro(p) + (if (pieces > 1) " je Stk" else "") + if (!shipKnown) " + Versand?" else ""
        }

        fun priceText(w: WatchItem): String = priceText(w.price, w.pieces, w.shipKnown)

        /** 1.0.42: Stand-Zeile, bei Netzfehler "zuletzt ohne Netz" (alter Preis bleibt) */
        fun standText(w: WatchItem): String = stand(w.checked) + if (w.netFail) " · zuletzt ohne Netz" else ""

        /** Zeilen: ohne gewaehlte Shops eine Zeile (bester Preis), sonst je gewaehltem Shop eine. */
        fun rows(list: List<WatchItem>): List<Row> {
            val out = ArrayList<Row>()
            list.forEach { w ->
                val st = standText(w)
                if (w.shops.isEmpty()) {
                    out.add(Row(w, w.name, priceText(w), w.change,
                        listOf(if (w.error.isNotEmpty()) w.error else w.shop, st).filter { it.isNotBlank() }.joinToString(" · "),
                        w.atLow))
                } else w.shops.forEach { s ->
                    val sp = w.perShop[s]
                    out.add(Row(w, "${w.name} · $s", if (sp != null) priceText(sp.price, sp.pieces, sp.shipKnown) else "–", sp?.change,
                        listOf(if (sp == null) "dort nichts gefunden" else sp.shop.takeIf { !it.equals(s, true) } ?: "", st)
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        sp != null && w.atLow && Math.abs(sp.price - (w.price ?: -1.0)) < 0.005))
                }
            }
            return out
        }

        fun renderAll(ctx: Context, note: String? = null) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, PriceWidget::class.java))
                if (ids.isNotEmpty()) {
                    ids.forEach { render(ctx, mgr, it, note) }
                    mgr.notifyAppWidgetViewDataChanged(ids, R.id.list)
                }
            } catch (_: Exception) { }
        }

        /** Hintergrund + Rahmen wie in der App (gewaehlter Rahmen, Design-Farben), Durchsichtigkeit in Prozent. */
        private fun frameBitmap(ctx: Context, mgr: AppWidgetManager, id: Int, pal: Pal, frame: Int, transp: Int): Bitmap? = try {
            val o = mgr.getAppWidgetOptions(id)
            val wDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250).takeIf { it > 0 } ?: 250
            val hDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110).takeIf { it > 0 } ?: 110
            // Bild nicht zu gross (Speichergrenze fuer Widgets): hoechstens 2 Pixel je dp
            val d = minOf(ctx.resources.displayMetrics.density, 2f)
            val w = (wDp * d).toInt().coerceIn(100, 1400)
            val h = (hDp * d).toInt().coerceIn(60, 1400)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val a = 255 - transp * 255 / 100
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(a, Color.red(pal.bg), Color.green(pal.bg), Color.blue(pal.bg)) }
            val r = 16f * d
            c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, p)
            if (frame == 0) {
                // "Ohne": wenigstens eine feine Linie, sonst verschwindet das Widget bei Durchsichtigkeit
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = pal.acc
                c.drawRoundRect(RectF(d, d, w - d, h - d), r, r, p)
            } else FrameDrawable(frame, pal, d).apply { setBounds(0, 0, w, h) }.draw(c)
            bmp
        } catch (_: Exception) {
            null
        }

        private fun render(ctx: Context, mgr: AppWidgetManager, id: Int, note: String? = null) {
            val prefs = Prefs(ctx)
            val pal = Themes.get(prefs.themeName, prefs.brightness)
            val list = Watch.load(ctx)
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            frameBitmap(ctx, mgr, id, pal, prefs.frame, Watch.transparency(ctx))?.let { v.setImageViewBitmap(R.id.bg, it) }
            v.setTextColor(R.id.title, pal.fg)
            v.setTextColor(R.id.stand, pal.muted)
            v.setTextColor(R.id.pruefen, pal.fg)
            val last = list.maxOfOrNull { it.checked } ?: 0L
            val down = list.count { (it.change ?: 0.0) < -0.004 }
            val info = StringBuilder()
            when {
                note != null -> info.append(note)
                Watch.isRunning -> info.append("prüft gerade ...")
                else -> {
                    info.append("${list.size} beobachtet · ").append(stand(last))
                    if (down > 0) info.append(" · $down billiger")
                }
            }
            v.setTextViewText(R.id.stand, info.toString())
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java)
                .putExtra(EXTRA_WATCH, "liste")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.kopf, open)
            v.setOnClickPendingIntent(R.id.leer, open)
            val check = PendingIntent.getBroadcast(ctx, 2, Intent(ctx, PriceWidget::class.java).setAction(ACTION_CHECK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.pruefen, check)
            @Suppress("DEPRECATION")
            v.setRemoteAdapter(R.id.list, Intent(ctx, WatchListService::class.java))
            v.setEmptyView(R.id.list, R.id.leer)
            // Zeile antippen: App zeigt die Liste dieses Produkts; X: App fragt "Nicht mehr beobachten?"
            val row = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            v.setPendingIntentTemplate(R.id.list, row)
            mgr.updateAppWidget(id, v)
        }
    }
}

/** Zeilen fuer die Liste im Widget. */
class WatchListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Fabrik(applicationContext)

    private class Fabrik(private val ctx: Context) : RemoteViewsFactory {
        private var rows: List<PriceWidget.Row> = emptyList()
        private var pal: Pal? = null

        override fun onCreate() {}
        override fun onDestroy() {}
        override fun onDataSetChanged() {
            rows = PriceWidget.rows(Watch.load(ctx))
            val p = Prefs(ctx)
            pal = Themes.get(p.themeName, p.brightness)
        }
        override fun getCount() = rows.size
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_zeile)
            val r = rows.getOrNull(position) ?: return v
            pal?.let { p ->
                v.setTextColor(R.id.z_name, p.fg)
                v.setTextColor(R.id.z_preis, p.acc)
                v.setTextColor(R.id.z_info, p.muted)
            }
            v.setTextViewText(R.id.z_name, r.title)
            v.setTextViewText(R.id.z_preis, r.price)
            val a = PriceWidget.arrow(r.change) + if (r.atLow) "  TIEF" else ""
            v.setTextViewText(R.id.z_pfeil, a.trim())
            v.setViewVisibility(R.id.z_pfeil, if (a.isBlank()) View.GONE else View.VISIBLE)
            v.setTextColor(R.id.z_pfeil, if ((r.change ?: 0.0) > 0.004) PriceWidget.ORANGE else PriceWidget.GREEN)
            v.setTextViewText(R.id.z_info, r.info)
            v.setOnClickFillInIntent(R.id.zeile, Intent().putExtra(PriceWidget.EXTRA_WATCH, r.item.id))
            v.setOnClickFillInIntent(R.id.z_x, Intent().putExtra(PriceWidget.EXTRA_REMOVE, r.item.id))
            return v
        }
    }
}
