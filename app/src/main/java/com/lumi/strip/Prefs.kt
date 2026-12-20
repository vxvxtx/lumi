package com.lumi.strip

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("lumi", Context.MODE_PRIVATE)

    var host: String
        get() = sp.getString("host", "") ?: ""
        set(v) {
            sp.edit().putString("host", v).apply()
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
}
