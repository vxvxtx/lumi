package com.lumi.strip

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("lumi", Context.MODE_PRIVATE)

    var host: String
        get() = sp.getString("host", "") ?: ""
        set(v) {
            sp.edit().putString("host", v).apply()
        }

    /** MAC-адреса стрічки: за нею Lumi знаходить її після зміни IP або мережі. */
    var mac: String
        get() = sp.getString("mac", "") ?: ""
        set(v) {
            sp.edit().putString("mac", v).apply()
        }

    /** Швидкі кольори користувача: hex через кому; порожньо = стандартні. */
    var swatchCsv: String
        get() = sp.getString("swatches", "") ?: ""
        set(v) {
            sp.edit().putString("swatches", v).apply()
        }

    var name: String
        get() = sp.getString("name", "") ?: ""
        set(v) {
            sp.edit().putString("name", v).apply()
        }

    var repo: String
        get() = sp.getString("repo", null) ?: BuildConfig.GITHUB_REPO
        set(v) {
            sp.edit().putString("repo", v).apply()
        }

    var lastUpdateCheck: Long
        get() = sp.getLong("lastCheck", 0L)
        set(v) {
            sp.edit().putLong("lastCheck", v).apply()
        }

    var token: String
        get() = sp.getString("token", "") ?: ""
        set(v) {
            sp.edit().putString("token", v.trim()).apply()
        }

    /** SHA-256 від PIN із сіллю; порожній рядок = PIN вимкнено. */
    var pinHash: String
        get() = sp.getString("pin", "") ?: ""
        set(v) {
            sp.edit().putString("pin", v).apply()
        }

    private fun salt(): String {
        var s = sp.getString("salt", null)
        if (s == null) {
            s = java.util.UUID.randomUUID().toString()
            sp.edit().putString("salt", s).apply()
        }
        return s
    }

    fun hashPin(pin: String): String {
        val d = java.security.MessageDigest.getInstance("SHA-256").digest((salt() + pin).toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    var mqttHost: String
        get() = sp.getString("mqttHost", "") ?: ""
        set(v) { sp.edit().putString("mqttHost", v.trim()).apply() }

    var mqttPort: Int
        get() = sp.getInt("mqttPort", 1883)
        set(v) { sp.edit().putInt("mqttPort", v).apply() }

    var mqttUser: String
        get() = sp.getString("mqttUser", "") ?: ""
        set(v) { sp.edit().putString("mqttUser", v.trim()).apply() }

    var mqttPass: String
        get() = sp.getString("mqttPass", "") ?: ""
        set(v) { sp.edit().putString("mqttPass", v).apply() }

    var mqttTopic: String
        get() {
            var t = sp.getString("mqttTopic", null)
            if (t.isNullOrBlank()) {
                t = "lumi-" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                sp.edit().putString("mqttTopic", t).apply()
            }
            return t
        }
        set(v) { sp.edit().putString("mqttTopic", v.trim().trim('/')).apply() }

    fun mqttCfg() = MqttCfg(mqttHost, mqttPort, mqttUser, mqttPass, mqttTopic)

    fun saveNamed(key: String, list: List<Named>) {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(org.json.JSONObject().put("i", it.id).put("n", it.name)) }
        sp.edit().putString("cache_$key", arr.toString()).apply()
    }

    fun loadNamed(key: String): List<Named> {
        val s = sp.getString("cache_$key", null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(s)
            (0 until arr.length()).map { Named(arr.getJSONObject(it).getInt("i"), arr.getJSONObject(it).getString("n")) }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
