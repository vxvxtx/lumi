package com.lumi.strip

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicReference

class HttpCodeException(val code: Int) : IOException("відповідь $code")

typealias Opener = (URL) -> HttpURLConnection

/**
 * Єдиний мережевий клієнт: таймаути, скасування разом із корутиною, межа розміру відповіді.
 * Без шифрування дозволені лише адреси домашньої мережі.
 */
object Http {
    val direct: Opener = { it.openConnection() as HttpURLConnection }

    fun checkAllowed(url: URL) {
        if (url.protocol == "https") return
        if (url.protocol == "http" && Validate.isLocalHost(url.host)) return
        throw IOException("незашифроване з'єднання дозволене лише в домашній мережі")
    }

    private suspend fun <T> run(url: URL, open: Opener, block: (HttpURLConnection) -> T): T {
        checkAllowed(url)
        return suspendCancellableCoroutine { cont ->
            val ref = AtomicReference<HttpURLConnection?>()
            val io = Dispatchers.IO.asExecutor()
            cont.invokeOnCancellation {
                val c = ref.get()
                if (c != null) io.execute { runCatching { c.disconnect() } }
            }
            io.execute {
                val r = runCatching {
                    val c = open(url)
                    ref.set(c)
                    if (!cont.isActive) throw IOException("скасовано")
                    try {
                        block(c)
                    } finally {
                        c.disconnect()
                    }
                }
                cont.resumeWith(r)
            }
        }
    }

    private fun readLimited(input: InputStream, max: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > max) throw IOException("завелика відповідь")
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    suspend fun text(
        url: String,
        method: String = "GET",
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
        connectMs: Int = 3500,
        readMs: Int = connectMs,
        maxBytes: Int = 512 * 1024,
        open: Opener = direct,
    ): String = run(URL(url), open) { c ->
        c.connectTimeout = connectMs
        c.readTimeout = readMs
        c.requestMethod = method
        c.instanceFollowRedirects = false
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
        }
        val code = c.responseCode
        if (code !in 200..299) throw HttpCodeException(code)
        c.inputStream.use { readLimited(it, maxBytes) }
    }

    /** Завантажує файл. Повертає адресу редіректу або null, якщо файл уже записано. */
    suspend fun download(
        url: String,
        out: File,
        headers: Map<String, String>,
        maxBytes: Long,
        onProgress: (Float) -> Unit,
    ): String? = run(URL(url), direct) { c ->
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.instanceFollowRedirects = false
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        val code = c.responseCode
        if (code in 300..399) {
            return@run c.getHeaderField("Location") ?: throw IOException("порожній редірект")
        }
        if (code !in 200..299) throw HttpCodeException(code)
        val total = c.contentLengthLong
        var done = 0L
        c.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    done += n
                    if (done > maxBytes) throw IOException("файл завеликий")
                    o.write(buf, 0, n)
                    if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        if (total > 0 && done != total) throw IOException("файл завантажився не повністю")
        null
    }

    /** Зрозуміле пояснення замість технічного тексту винятку. */
    fun explain(e: Throwable): String = when (e) {
        is SocketTimeoutException -> "немає відповіді"
        is UnknownHostException -> "немає інтернету або адресу не знайдено"
        is NoRouteToHostException, is ConnectException -> "пристрій недоступний"
        is HttpCodeException -> if (e.code == 401) "потрібен PIN або токен" else "відповідь ${e.code}"
        else -> e.message ?: "помилка мережі"
    }
}
