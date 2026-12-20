package com.lumi.strip

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(val version: String, val notes: String, val apkUrl: String?, val apiAssetUrl: String? = null)

object Updater {

    fun fetchLatest(repo: String, token: String = ""): ReleaseInfo {
        val conn = URL("https://api.github.com/repos/${repo.trim()}/releases/latest")
            .openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "Lumi-App")
            if (token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer ${token.trim()}")
            val code = conn.responseCode
            if (code == 401) throw IOException("токен недійсний")
            if (code == 404) throw IOException(if (token.isBlank()) "релізів не знайдено (для приватного репозиторію потрібен токен)" else "релізів не знайдено")
            if (code !in 200..299) throw IOException("GitHub відповів $code")
            val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = o.optString("tag_name", "")
            var apk: String? = null
            var apiUrl: String? = null
            val assets = o.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    if (a.optString("name").endsWith(".apk")) {
                        apk = a.optString("browser_download_url")
                        apiUrl = a.optString("url")
                        break
                    }
                }
            }
            return ReleaseInfo(tag.removePrefix("v"), o.optString("body", "").trim(), apk, apiUrl)
        } finally {
            conn.disconnect()
        }
    }

    fun isNewer(remote: String, local: String): Boolean {
        fun parts(s: String): List<Int> =
            s.trim().removePrefix("v").split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

        val a = parts(remote)
        val b = parts(local)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun download(ctx: Context, rel: ReleaseInfo, token: String, onProgress: (Float) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "lumi-update.apk")
        val priv = token.isNotBlank() && rel.apiAssetUrl != null
        var url = if (priv) rel.apiAssetUrl!! else rel.apkUrl ?: throw IOException("немає APK у релізі")
        var first = true
        var hops = 0
        while (true) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "Lumi-App")
                if (priv && first) {
                    conn.setRequestProperty("Authorization", "Bearer ${token.trim()}")
                    conn.setRequestProperty("Accept", "application/octet-stream")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    // редірект на підписане сховище: токен туди не передаємо
                    url = conn.getHeaderField("Location") ?: throw IOException("порожній редірект")
                    first = false
                    if (++hops > 5) throw IOException("забагато редіректів")
                    continue
                }
                if (code !in 200..299) throw IOException("HTTP $code")
                val total = conn.contentLengthLong
                var done = 0L
                conn.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
                return out
            } finally {
                conn.disconnect()
            }
        }
    }

    /** false, якщо треба спершу дозволити встановлення з цього додатка. */
    fun install(ctx: Context, apk: File): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(uri, "application/vnd.android.package-archive")
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        return true
    }
}
