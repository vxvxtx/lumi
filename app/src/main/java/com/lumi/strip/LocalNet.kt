package com.lumi.strip

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CopyOnWriteArrayList

data class Subnet(val ip: String, val prefix: Int)

/**
 * Знає всі Wi-Fi мережі телефона, навіть ті, де немає інтернету. Android у такому разі
 * пускає трафік через мобільні дані, тому запити до стрічки прив'язуємо до Wi-Fi явно.
 */
object LocalNet {
    private lateinit var cm: ConnectivityManager
    private val wifi = CopyOnWriteArrayList<Network>()
    private val names = Regex("^(wlan|swlan|ap|softap|wifi|eth)\\d*.*")

    fun init(ctx: Context) {
        if (::cm.isInitialized) return
        cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching {
            cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    wifi.addIfAbsent(network)
                }

                override fun onLost(network: Network) {
                    wifi.remove(network)
                }
            })
        }
    }

    private fun covers(la: LinkAddress, ip: IntArray): Boolean {
        val a = (la.address as? Inet4Address)?.address ?: return false
        var bits = la.prefixLength
        for (i in 0..3) {
            val m = bits.coerceIn(0, 8)
            val mask = (0xFF shl (8 - m)) and 0xFF
            if ((a[i].toInt() and mask) != (ip[i] and mask)) return false
            bits -= 8
        }
        return true
    }

    /** Способи дістатися стрічки: спершу через Wi-Fi, потім як вирішить система (наприклад, роздача з телефона). */
    fun openers(host: String): List<Opener> {
        if (!::cm.isInitialized) return listOf(Http.direct)
        val ip = Validate.ipv4(host.substringBefore(':'))
        val nets = wifi.filter { n ->
            ip == null || cm.getLinkProperties(n)?.linkAddresses?.any { covers(it, ip) } == true
        }
        return nets.map<Network, Opener> { n -> { u -> n.openConnection(u) as HttpURLConnection } } + Http.direct
    }

    /** Локальні мережі: Wi-Fi і точка доступу самого телефона, без мобільної. */
    fun subnets(): List<Subnet> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && names.matches(it.name) }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { ia ->
                val a = ia.address as? Inet4Address ?: return@mapNotNull null
                val s = a.hostAddress ?: return@mapNotNull null
                if (Validate.isLocalHost(s) || s.startsWith("4.3.2.")) Subnet(s, ia.networkPrefixLength.toInt()) else null
            }
            .distinct()
    }.getOrDefault(emptyList())
}
