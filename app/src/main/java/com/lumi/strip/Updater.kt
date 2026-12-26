package com.lumi.strip

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest

data class ReleaseInfo(val version: String, val notes: String, val apkUrl: String?, val apiAssetUrl: String? = null)

object Updater {
    private const val MAX_APK = 100L * 1024 * 1024

    suspend fun fetchLatest(repo: String, token: String = ""): ReleaseInfo {
        Validate.repo(repo)?.let { throw IOException(it) }
        val headers = buildMap {
            put("Accept", "application/vnd.github+json")
            put("User-Agent", "Lumi-App")
            if (token.isNotBlank()) put("Authorization", "Bearer ${token.trim()}")
        }
        val body = try {
            Http.text("https://api.github.com/repos/${repo.trim()}/releases/latest", headers = headers, connectMs = 8000)
        } catch (e: HttpCodeException) {
            throw IOException(
                when (e.code) {
                    401 -> "токен недійсний"
                    403, 429 -> "GitHub тимчасово обмежив запити, спробуй пізніше"
                    404 -> if (token.isBlank()) "релізів не знайдено (для приватного репозиторію потрібен токен)" else "релізів не знайдено"
                    else -> "GitHub відповів ${e.code}"
                }
            )
        }
        return parseRelease(JSONObject(body))
    }

    fun parseRelease(o: JSONObject): ReleaseInfo {
        val assets = o.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") }
        return ReleaseInfo(
            o.optString("tag_name", "").removePrefix("v"),
            o.optString("body", "").trim(),
            apk?.optString("browser_download_url"),
            apk?.optString("url"),
        )
    }

    fun isNewer(remote: String, local: String): Boolean {
        fun parts(s: String): List<Int> =
            s.trim().removePrefix("v").split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Файл може прийти лише з GitHub, навіть після редіректу. */
    fun trustedSource(url: String): Boolean = runCatching {
        val u = URL(url)
        val h = u.host.lowercase()
        u.protocol == "https" && listOf("github.com", "githubusercontent.com").any { h == it || h.endsWith(".$it") }
    }.getOrDefault(false)

    suspend fun download(ctx: Context, rel: ReleaseInfo, token: String, onProgress: (Float) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "lumi-update.apk")
        val priv = token.isNotBlank() && rel.apiAssetUrl != null
        var url = if (priv) rel.apiAssetUrl!! else rel.apkUrl ?: throw IOException("немає APK у релізі")
        for (hop in 0..5) {
            if (!trustedSource(url)) throw IOException("файл не з GitHub")
            // Токен отримує лише сам GitHub, а не сховище, на яке він перенаправляє
            val headers = buildMap {
                put("User-Agent", "Lumi-App")
                if (priv && hop == 0) {
                    put("Authorization", "Bearer ${token.trim()}")
                    put("Accept", "application/octet-stream")
                }
            }
            url = Http.download(url, out, headers, MAX_APK, onProgress) ?: return out
        }
        throw IOException("забагато редіректів")
    }

    /** Новий APK має знати поточний ключ: або підписаний ним, або ключ замінено офіційно (з історією підписів). */
    fun signerTrusted(installed: Set<String>, apkHistory: Set<String>): Boolean =
        installed.isNotEmpty() && apkHistory.containsAll(installed)

    /** null = файл справжній, інакше причина відмови. */
    fun verify(ctx: Context, apk: File): String? {
        val pm = ctx.packageManager

        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val new = pm.getPackageArchiveInfo(apk.path, flags) ?: return "файл пошкоджений"
        val cur = pm.getPackageInfo(ctx.packageName, flags)
        if (new.packageName != ctx.packageName) return "це інший додаток"
        if (PackageInfoCompat.getLongVersionCode(new) < PackageInfoCompat.getLongVersionCode(cur)) return "це старіша версія"
        return if (signerTrusted(certs(cur, false), certs(new, true))) null else "підпис файлу не збігається з Lumi"
    }

    private fun certs(p: PackageInfo, history: Boolean): Set<String> {
        val list = if (Build.VERSION.SDK_INT >= 28) {
            val si = p.signingInfo ?: return emptySet()
            if (history && !si.hasMultipleSigners()) si.signingCertificateHistory else si.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            p.signatures
        }
        return list.orEmpty().map { s ->
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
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
