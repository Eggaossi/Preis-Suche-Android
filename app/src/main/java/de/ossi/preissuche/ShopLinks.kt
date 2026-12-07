package de.ossi.preissuche

import java.net.URLEncoder

/** Such-Links der Preisvergleiche und Marktplaetze (fuer Claude zum Oeffnen und fuer "Selbst schauen"). */
object ShopLinks {
    class Link(val name: String, val url: String)

    private fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")

    /** AliExpress will Woerter mit Bindestrich in der Adresse. */
    private fun dash(s: String) = s.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        .joinToString("-") { URLEncoder.encode(it, "UTF-8") }

    /**
     * it = Suchbegriff fuer italienische Seiten, de = fuer deutsche/oesterreichische.
     * auto = true: nur Seiten, die die App selbst am Handy laedt (ohne Google Shopping - Robot-Sperre
     * "traffico insolito", 07.12.2026). "Selbst schauen" bekommt alle (auto = false).
     */
    fun forSearch(it: String, de: String, auto: Boolean = true): List<Link> = listOfNotNull(
        Link("Trovaprezzi", "https://www.trovaprezzi.it/categoria.aspx?libera=${enc(it)}&id=-1"),
        // Google Shopping (Italien) statt Idealo.it - Idealo blockt die Handy-Abrufe immer, Google zeigt Robot-Sperre
        if (auto) null else Link("Google Shopping", "https://www.google.it/search?q=${enc(it)}&tbm=shop&hl=it&gl=it"),
        Link("Amazon.it", "https://www.amazon.it/s?k=${enc(it)}"),
        Link("Amazon.de", "https://www.amazon.de/s?k=${enc(de)}"),
        // eBay: nur Sofort-Kaufen (LH_BIN=1), sortiert nach Preis + Versand (_sop=15)
        Link("eBay.it", "https://www.ebay.it/sch/i.html?_nkw=${enc(it)}&LH_BIN=1&_sop=15"),
        Link("eBay.de", "https://www.ebay.de/sch/i.html?_nkw=${enc(de)}&LH_BIN=1&_sop=15"),
        Link("Geizhals", "https://geizhals.at/?fs=${enc(de)}"),
        // neu 1.0.15 (zum Ausprobieren, Wunsch Nutzer)
        Link("ManoMano.it", "https://www.manomano.it/ricerca/${enc(it).replace("%20", "+")}"),
        Link("Leroy Merlin.it", "https://www.leroymerlin.it/search?q=${enc(it)}"),
        Link("AliExpress", "https://it.aliexpress.com/w/wholesale-${dash(it)}.html"),
    )
}
