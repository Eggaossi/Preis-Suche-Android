package de.ossi.preissuche

/**
 * Haendlerbewertung aus dem Text einer eBay-Angebotsseite lesen (ohne KI, kostet nichts).
 * Beispiele: "sinergeek (757)\n100% positiv", "compicool (47267) 99,9% di feedback positivi".
 */
object Ratings {
    class Rating(val name: String, val count: String, val percent: String) {
        val text: String
            get() = listOf(name, if (count.isNotBlank()) "$count Bewertungen" else "", if (percent.isNotBlank()) "$percent %" else "")
                .filter { it.isNotBlank() }.joinToString(" · ")
    }

    private val FULL = Regex("""([A-Za-z0-9][\w.\-*]{1,40})\s*\(\s*([\d.,]{1,9})\s*\)\s*[^\d%]{0,40}?(\d{1,3}(?:[.,]\d)?)\s*%""")
    private val PCT = Regex("""(\d{1,3}(?:[.,]\d)?)\s*%\s*(?:positiv|di feedback|feedback positiv|positive)""", RegexOption.IGNORE_CASE)

    fun parse(text: String): Rating? {
        if (text.isBlank()) return null
        FULL.find(text)?.let { m ->
            val pct = m.groupValues[3]
            if ((pct.replace(',', '.').toDoubleOrNull() ?: 0.0) > 50.0)
                return Rating(m.groupValues[1], m.groupValues[2].replace(",", "."), pct.replace('.', ','))
        }
        PCT.find(text)?.let { m -> return Rating("", "", m.groupValues[1].replace('.', ',')) }
        return null
    }
}
