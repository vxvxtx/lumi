package com.lumi.strip

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** Клієнт проти маленького сервера, який поводиться як WLED. */
class NetTest {
    private class Reply(val code: Int, val delayMs: Long, val body: () -> String)

    private lateinit var srv: ServerSocket
    private val replies = ConcurrentHashMap<String, Reply>()
    private val bodies = CopyOnWriteArrayList<String>()
    private val host get() = "127.0.0.1:${srv.localPort}"
    private val client get() = WledClient(host, listOf(Http.direct))

    private fun reply(path: String, code: Int = 200, delayMs: Long = 0, body: () -> String) {
        replies[path] = Reply(code, delayMs, body)
    }

    @Before
    fun up() {
        srv = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!srv.isClosed) {
                val sock = runCatching { srv.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        sock.use {
                            val r = it.getInputStream().bufferedReader()
                            val path = r.readLine().split(' ')[1]
                            var len = 0
                            while (true) {
                                val h = r.readLine()
                                if (h.isNullOrEmpty()) break
                                if (h.startsWith("Content-Length:", true)) len = h.substringAfter(':').trim().toInt()
                            }
                            val buf = CharArray(len)
                            var n = 0
                            while (n < len) n += r.read(buf, n, len - n)
                            bodies.add(String(buf))
                            val a = replies[path] ?: Reply(404, 0) { "" }
                            Thread.sleep(a.delayMs)
                            val b = a.body().toByteArray()
                            it.getOutputStream().write("HTTP/1.1 ${a.code} X\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray() + b)
                        }
                    }
                }
            }
        }
    }

    @After
    fun down() = srv.close()

    @Test
    fun commandReturnsConfirmedState() = runBlocking {
        reply("/json/state") { """{"state":{"on":true,"bri":42},"info":{}}""" }
        val st = client.command(JSONObject().put("bri", 42))
        assertEquals(42, st?.bri)
        assertTrue(JSONObject(bodies.single()).getBoolean("v"))
    }

    @Test
    fun oldAnswerWithoutStateIsNotAnError() = runBlocking {
        reply("/json/state") { """{"success":true}""" }
        assertEquals(null, client.command(JSONObject().put("on", true)))
    }

    @Test
    fun secondRouteIsTriedWhenFirstFails() = runBlocking {
        reply("/json/info") { """{"name":"x","leds":{"count":300},"mac":"aa"}""" }
        val c = WledClient(host, listOf({ throw IOException("EPERM") }, Http.direct))
        assertEquals(300, c.getInfo().ledCount)
    }

    @Test
    fun otherDevicesAreNotStrips() = runBlocking {
        reply("/json/info") { """{"model":"router"}""" }
        try {
            client.getInfo()
            fail()
        } catch (_: IOException) {
        }
    }

    @Test
    fun errorsAndLimits() = runBlocking {
        reply("/json/cfg", code = 401) { "{}" }
        try {
            client.getCfg()
            fail()
        } catch (e: HttpCodeException) {
            assertEquals(401, e.code)
        }
        reply("/big") { "x".repeat(5000) }
        try {
            Http.text("http://$host/big", maxBytes = 1000)
            fail()
        } catch (e: IOException) {
            assertEquals("завелика відповідь", e.message)
        }
    }

    @Test
    fun slowStripTimesOut() = runBlocking {
        reply("/json/state", delayMs = 1500) { "{}" }
        try {
            client.getState(300)
            fail()
        } catch (_: SocketTimeoutException) {
        }
    }

    @Test
    fun cancelDoesNotWaitForTimeout() = runBlocking {
        reply("/json/state", delayMs = 5000) { "{}" }
        val c = client
        val job = launch(Dispatchers.Default) { runCatching { c.getState(8000) } }
        delay(300)
        val t = System.currentTimeMillis()
        job.cancelAndJoin()
        assertTrue(System.currentTimeMillis() - t < 1000)
    }

    @Test
    fun plainHttpOutsideHomeIsRefused() = runBlocking {
        try {
            Http.text("http://example.com/")
            fail()
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("домашній"))
        }
    }

    @Test
    fun scanReportsProgressAndFinds() = runBlocking {
        val found = CopyOnWriteArrayList<String>()
        val prog = CopyOnWriteArrayList<ScanProgress>()
        scanSubnets(
            listOf(Subnet("192.168.1.5", 29)),
            onProgress = { prog.add(it) },
            probe = { if (it.endsWith(".3")) WledInfo("s", "1", 1, "m") else throw IOException() },
        ) { _, h -> found.add(h) }
        assertEquals(listOf("192.168.1.3"), found.toList())
        assertEquals(5, prog.maxOf { it.done })
        assertEquals(5, prog.first().total)
    }

    // ---- справжній брокер; у CI його адреса в MQTT_TEST_PORT ----

    private fun waitFor(what: String, ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            if (System.currentTimeMillis() > end) fail("не дочекались: $what")
            Thread.sleep(50)
        }
    }

    @Test
    fun brokerTellsWhetherStripIsOnline() {
        val port = System.getenv("MQTT_TEST_PORT")?.toIntOrNull()
        assumeTrue(port != null)
        val scope = CoroutineScope(SupervisorJob())
        val got = CopyOnWriteArrayList<Triple<String, String, Boolean>>()
        val states = CopyOnWriteArrayList<BrokerState>()
        val topic = "lumi-test-${System.nanoTime()}"

        // «Стрічка»: така сама остання воля й збережений статус, як у WLED
        val strip = org.eclipse.paho.client.mqttv3.MqttAsyncClient("tcp://127.0.0.1:$port", "strip$topic", null)
        val cmds = CopyOnWriteArrayList<String>()
        val opt = org.eclipse.paho.client.mqttv3.MqttConnectOptions().apply {
            setWill("$topic/status", "offline".toByteArray(), 0, true)
        }
        strip.connect(opt).waitForCompletion()
        strip.subscribe("$topic/api", 0) { _, m -> cmds.add(String(m.payload)) }.waitForCompletion()
        strip.publish("$topic/status", "online".toByteArray(), 0, true).waitForCompletion()

        val link = MqttLink(
            MqttCfg("127.0.0.1", port!!, topic = topic, tls = false), scope,
            { l, p, r -> got.add(Triple(l, p, r)) }, { states.add(it) },
        )
        link.start()
        waitFor("статус online") { Triple("status", "online", true) in got }
        assertEquals(BrokerState.READY, states.last())
        assertTrue(link.publish("""{"on":true}"""))
        waitFor("команда на стрічці") { cmds.contains("""{"on":true}""") }
        strip.disconnectForcibly(0, 0, false) // зникло живлення
        waitFor("статус offline") { got.any { it.first == "status" && it.second == "offline" } }
        link.close()
    }

    @Test
    fun missingBrokerIsReported() {
        val states = CopyOnWriteArrayList<BrokerState>()
        val link = MqttLink(MqttCfg("127.0.0.1", 1, topic = "t", tls = false), CoroutineScope(SupervisorJob()), { _, _, _ -> }, { states.add(it) })
        link.start()
        waitFor("помилка") { BrokerState.NO_BROKER in states }
        link.close()
    }

    /** Перевіряє сертифікат і порт 8883 справжнього брокера: без логіна він має відмовити, а не впасти на TLS. */
    @Test
    fun flespiTlsHandshake() {
        assumeTrue(System.getenv("MQTT_TEST_PORT") != null)
        val states = CopyOnWriteArrayList<BrokerState>()
        val link = MqttLink(
            MqttCfg("mqtt.flespi.io", 1883, "lumi-ci-no-such-token", "x", "t"), CoroutineScope(SupervisorJob()), { _, _, _ -> }, { states.add(it) },
        )
        link.start()
        waitFor("відповідь брокера", 20_000) { states.isNotEmpty() }
        link.close()
        assertEquals(BrokerState.REFUSED, states.first())
    }
}
