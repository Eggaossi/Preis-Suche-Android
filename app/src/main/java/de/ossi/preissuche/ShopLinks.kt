package de.ossi.preissuche

import java.net.URLEncoder

/** Such-Links der Preisvergleiche und Marktplaetze (fuer Claude zum Oeffnen und fuer "Selbst schauen"). */
object ShopLinks {
    class Link(val name: String, val url: String)

    private fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")

    /** it = Suchbegriff fuer italienische Seiten, de = fuer deutsche/oesterreichische. */
    fun forSearch(it: String, de: String): List<Link> = listOf(
        Link("Trovaprezzi", "https://www.trovaprezzi.it/categoria.aspx?libera=${enc(it)}&id=-1"),
        // Google Shopping (Italien) statt Idealo.it - Idealo blockt die Handy-Abrufe immer
        Link("Google Shopping", "https://www.google.it/search?q=${enc(it)}&tbm=shop&hl=it&gl=it"),
        Link("Amazon.it", "https://www.amazon.it/s?k=${enc(it)}"),
        Link("Amazon.de", "https://www.amazon.de/s?k=${enc(de)}"),
        // eBay: nur Sofort-Kaufen (LH_BIN=1), sortiert nach Preis + Versand (_sop=15)
        Link("eBay.it", "https://www.ebay.it/sch/i.html?_nkw=${enc(it)}&LH_BIN=1&_sop=15"),
        Link("eBay.de", "https://www.ebay.de/sch/i.html?_nkw=${enc(de)}&LH_BIN=1&_sop=15"),
        Link("Geizhals", "https://geizhals.at/?fs=${enc(de)}"),
    )
}
