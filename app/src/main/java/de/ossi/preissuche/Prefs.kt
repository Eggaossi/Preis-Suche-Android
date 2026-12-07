package de.ossi.preissuche

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Ein Eintrag im Kosten-Protokoll (zum Gegenpruefen mit der Claude Console). */
class LogEntry(
    val time: Long,
    val query: String,
    val model: String,
    val inTokens: Long,
    val outTokens: Long,
    val webSearches: Int,
    val cost: Double,
    val ok: Boolean,
    /** Ablauf/Fehler-Details (Runden, Abbruchgrund, letzte Worte) */
    val info: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("t", time).put("q", query).put("m", model).put("in", inTokens).put("out", outTokens)
        .put("ws", webSearches).put("c", cost).put("ok", ok).put("i", info)

    companion object {
        fun from(o: JSONObject) = LogEntry(o.optLong("t"), o.optString("q"), o.optString("m"),
            o.optLong("in"), o.optLong("out"), o.optInt("ws"), o.optDouble("c", 0.0), o.optBoolean("ok", true),
            o.optString("i"))
    }
}

/** Gespeicherte Einstellungen (nur in der App). Der API-Schluessel liegt verschluesselt (Android-Keystore). */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)

    var themeName: String
        get() = sp.getString("themeName", null) ?: Config.DEFAULT_THEME
        set(v) = sp.edit().putString("themeName", v).apply()

    var zoom: Int
        get() = sp.getInt("zoom", 100).coerceIn(Config.ZOOM_MIN, Config.ZOOM_MAX)
        set(v) = sp.edit().putInt("zoom", v.coerceIn(Config.ZOOM_MIN, Config.ZOOM_MAX)).apply()

    /** Helligkeit der Designs: -5 (dunkler) bis +5 (heller) */
    var brightness: Int
        get() = sp.getInt("brightness", 0).coerceIn(-5, 5)
        set(v) = sp.edit().putInt("brightness", v.coerceIn(-5, 5)).apply()

    /** Gesamtrahmen (Index in Frames.names), 0 = ohne */
    var frame: Int
        get() = sp.getInt("frame", Config.DEFAULT_FRAME).coerceIn(0, Frames.names.size - 1)
        set(v) = sp.edit().putInt("frame", v).apply()

    /** Knopf-Stil: 0 Flach, 1 3D, 2 3D-Glanz, 3 Kontur */
    var buttonStyle: Int
        get() = sp.getInt("buttonStyle", Config.DEFAULT_BUTTON_STYLE).coerceIn(0, 3)
        set(v) = sp.edit().putInt("buttonStyle", v).apply()

    // ---------- Suche ----------

    var model: Int
        get() = sp.getInt("model", 0).coerceIn(0, Config.MODELS.size - 1)
        set(v) = sp.edit().putInt("model", v).apply()

    var country: Int
        get() = sp.getInt("country", 0).coerceIn(0, Config.COUNTRIES.size - 1)
        set(v) = sp.edit().putInt("country", v).apply()

    var maxSearches: Int
        get() = sp.getInt("maxSearches", Config.DEFAULT_MAX_SEARCHES).coerceIn(1, 15)
        set(v) = sp.edit().putInt("maxSearches", v).apply()

    var wantNew: Boolean
        get() = sp.getBoolean("wantNew", true)
        set(v) = sp.edit().putBoolean("wantNew", v).apply()

    var wantUsed: Boolean
        get() = sp.getBoolean("wantUsed", false)
        set(v) = sp.edit().putBoolean("wantUsed", v).apply()

    /** Suchart: 0 = Handy laedt die Shop-Seiten, Claude liest sie (Vorgabe); 1 = KI-Websuche (alt). */
    var searchMode: Int
        get() = sp.getInt("searchMode", 0).coerceIn(0, 1)
        set(v) = sp.edit().putInt("searchMode", v).apply()

    /** Neue Websuche mit Filterung verwenden (wird automatisch false, wenn die API sie ablehnt). */
    var newTools: Boolean
        get() = sp.getBoolean("newTools", true)
        set(v) = sp.edit().putBoolean("newTools", v).apply()

    var onlyLocalShops: Boolean
        get() = sp.getBoolean("onlyLocal", false)
        set(v) = sp.edit().putBoolean("onlyLocal", v).apply()

    /** Letzte Suche (Text) und Antwort (JSON), damit nach Drehen/Neustart nichts weg ist. */
    var lastQuery: String
        get() = sp.getString("lastQuery", "") ?: ""
        set(v) = sp.edit().putString("lastQuery", v).apply()

    var lastResult: String
        get() = sp.getString("lastResult", "") ?: ""
        set(v) = sp.edit().putString("lastResult", v).apply()

    // ---------- Guthaben und Kosten ----------

    /** Eingetragenes Guthaben (z.B. nach dem Aufladen in der Console). */
    var balanceStart: Double
        get() = sp.getString("balanceStart", null)?.toDoubleOrNull() ?: Config.DEFAULT_BALANCE
        set(v) = sp.edit().putString("balanceStart", v.toString()).apply()

    /** Seit dem Eintragen verbraucht (von der App berechnet). */
    var spent: Double
        get() = sp.getString("spent", null)?.toDoubleOrNull() ?: 0.0
        set(v) = sp.edit().putString("spent", v.toString()).apply()

    var searchCount: Int
        get() = sp.getInt("searchCount", 0)
        set(v) = sp.edit().putInt("searchCount", v).apply()

    val balance: Double get() = balanceStart - spent

    /** Neues Guthaben eintragen: Zaehler beginnen von vorn (das Protokoll bleibt). */
    fun setBalance(v: Double) {
        sp.edit().putString("balanceStart", v.toString()).putString("spent", "0.0").putInt("searchCount", 0).apply()
    }

    fun addCost(e: LogEntry) {
        spent += e.cost
        searchCount += 1
        val arr = JSONArray().put(e.toJson())
        log().take(Config.LOG_MAX - 1).forEach { arr.put(it.toJson()) }
        sp.edit().putString("log", arr.toString()).apply()
    }

    /** Neueste zuerst. */
    fun log(): List<LogEntry> = try {
        val a = JSONArray(sp.getString("log", "[]") ?: "[]")
        (0 until a.length()).map { LogEntry.from(a.getJSONObject(it)) }
    } catch (_: Exception) {
        emptyList()
    }

    fun clearLog() = sp.edit().remove("log").apply()

    /** API-Schluessel: nur in der App, verschluesselt. Nie ins Repo. */
    var apiKey: String
        get() = sp.getString("apiKey", null)?.let { decrypt(it) } ?: ""
        set(v) = sp.edit().putString("apiKey", if (v.isBlank()) null else encrypt(v.trim())).apply()

    fun uiSignature() = "$themeName|$zoom|$brightness|$frame|$buttonStyle"

    // ---------- Verschluesselung (AES-GCM, Schluessel im Android-Keystore, verlaesst das Handy nicht) ----------

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secret())
        val out = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(s: String): String? = try {
        val (iv, data) = s.split(":", limit = 2)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val ALIAS = "preissuche_apikey"
    }
}
