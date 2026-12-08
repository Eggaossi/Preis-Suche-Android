package de.ossi.preissuche

import java.net.URLEncoder

/** Such-Links der Preisvergleiche und Marktplaetze (fuer Claude zum Oeffnen und fuer "Selbst schauen"). */
object ShopLinks {
    /** fill = Suchbegriff, den die App ins Suchfeld tippt (Seiten ohne Such-Adresse, z.B. second-hand.it).
     *  waitMs = eigene Wartezeit nach dem Laden (langsame Seiten wie Leroy Merlin), sonst Config.PAGE_SETTLE_MS.
     *  scroll = vor dem Lesen nach unten scrollen (Seiten laden weitere Treffer erst beim Scrollen, 1.0.24).
     *  follow = Suchbegriff: auf der Trefferliste das best passende Produkt oeffnen und DESSEN Seite lesen (Geizhals, 1.0.26). */
    class Link(val name: String, val url: String, val fill: String? = null, val waitMs: Long? = null,
               val scroll: Boolean = false, val follow: String? = null,
               /** 1.0.33: Cookie-Abfrage ABLEHNEN, bevor gelesen wird (Trovaprezzi zeigte nur die Abfrage) */
               val consent: Boolean = false,
               /** 1.0.37: Land der Seite (IT/DE/AT/CN) fuer "Nur Italien"; leer = keinem Land zugeordnet */
               val country: String = "")

    private fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")

    /** AliExpress will Woerter mit Bindestrich in der Adresse. */
    // 1.0.31: "/" (z.B. "25/1-6") machte die Adresse kaputt ("Seite nicht gefunden") -> wie Leerzeichen
    private fun dash(s: String) = s.replace('/', ' ').trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        .joinToString("-") { URLEncoder.encode(it, "UTF-8") }

    /** Anzeige-Name der Produktart (Protokoll). */
    fun kindName(kind: String) = when (kind) {
        "werkzeug" -> "Werkzeug"
        "technik" -> "Technik"
        "pc" -> "PC/Handy"
        else -> "sonst"
    }

    /**
     * it = Suchbegriff fuer italienische Seiten, de = fuer deutsche/oesterreichische.
     * kind = Produktart (werkzeug, technik, pc, sonst; "alle" = jede Seite) - bestimmt die Zusatz-Seiten.
     * auto = true: nur Seiten, die die App selbst am Handy laedt. Google Shopping (Robot-Sperre "traffico insolito"),
     * ManoMano und Conrad (Cloudflare-Pruefung) nur bei "Selbst schauen" (auto = false), Stand 07.12.2026.
     */
    fun forSearch(it: String, de: String, kind: String = "", auto: Boolean = true,
                  wantNew: Boolean = true, wantUsed: Boolean = false,
                  /** 1.0.37: "Nur Italien" an -> nur Seiten dieses Landes (z.B. "IT"), null = alle */
                  onlyCountry: String? = null): List<Link> {
        val all = kind == "alle"
        val tool = all || kind == "werkzeug"
        val tech = all || kind == "technik"
        val pc = all || kind == "pc"
        val other = all || kind !in listOf("werkzeug", "technik", "pc")
        // Gebraucht (1.0.20): eBay nur gebraucht/generalueberholt, wenn "Neu" aus ist; dazu Flohmaerkte
        val usedOnly = wantUsed && !wantNew
        val used = wantUsed || all
        // 1.0.22: nur Neu -> eBay-Filter Neu (1000), sonst kamen bei "billigste zuerst" nur Ersatzteile/Gebrauchtes
        val newOnly = wantNew && !wantUsed
        val ebayCond = when {
            usedOnly -> "&LH_ItemCondition=" + enc("3000|2500|2000|2010|2020|2030")
            newOnly -> "&LH_ItemCondition=1000"
            else -> ""
        }
        val links = listOfNotNull(
            // immer
            Link("Trovaprezzi", "https://www.trovaprezzi.it/categoria.aspx?libera=${enc(it)}&id=-1",
                waitMs = Config.SLOW_PAGE_WAIT_MS, scroll = true, consent = true, country = "IT"),   // 1.0.31/33: nur Kopf + Cookie-Abfrage
            if (auto) null else Link("Google Shopping", "https://www.google.it/search?q=${enc(it)}&tbm=shop&hl=it&gl=it", country = "IT"),
            Link("Amazon.it", "https://www.amazon.it/s?k=${enc(it)}", country = "IT"),
            Link("Amazon.de", "https://www.amazon.de/s?k=${enc(de)}", country = "DE"),
            // eBay: nur Sofort-Kaufen (LH_BIN=1), Sortierung "Beste Ergebnisse" (1.0.22, vorher _sop=15 billigste
            // zuerst = Zubehoer/Ersatzteile vorne, echte Geraete ausserhalb der geladenen Seite)
            Link("eBay.it", "https://www.ebay.it/sch/i.html?_nkw=${enc(it)}&LH_BIN=1$ebayCond", scroll = true, country = "IT"),
            Link("eBay.de", "https://www.ebay.de/sch/i.html?_nkw=${enc(de)}&LH_BIN=1$ebayCond", scroll = true, country = "DE"),
            // Geizhals: Suchseite zeigt nur Produkte -> das passendste Produkt oeffnen (Haendler-Liste mit Preisen)
            Link("Geizhals", "https://geizhals.at/?fs=${enc(de)}", follow = de, waitMs = Config.SLOW_PAGE_WAIT_MS, country = "AT"),
            // je nach Produktart
            if (tool || other) Link("Leroy Merlin.it", "https://www.leroymerlin.it/search?q=${enc(it)}",
                waitMs = Config.SLOW_PAGE_WAIT_MS, scroll = true, country = "IT") else null,
            if (tech || pc) Link("Cyberport", "https://www.cyberport.de/tools/search-results.html?q=${enc(de)}", country = "DE") else null,
            if (pc) Link("asgoodasnew", "https://asgoodasnew.de/index.php?cl=search&searchparam=${enc(de)}",
                scroll = true, consent = true, country = "DE") else null,   // 1.0.35: nur Cookie-Fenster ("Alle ablehnen" vorhanden)
            Link("AliExpress", "https://it.aliexpress.com/w/wholesale-${dash(it)}.html", country = "CN"),
            // Gebraucht: Flohmaerkte (Suedtirol zuerst)
            if (used) Link("second-hand.it", "https://www.second-hand.it/", fill = de, country = "IT") else null,
            if (used) Link("Subito.it", "https://www.subito.it/annunci-trentino-alto-adige/vendita/usato/?q=${enc(it)}", country = "IT") else null,
            if (used) Link("Kleinanzeigen", "https://www.kleinanzeigen.de/s-versand:ja/${dash(de)}/k0", country = "DE") else null,
            if (used && pc) Link("Back Market", "https://www.backmarket.it/it-it/search?q=${enc(it)}", country = "IT") else null,
            // nur Selbst schauen (sperren das Laden im Hintergrund bzw. brauchen Anmeldung)
            if (auto) null else Link("ManoMano.it", "https://www.manomano.it/ricerca/${enc(it)}", country = "IT"),
            if (auto) null else Link("Conrad.it", "https://www.conrad.it/it/search.html?search=${enc(it)}", country = "IT"),
            if (auto) null else Link("Facebook Marketplace", "https://www.facebook.com/marketplace/brunico/search/?query=${enc(de)}", country = "IT"),
            if (auto) null else Link("Facebook Gruppen", "https://www.facebook.com/search/posts/?q=${enc(de)}"),
        )
        return if (onlyCountry == null) links else links.filter { l -> l.country == onlyCountry }
    }

    /** 1.0.37: Land einer Quelle/eines Shops ("Amazon.de" -> DE, "computeruniverse.at" -> AT), null = unbekannt. */
    fun countryOf(name: String): String? {
        val n = name.trim()
        if (n.isBlank()) return null
        forSearch("x", "x", "alle", auto = false, wantNew = true, wantUsed = true)
            .firstOrNull { it.name.equals(n, true) }?.let { return it.country.ifBlank { null } }
        val tld = Regex("\\.(it|de|at|ch|fr|es|nl|com|cn)\\b", RegexOption.IGNORE_CASE).findAll(n).lastOrNull()
            ?.groupValues?.get(1)?.lowercase()
        return when (tld) {
            "it" -> "IT"; "de" -> "DE"; "at" -> "AT"; "ch" -> "CH"; "fr" -> "FR"; "es" -> "ES"; "nl" -> "NL"
            else -> null
        }
    }
}
