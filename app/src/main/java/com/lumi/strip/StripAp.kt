package com.lumi.strip

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.PatternMatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.HttpURLConnection
import kotlin.coroutines.resume

/**
 * Під'єднує додаток до точки доступу стрічки (WLED-AP), не чіпаючи інтернет телефона.
 * Працює з Android 10; на старіших людина під'єднується в налаштуваннях Wi-Fi сама.
 */
class StripAp(ctx: Context) {
    private val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var callback: ConnectivityManager.NetworkCallback? = null

    /** Відкривач з'єднань через точку стрічки або null, якщо не вдалося чи людина відмовилась. */
    suspend fun join(password: String, timeoutMs: Int = 90_000): Opener? {
        if (Build.VERSION.SDK_INT < 29) return null
        release()
        val spec = WifiNetworkSpecifier.Builder()
            .setSsidPattern(PatternMatcher("WLED", PatternMatcher.PATTERN_PREFIX))
            .apply { if (password.isNotEmpty()) setWpa2Passphrase(password) }
            .build()
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()
        val net = suspendCancellableCoroutine<Network?> { cont ->
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (cont.isActive) cont.resume(network)
                }

                override fun onUnavailable() {
                    if (cont.isActive) cont.resume(null)
                }
            }
            callback = cb
            cont.invokeOnCancellation { release() }
            try {
                cm.requestNetwork(req, cb, timeoutMs)
            } catch (_: Exception) {
                callback = null
                if (cont.isActive) cont.resume(null)
            }
        }
        if (net == null) {
            release()
            return null
        }
        return { u -> net.openConnection(u) as HttpURLConnection }
    }

    @Synchronized
    fun release() {
        val cb = callback ?: return
        callback = null
        runCatching { cm.unregisterNetworkCallback(cb) }
    }
}
