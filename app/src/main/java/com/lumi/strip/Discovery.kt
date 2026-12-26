package com.lumi.strip

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.Inet4Address
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger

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

/** Що показати, поки триває перебір адрес. */
data class ScanProgress(val done: Int, val total: Int, val partial: Boolean)

private const val PROBE_CONNECT_MS = 900
private const val PROBE_READ_MS = 2500

/** Запасний варіант, коли mDNS мовчить: питає /json/info в усіх сусідніх адрес. */
suspend fun scanSubnets(
    subnets: List<Subnet>,
    onProgress: (ScanProgress) -> Unit = {},
    probe: suspend (String) -> WledInfo = { WledClient(it).getInfo(PROBE_CONNECT_MS, PROBE_READ_MS) },
    onFound: (WledInfo, String) -> Unit,
) {
    val plans = subnets.map { scanPlan(it.ip, it.prefix) }
    val hosts = plans.flatMap { it.hosts }.distinct()
    val partial = plans.any { it.partial }
    val done = AtomicInteger(0)
    onProgress(ScanProgress(0, hosts.size, partial))
    val sem = Semaphore(40)
    coroutineScope {
        hosts.forEach { h ->
            launch {
                sem.withPermit {
                    try {
                        onFound(probe(h), h)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                    onProgress(ScanProgress(done.incrementAndGet(), hosts.size, partial))
                }
            }
        }
    }
}

fun sameStrip(info: WledInfo, mac: String, name: String): Boolean =
    if (mac.isNotBlank() && info.mac.isNotBlank()) info.mac.equals(mac, ignoreCase = true)
    else name.isNotBlank() && info.name == name

/** Шукає свою стрічку за MAC-адресою (або за назвою, якщо MAC ще невідомий) і зупиняється на першому збігу. */
suspend fun findStrip(mac: String, name: String): String? {
    if (mac.isBlank() && name.isBlank()) return null
    val nets = LocalNet.subnets()
    if (nets.isEmpty()) return null
    return channelFlow {
        scanSubnets(nets) { info, host -> if (sameStrip(info, mac, name)) trySend(host) }
    }.firstOrNull()
}
