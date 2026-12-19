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
}
