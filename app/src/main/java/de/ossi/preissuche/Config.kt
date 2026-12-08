package de.ossi.preissuche

/** Alle festen Werte an einer Stelle (wie config.h bei den ESP-Projekten). */
object Config {
    // ---------- Claude API ----------
    const val API_URL = "https://api.anthropic.com/v1/messages"
    const val API_VERSION = "2023-06-01"
    /** Websuche: Grundversion, laeuft mit allen Modellen (ohne Code-Ausfuehrung). */
    const val WEB_SEARCH_TOOL = "web_search_20250305"
    /** Seitenabruf: Claude oeffnet die Shopseiten und liest Preis + Versand nach Italien (nur Token-Kosten). */
    const val WEB_FETCH_TOOL = "web_fetch_20250910"
    /** Neue Versionen mit Filterung (dynamic filtering): Claude filtert viele Ergebnisse, bevor sie Tokens kosten.
     *  Lehnt die API sie ab (400), schaltet die App selbst auf die Grundversion um (Prefs.newTools). */
    const val WEB_SEARCH_TOOL_NEW = "web_search_20260318"
    const val WEB_FETCH_TOOL_NEW = "web_fetch_20260318"
    const val MAX_FETCHES = 5
    /** Pro Seite hoechstens so viele Tokens (Amazon-Seiten sind riesig). */
    const val FETCH_MAX_TOKENS = 5000
    const val CONNECT_TIMEOUT_MS = 20_000
    /** Eine Suche mit mehreren Websuchen kann dauern. */
    const val READ_TIMEOUT_MS = 180_000
    const val MAX_TOKENS = 8000
    /** Bei "pause_turn" so oft weiterfragen. */
    const val MAX_ROUNDS = 6

    /** Modelle zur Auswahl (Name, Modell-ID, Preis in $ je 1 Mio. Tokens Eingabe / Ausgabe). Stand Preise 07.12.2026. */
    class Model(val label: String, val id: String, val inPerM: Double, val outPerM: Double)

    val MODELS = listOf(
        Model("Haiku 5.5 (günstig)", "claude-haiku-5-5", 0.10, 0.50),
        Model("Sonnet 5.5 (genauer)", "claude-sonnet-5-5", 2.0, 10.0),
    )

    /** Bild-Erkennung macht immer Sonnet (viel genauer bei Fotos), kurz und ohne Websuche (ca. 1 Cent). */
    val RECOGNIZE_MODEL = Model("Sonnet 5.5", "claude-sonnet-5-5", 2.0, 10.0)
    const val RECOGNIZE_MAX_TOKENS = 600

    /** Haiku: ueber 100k Tokens Eingabe je Anfrage gilt der hoehere Preis. */
    const val HAIKU_LONG_LIMIT = 100_000
    const val HAIKU_LONG_IN = 0.50
    const val HAIKU_LONG_OUT = 2.50

    /** Jede Websuche kostet 10 $ je 1000 = 0,01 $. */
    const val PRICE_PER_WEB_SEARCH = 0.01

    /** Wie viele Websuchen Claude je Preissuche hoechstens machen darf (Kosten-Bremse). */
    const val DEFAULT_MAX_SEARCHES = 8
    val MAX_SEARCH_CHOICES = listOf(5, 8, 12)

    /** Guthaben-Anzeige wird orange darunter. */
    const val LOW_BALANCE = 2.0
    const val DEFAULT_BALANCE = 20.0

    /** Abrechnung zum Gegenpruefen. */
    const val BILLING_URL = "https://platform.claude.com/settings/billing"
    const val USAGE_URL = "https://platform.claude.com/usage"

    /** So viele Zeichen von Claudes letzter Antwort kommen ins Protokoll (Fehlersuche). */
    const val DEBUG_TEXT_CHARS = 400

    /** So viele Eintraege bleiben im Kosten-Protokoll. */
    const val LOG_MAX = 50

    // ---------- Seiten am Handy laden (Suchart "Handy") ----------
    /** Wie ein normales Chrome am Handy (ohne "wv", sonst sperren manche Shops). */
    const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 14; SM-S931B) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/131.0.0.0 Mobile Safari/537.36"
    const val PAGE_WIDTH_DP = 412
    const val PAGE_HEIGHT_DP = 2400
    /** Nach dem Laden so lange warten (Preise kommen oft per JavaScript nach). */
    const val PAGE_SETTLE_MS = 2500L
    /** Spaetestens dann wird genommen, was da ist. */
    const val PAGE_TIMEOUT_MS = 20_000L
    /** Je Seite hoechstens so viel Text und Links an Claude (Kosten!). */
    const val PAGE_MAX_CHARS = 12_000
    const val PAGE_MAX_LINKS = 60
    /** Nach dem Absenden der Suche (second-hand.it) so lange auf die Treffer warten. */
    const val FILL_WAIT_MS = 4000L
    /** 1.0.22: Wartezeit fuer langsame Seiten (Leroy Merlin laedt die Trefferliste spaet nach) */
    const val SLOW_PAGE_WAIT_MS = 7000L
    /** 1.0.24: nach dem Scrollen so lange warten, bis nachgeladene Treffer da sind */
    const val SCROLL_WAIT_MS = 3000L
    /** Auslesen der Seiten: Antwort darf lang sein (bis 12 Angebote). */
    const val EXTRACT_MAX_TOKENS = 12000
    /** Hoechstens so viele Angebote insgesamt (je Seite 3, abwechselnd nach Seiten). */
    const val EXTRACT_MAX_OFFERS = 20
    /** 1.0.21: geschaetzter Versand fuer Angebote ohne Versandangabe (Vergleich mit dem Bestpreis) */
    const val SHIPPING_GUESS = 15.0
    /** 1.0.21: Warnung "TEUER", wenn ein anderes Angebot mind. so viel Prozent UND Euro billiger ist */
    const val EXPENSIVE_PCT = 20
    const val EXPENSIVE_MIN_EUR = 20.0
    /** So viel vom Anfang der Antwort kommt ins Protokoll (sieht man, ob Claude vor der Liste schwafelt). */
    const val ANSWER_START_CHARS = 200
    /** Bei Netzfehler so lange warten, dann einmal neu versuchen. */
    const val NET_RETRY_MS = 3000L
    /** So viele der billigsten eBay-Angebote bekommen die Haendlerbewertung nachgeladen. */
    const val RATING_PAGES = 3
    /** So viel Text einer eBay-Angebotsseite wird nach der Haendlerbewertung durchsucht. */
    const val SELLER_MAX_CHARS = 80_000

    // ---------- Lieferland ----------
    /** Name fuer die Anfrage, Laendercode fuer die Websuche. */
    val COUNTRIES = listOf(
        Pair("Italien", "IT"),
        Pair("Österreich", "AT"),
        Pair("Deutschland", "DE"),
    )
    const val DEFAULT_CITY = "Bruneck"
    const val DEFAULT_REGION = "Südtirol"

    // ---------- Anzeige ----------
    /** Ab so vielen Zeichen gilt eine Seite als echte Trefferliste (Haken in der Quellen-Reihe). */
    const val PAGE_FULL_CHARS = 3000
    /** So viel vom Anfang kurzer Seiten kommt ins Protokoll (um Robot-Pruefungen zu erkennen). */
    const val PAGE_SNIPPET_CHARS = 150
    /** Kurze Suchbegriffe aus getipptem Text (Haiku, sehr billig). */
    const val TERMS_MAX_TOKENS = 300
    /** ohne thinking-Schalter (falls die API ihn ablehnt) wie bisher 1000 */
    const val TERMS_MAX_TOKENS_FALLBACK = 1000

    const val ZOOM_MIN = 70
    const val ZOOM_MAX = 200
    const val ZOOM_STEP = 10
    const val DEFAULT_THEME = Themes.BLUEPRINT
    /** Rahmen "Neon-Ecken" (wie im Mockup) */
    const val DEFAULT_FRAME = 11
    /** Knoepfe 3D-Glanz */
    const val DEFAULT_BUTTON_STYLE = 2

    // 1.0.41 Packungen + Mengenrabatt (Produktseiten der besten Amazon-/eBay-Angebote)
    /** so viele Produktseiten je Suche oeffnen */
    const val PACK_PAGES = 3
    /** je Produktseite hoechstens so viele Zeichen an Claude */
    const val PACK_MAX_CHARS = 6000
    const val PACK_MAX_TOKENS = 600
    /** Beobachten: so viele Preise je Produkt fuer den Verlauf merken */
    const val HISTORY_MAX = 200
    /** 1.0.42: Woerter im Hinweis eines Angebots, die nur Zubehoer bedeuten (Angebot fliegt raus) */
    val ACCESSORY_WORDS = listOf("halterung", "zubehör", "zubehoer", "ersatzteil", "hülle", "huelle", "nur gehäuse",
        "nur gehaeuse", "abdeckung für", "abdeckung fuer", "kabel für", "kabel fuer", "adapter für", "adapter fuer",
        "accessorio", "supporto per", "ricambio")
}
