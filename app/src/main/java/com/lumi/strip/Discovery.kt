package com.lumi.strip

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.Inet4Address
import java.util.ArrayDeque

/** Пошук WLED через mDNS (_wled._tcp). */
class NsdFinder(
    ctx: Context,
    private val onFound: (name: String, host: String) -> Unit,
) {
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.DiscoveryListener? = null
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start() {
        stop()
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                enqueue(serviceInfo)
            }
        }
        listener = l
        try {
            nsd.discoverServices("_wled._tcp", NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        val l = listener
        listener = null
        if (l != null) {
            try {
                nsd.stopServiceDiscovery(l)
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    private fun enqueue(info: NsdServiceInfo) {
        queue.add(info)
        next()
    }

    @Synchronized
    private fun next() {
        if (resolving) return
        val info = queue.poll() ?: return
        resolving = true
        try {
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    done()
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    val addr = serviceInfo.host
                    if (addr is Inet4Address) {
                        val ip = addr.hostAddress
                        if (ip != null) onFound(serviceInfo.serviceName, ip)
                    }
                    done()
                }
            })
        } catch (_: Exception) {
            resolving = false
        }
    }

    @Synchronized
    private fun done() {
        resolving = false
        next()
    }
}

fun localIpv4(ctx: Context): String? {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val net = cm.activeNetwork ?: return null
    val lp = cm.getLinkProperties(net) ?: return null
    return lp.linkAddresses
        .map { it.address }
        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
        ?.hostAddress
}

/** Запасний варіант: перебір усіх адрес у підмережі /24 і запит /json/info. */
suspend fun scanSubnet(ctx: Context, onFound: (name: String, host: String) -> Unit) {
    val ip = localIpv4(ctx) ?: return
    val prefix = ip.substringBeforeLast('.')
    val sem = Semaphore(48)
    coroutineScope {
        (1..254).map { i ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    val h = "$prefix.$i"
                    try {
                        val info = WledClient(h).getInfo(900)
                        onFound(info.name, h)
                    } catch (_: Exception) {
                    }
                }
            }
        }.awaitAll()
    }
}
