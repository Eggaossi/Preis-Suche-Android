package de.ossi.preissuche

import android.graphics.Color

/** Farbsatz eines Designs. */
class Pal(
    val name: String,
    val bg: Int,
    val panel: Int,
    val card: Int,
    val edge: Int,
    val fg: Int,
    val muted: Int,
    val acc: Int,
    val accTxt: Int,
    /** Hinweise (z.B. keine Verbindung) */
    val warn: Int,
    /** Nur fuer Loeschen/Gefahr */
    val danger: Int = Color.parseColor("#D9534F"),
    val light: Boolean = false,
    val mono: Boolean = false,
)

/**
 * Designs: Lila/Orange und Dunkel (eigene), danach alle 36 Designs aus dem Projekt
 * Python-Radio-Pc (THEMES in Python-Radio.py, gleiche Farben). Gespeichert wird der Name.
 */
object Themes {
    const val BLUEPRINT = "Blueprint Türkis"
    private fun c(s: String) = Color.parseColor(s)

    val all: List<Pal> by lazy {
        listOf(
            // Eigenes Design der Preis-Suche (Mockup 07.12.2026, Vorbild "Project Aethereal"): Petrol + leuchtendes Tuerkis,
            // Hintergrund mit Blaupausen-Raster (BlueprintGrid). warn = Orange fuer "teurer um".
            Pal(BLUEPRINT, c("#06262B"), c("#0A3036"), c("#0B353B"), c("#1F6E6E"),
                c("#E6FFFD"), c("#6FB9B8"), c("#40E0D0"), c("#032326"), c("#FFB38A")),
            Pal("Lila/Orange", c("#1E1430"), c("#2A1D45"), c("#33244F"), c("#4A3670"),
                c("#F2ECFF"), c("#A898C8"), c("#FF9A2E"), c("#1E1430"), c("#FFC04D")),
            Pal("Dunkel", c("#121212"), c("#1C1C1C"), c("#242424"), c("#383838"),
                c("#EEEEEE"), c("#9E9E9E"), c("#4FC3F7"), c("#0B1A22"), c("#FFB74D")),
            // Die 6 Designs der Projekt-Zentrale (Wunsch Nutzer 18.11.2026: gleiches Aussehen wie die Zentrale).
            // Gleiche Namen wie hier bekamen "(Zentrale)". panel = zwischen Hintergrund und Karte.
            Pal("Radio", c("#2A1A3C"), c("#3A2549"), c("#4A3157"), c("#6A4E78"),
                c("#F4EAF6"), c("#C7B2CE"), c("#F28B5B"), c("#2A1A3C"), c("#F28B5B")),
            Pal("Dunkel (Zentrale)", c("#121417"), c("#181B1F"), c("#1F2329"), c("#30363F"),
                c("#EDEFF2"), c("#9AA3AD"), c("#44DDDD"), c("#0E1A1A"), c("#44DDDD")),
            Pal("Hell", c("#EEEEF3"), c("#F6F6F9"), c("#FFFFFF"), c("#E2E2EA"),
                c("#1C1C22"), c("#5D5D6B"), c("#F0864F"), c("#FFFFFF"), c("#F0864F"), light = true),
            Pal("Amiga (Zentrale)", c("#0055AA"), c("#0E61B7"), c("#1C6DC4"), c("#4D93E0"),
                c("#FFFFFF"), c("#CFE2FF"), c("#FF8800"), c("#00224A"), c("#FF8800")),
            Pal("C64", c("#40318D"), c("#4A3C9A"), c("#5446A6"), c("#7869C4"),
                c("#A59FF0"), c("#8A80D8"), c("#A0E0FF"), c("#40318D"), c("#A0E0FF")),
            Pal("Matrix (Zentrale)", c("#000000"), c("#04100A"), c("#081A0C"), c("#11331A"),
                c("#3CFF6E"), c("#1FA845"), c("#00D84A"), c("#001A08"), c("#00D84A")),
            Pal("Mokka-Amber", c("#1E1612"), c("#271D17"), c("#32251D"), c("#4A3629"),
                c("#F1E6DA"), c("#A8927F"), c("#FFB02E"), c("#1E1612"), c("#FFB02E"), c("#C0392B")),
            Pal("Mitternacht", c("#0C1220"), c("#121A2D"), c("#19233B"), c("#2A3A5E"),
                c("#E8EEFF"), c("#8C9BC0"), c("#4EA5FF"), c("#07111F"), c("#4EA5FF"), c("#C0392B")),
            Pal("Wald", c("#0E1812"), c("#14231A"), c("#1B3024"), c("#2D4F3D"),
                c("#E5F4EA"), c("#8FB09B"), c("#3FDC86"), c("#06140C"), c("#3FDC86"), c("#C0392B")),
            Pal("Ozean", c("#0A1A1D"), c("#102427"), c("#163136"), c("#25525A"),
                c("#E2F6F7"), c("#86B0B5"), c("#2AD4D0"), c("#04181A"), c("#2AD4D0"), c("#C0392B")),
            Pal("Glut", c("#151515"), c("#1D1D1D"), c("#272727"), c("#3D3D3D"),
                c("#F4F1EE"), c("#A09A94"), c("#FF6A1F"), c("#1A0B03"), c("#FF6A1F"), c("#C0392B")),
            Pal("Graphit-Lime", c("#121414"), c("#191C1C"), c("#222626"), c("#353B3B"),
                c("#EEF2EE"), c("#96A09A"), c("#B4F03A"), c("#0F1604"), c("#B4F03A"), c("#C0392B")),
            Pal("Eis", c("#161B21"), c("#1D242C"), c("#262F39"), c("#3A4754"),
                c("#EAF2F8"), c("#92A3B3"), c("#A6DCFF"), c("#0A1722"), c("#A6DCFF"), c("#C0392B")),
            Pal("Gold-Schwarz", c("#0D0D0D"), c("#151413"), c("#1E1C19"), c("#3A352C"),
                c("#F6F0E0"), c("#A89F8A"), c("#E6C15A"), c("#151005"), c("#E6C15A"), c("#C0392B")),
            Pal("Rosé", c("#1C1315"), c("#261A1D"), c("#322226"), c("#523840"),
                c("#F8EBE8"), c("#B79A9A"), c("#F2A58E"), c("#26100A"), c("#F2A58E"), c("#C0392B")),
            Pal("Sand (hell)", c("#EFE7DA"), c("#E4D9C7"), c("#F8F2E8"), c("#CDBFA8"),
                c("#2B2118"), c("#7D6F5E"), c("#B8651B"), c("#FFF8EE"), c("#B8651B"), c("#C0392B"), light = true),
            Pal("Amiga", c("#003A75"), c("#00448A"), c("#0055AA"), c("#6FA0D8"),
                c("#FFFFFF"), c("#A8C8EE"), c("#FF8800"), c("#000000"), c("#FF8800"), c("#C0392B")),
            Pal("Winamp", c("#1B1B1F"), c("#26262B"), c("#303036"), c("#4A4A52"),
                c("#D6E3D6"), c("#7F9A7F"), c("#00E600"), c("#001A00"), c("#00E600"), c("#C0392B")),
            Pal("Retro 70er", c("#2B2A1A"), c("#36341F"), c("#423F26"), c("#6B6633"),
                c("#F3E7C0"), c("#B3A877"), c("#E07A1F"), c("#1F1200"), c("#E07A1F"), c("#C0392B")),
            Pal("Schoko", c("#1C100B"), c("#25150E"), c("#321C13"), c("#5A3626"),
                c("#F6E4D6"), c("#B99A86"), c("#E0A878"), c("#2A140A"), c("#E0A878"), c("#C0392B")),
            Pal("Synthwave", c("#150A2B"), c("#1D0F3A"), c("#2A1450"), c("#5A2D9C"),
                c("#F4E8FF"), c("#B49AD8"), c("#FF3EA5"), c("#1A0010"), c("#FF3EA5"), c("#C0392B")),
            Pal("Nord", c("#2E3440"), c("#343B49"), c("#3B4252"), c("#4C566A"),
                c("#ECEFF4"), c("#9AA5B8"), c("#88C0D0"), c("#1D2530"), c("#88C0D0"), c("#C0392B")),
            Pal("Minze (hell)", c("#E4F1EC"), c("#D3E6DF"), c("#F2F9F6"), c("#A9CBBF"),
                c("#17332A"), c("#5F8074"), c("#1C9C78"), c("#FFFFFF"), c("#1C9C78"), c("#C0392B"), light = true),
            Pal("Matrix", c("#020A04"), c("#07130A"), c("#0C1E10"), c("#14502A"),
                c("#9DFFB4"), c("#4FA863"), c("#00FF55"), c("#00170A"), c("#00FF55"), c("#C0392B")),
            Pal("Abendrot", c("#1F1030"), c("#2A1640"), c("#3A1D4A"), c("#6B3A6E"),
                c("#FFEEDE"), c("#C9A0B0"), c("#FF7A45"), c("#240A00"), c("#FF7A45"), c("#C0392B")),
            Pal("Lavendel (hell)", c("#ECE8F6"), c("#DDD6EE"), c("#F6F3FC"), c("#BCB0DC"),
                c("#2A2146"), c("#7A6FA0"), c("#7A5CD6"), c("#FFFFFF"), c("#7A5CD6"), c("#C0392B"), light = true),
            Pal("Kirsche", c("#1A0A0E"), c("#240E14"), c("#32141C"), c("#5E2432"),
                c("#FBE6EA"), c("#C0959F"), c("#E8284F"), c("#FFFFFF"), c("#E8284F"), c("#C0392B")),
            Pal("Cyber", c("#0B0B10"), c("#12121A"), c("#1A1A24"), c("#3A3A52"),
                c("#F2F2FF"), c("#9A9AB8"), c("#FCEE0A"), c("#141400"), c("#FCEE0A"), c("#C0392B")),
            Pal("Solarized", c("#002B36"), c("#073642"), c("#0B3F4C"), c("#2A5A66"),
                c("#EEE8D5"), c("#93A1A1"), c("#B58900"), c("#002B36"), c("#B58900"), c("#C0392B")),
            Pal("Dracula", c("#1E1F29"), c("#282A36"), c("#323445"), c("#4D5070"),
                c("#F8F8F2"), c("#9AA0C8"), c("#BD93F9"), c("#1A1030"), c("#BD93F9"), c("#C0392B")),
            Pal("Cappuccino", c("#E6D5C3"), c("#D9C4AE"), c("#F3E9DC"), c("#BF9F82"),
                c("#3A2616"), c("#8A6C52"), c("#7A4A2A"), c("#FFFFFF"), c("#7A4A2A"), c("#C0392B"), light = true),
            Pal("Himmel (hell)", c("#E3EEF9"), c("#D2E3F4"), c("#F2F8FD"), c("#A8C6E4"),
                c("#14283F"), c("#5C7A9A"), c("#2A7DE1"), c("#FFFFFF"), c("#2A7DE1"), c("#C0392B"), light = true),
            Pal("Kupfer", c("#1A1412"), c("#231A17"), c("#2E211C"), c("#5A3D30"),
                c("#F4E6DC"), c("#B79C8C"), c("#D9774A"), c("#1F0D04"), c("#D9774A"), c("#C0392B")),
            Pal("Petrol", c("#0D2229"), c("#12303A"), c("#183E4A"), c("#2F6272"),
                c("#E6F2F4"), c("#8DB0B8"), c("#FF9F43"), c("#241200"), c("#FF9F43"), c("#C0392B")),
            Pal("Pflaume", c("#1D1020"), c("#281729"), c("#361E38"), c("#5E3A62"),
                c("#F6E8F4"), c("#BB98B8"), c("#E8B84A"), c("#2A1A00"), c("#E8B84A"), c("#C0392B")),
            Pal("Monochrom", c("#111111"), c("#181818"), c("#202020"), c("#3C3C3C"),
                c("#F2F2F2"), c("#9A9A9A"), c("#F2F2F2"), c("#111111"), c("#F2F2F2"), c("#C0392B")),
            Pal("Nordlicht", c("#0B1A2B"), c("#0E2134"), c("#12283D"), c("#2F6285"),
                c("#E6F7F2"), c("#8FB5B0"), c("#3DDC97"), c("#06231A"), c("#3DDC97"), c("#C0392B")),
            Pal("Sakura", c("#FBF1EE"), c("#FDF6F3"), c("#FFFAF8"), c("#E2B8B4"),
                c("#4A2C35"), c("#8A6670"), c("#C94A74"), c("#FFFFFF"), c("#C94A74"), c("#C0392B"), light = true),
            Pal("Vintage-Röhre", c("#2A1C12"), c("#322216"), c("#3A2819"), c("#7A5A38"),
                c("#F3E6CC"), c("#B39D78"), c("#D9A441"), c("#2A1C12"), c("#D9A441"), c("#C0392B")),
            Pal("Terminal", c("#000000"), c("#040A05"), c("#07130A"), c("#1D5A2C"),
                c("#B6FFC4"), c("#5FAE74"), c("#19E65A"), c("#00170A"), c("#19E65A"), c("#C0392B")),
            Pal("Wüste", c("#EFE3CF"), c("#F4E9D8"), c("#F8EFE0"), c("#C9B08A"),
                c("#3D2A1A"), c("#7D6A50"), c("#C4552D"), c("#FFFFFF"), c("#C4552D"), c("#C0392B"), light = true),
            Pal("Hochkontrast", c("#000000"), c("#080808"), c("#111111"), c("#8A8A8A"),
                c("#FFFFFF"), c("#C8C8C8"), c("#FFD400"), c("#000000"), c("#FFD400"), c("#C0392B")),
        )
    }

    fun indexOf(name: String): Int = all.indexOfFirst { it.name == name }.let { if (it < 0) 0 else it }

    fun get(name: String): Pal = all[indexOf(name)]

    /** Design mit Helligkeit: step -5 (dunkler) bis +5 (heller); Flaechen werden zu Schwarz/Weiss gemischt. */
    fun get(name: String, step: Int): Pal {
        val p = get(name)
        if (step == 0) return p
        val t = minOf(5, kotlin.math.abs(step)) * 0.07f
        val target = if (step > 0) Color.WHITE else Color.BLACK
        fun m(col: Int): Int = Color.rgb(
            (Color.red(col) + (Color.red(target) - Color.red(col)) * t).toInt(),
            (Color.green(col) + (Color.green(target) - Color.green(col)) * t).toInt(),
            (Color.blue(col) + (Color.blue(target) - Color.blue(col)) * t).toInt())
        return Pal(p.name, m(p.bg), m(p.panel), m(p.card), m(p.edge), p.fg, p.muted, p.acc, p.accTxt, p.warn,
            p.danger, p.light, p.mono)
    }
}
