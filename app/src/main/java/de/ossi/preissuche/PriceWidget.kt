package de.ossi.preissuche

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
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
 */
class PriceWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        Watch.plan(ctx)
        render(ctx, mgr, ids)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_CHECK) {
            Watch.checkNow(ctx)
            renderAll(ctx, "prüft gleich ...")
        }
    }

    companion object {
        const val ACTION_CHECK = "de.ossi.preissuche.PRUEFEN"
        const val EXTRA_WATCH = "watch"
        private val loc = Locale.GERMANY
        val GREEN = Color.parseColor("#5BD16E")
        val ORANGE = Color.parseColor("#FFB38A")

        fun euro(v: Double) = String.format(loc, "%.2f €", v)

        /** "Stand 08.12. 14:05" */
        fun stand(t: Long) = if (t == 0L) "noch nicht geprüft"
            else "Stand " + SimpleDateFormat("dd.MM. HH:mm", loc).format(Date(t))

        /** Pfeil + Betrag, z.B. "▼ 2,50 €" (leer = unveraendert / erste Pruefung) */
        fun arrow(w: WatchItem): String {
            val c = w.change ?: return ""
            return when {
                c < -0.004 -> "▼ " + euro(-c)
                c > 0.004 -> "▲ " + euro(c)
                else -> ""
            }
        }

        fun priceText(w: WatchItem): String {
            val p = w.price ?: return "–"
            return euro(p) + if (w.pieces > 1) " je Stk" else ""
        }

        fun renderAll(ctx: Context, note: String? = null) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, PriceWidget::class.java))
                if (ids.isNotEmpty()) {
                    render(ctx, mgr, ids, note)
                    mgr.notifyAppWidgetViewDataChanged(ids, R.id.list)
                }
            } catch (_: Exception) { }
        }

        private fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray, note: String? = null) {
            val list = Watch.load(ctx)
            val v = RemoteViews(ctx.packageName, R.layout.widget)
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
            v.setRemoteAdapter(R.id.list, Intent(ctx, WatchListService::class.java))
            v.setEmptyView(R.id.list, R.id.leer)
            // Zeile antippen: App zeigt die Liste dieses Produkts (Fill-in setzt die ID)
            val row = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            v.setPendingIntentTemplate(R.id.list, row)
            mgr.updateAppWidget(ids, v)
        }
    }
}

/** Zeilen fuer die Liste im Widget. */
class WatchListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Fabrik(applicationContext)

    private class Fabrik(private val ctx: Context) : RemoteViewsFactory {
        private var items: List<WatchItem> = emptyList()

        override fun onCreate() {}
        override fun onDestroy() {}
        override fun onDataSetChanged() { items = Watch.load(ctx) }
        override fun getCount() = items.size
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_zeile)
            val w = items.getOrNull(position) ?: return v
            v.setTextViewText(R.id.z_name, w.name)
            v.setTextViewText(R.id.z_preis, PriceWidget.priceText(w))
            val a = PriceWidget.arrow(w)
            v.setTextViewText(R.id.z_pfeil, a)
            v.setViewVisibility(R.id.z_pfeil, if (a.isEmpty()) View.GONE else View.VISIBLE)
            if (a.isNotEmpty()) v.setTextColor(R.id.z_pfeil,
                if ((w.change ?: 0.0) < 0) PriceWidget.GREEN else PriceWidget.ORANGE)
            val info = listOf(if (w.error.isNotEmpty()) w.error else w.shop, PriceWidget.stand(w.checked))
                .filter { it.isNotBlank() }.joinToString(" · ")
            v.setTextViewText(R.id.z_info, info)
            v.setOnClickFillInIntent(R.id.zeile, Intent().putExtra(PriceWidget.EXTRA_WATCH, w.id))
            return v
        }
    }
}
