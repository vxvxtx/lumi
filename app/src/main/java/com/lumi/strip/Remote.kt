package com.lumi.strip

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttException
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.util.UUID
import javax.net.ssl.SSLException

const val MQTT_TLS_PORT = 8883

/** port — порт для самої стрічки (WLED не вміє TLS). Додаток при tls = true ходить на 8883. */
data class MqttCfg(
    val host: String = "",
    val port: Int = 1883,
    val user: String = "",
    val pass: String = "",
    val topic: String = "",
    val tls: Boolean = true,
) {
    val ready: Boolean get() = host.isNotBlank() && topic.isNotBlank()
    val uri: String get() = if (tls) "ssl://$host:$MQTT_TLS_PORT" else "tcp://$host:$port"

    fun problem(): String? = Validate.broker(host) ?: Validate.port(port.toString()) ?: Validate.topic(topic)
        ?: Validate.mqttUser(user) ?: Validate.mqttPass(pass)
}

/** Код доступу: переносить налаштування віддаленого керування на інший телефон. */
object ShareCode {
    private const val PREFIX = "lumi1."

    fun make(c: MqttCfg, name: String, mac: String): String {
        val o = JSONObject().put("h", c.host).put("p", c.port).put("u", c.user).put("s", c.pass)
            .put("t", c.topic).put("e", c.tls).put("n", name).put("m", mac)
        val b = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(o.toString().toByteArray(Charsets.UTF_8))
        return PREFIX + b
    }

    data class Access(val cfg: MqttCfg, val name: String, val mac: String)

    fun parse(text: String): Access? = runCatching {
        val m = Regex("lumi1\\.([A-Za-z0-9_-]+)").find(text) ?: return null
        val o = JSONObject(String(java.util.Base64.getUrlDecoder().decode(m.groupValues[1]), Charsets.UTF_8))
        val cfg = MqttCfg(
            o.getString("h"), o.getInt("p"), o.optString("u"), o.optString("s"), o.getString("t"), o.optBoolean("e", true),
        )
        if (cfg.problem() != null) null else Access(cfg, o.optString("n"), o.optString("m"))
    }.getOrNull()
}

enum class BrokerState { CONNECTING, READY, NO_BROKER, REFUSED, TLS_FAILED }

/**
 * Віддалений канал до WLED через MQTT-брокер. Команди йдуть JSON-ом у "<topic>/api". Стан приходить
 * із "/g" (яскравість), "/c" (колір), "/v" (XML), а "/status" каже, чи сама стрічка на зв'язку:
 * online пише стрічка, offline за неї пише брокер, коли вона зникає.
 */
class MqttLink(
    private val cfg: MqttCfg,
    private val scope: CoroutineScope,
    private val onMessage: (leaf: String, payload: String, retained: Boolean) -> Unit,
    private val onState: (BrokerState) -> Unit,
) {
    @Volatile
    private var client: MqttAsyncClient? = null

    @Volatile
    private var closed = false
    private var job: Job? = null

    fun start() {
        job = scope.launch(Dispatchers.IO) {
            var wait = 2_000L
            while (isActive && !closed) {
                // Після вдалого першого з'єднання перепідключенням займається сам клієнт
                if (connectOnce()) return@launch
                delay(wait)
                wait = (wait * 2).coerceAtMost(30_000L)
            }
        }
    }

    private suspend fun connectOnce(): Boolean {
        val c = MqttAsyncClient(cfg.uri, "lumi-" + UUID.randomUUID().toString().take(8), MemoryPersistence())
        c.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                try {
                    val t = LEAVES.map { "${cfg.topic}/$it" }.toTypedArray()
                    c.subscribe(t, IntArray(t.size))
                    onState(BrokerState.READY)
                } catch (_: Exception) {
                    onState(BrokerState.NO_BROKER)
                }
            }

            override fun connectionLost(cause: Throwable?) {
                if (!closed) onState(BrokerState.NO_BROKER)
            }

            override fun messageArrived(t: String?, message: MqttMessage?) {
                if (t == null || message == null || closed) return
                val leaf = t.removePrefix(cfg.topic + "/")
                onMessage(leaf, String(message.payload, Charsets.UTF_8), message.isRetained)
            }

            override fun deliveryComplete(token: IMqttDeliveryToken?) {}
        })
        val o = MqttConnectOptions().apply {
            isCleanSession = true
            isAutomaticReconnect = true
            maxReconnectDelay = 30_000
            connectionTimeout = 10
            keepAliveInterval = 30
            isHttpsHostnameVerificationEnabled = true
            if (cfg.user.isNotBlank()) {
                userName = cfg.user
                password = cfg.pass.toCharArray()
            }
        }
        client = c
        return try {
            runInterruptible { c.connect(o).waitForCompletion(12_000) }
            true
        } catch (e: MqttException) {
            if (!closed) onState(stateOf(e))
            dispose(c)
            false
        }
    }

    private fun stateOf(e: MqttException): BrokerState = when {
        e.cause is SSLException -> BrokerState.TLS_FAILED
        e.reasonCode == MqttException.REASON_CODE_FAILED_AUTHENTICATION.toInt() ||
            e.reasonCode == MqttException.REASON_CODE_NOT_AUTHORIZED.toInt() -> BrokerState.REFUSED
        else -> BrokerState.NO_BROKER
    }

    /** QoS 1: брокер підтверджує, що прийняв команду. */
    fun publish(json: String): Boolean {
        val c = client ?: return false
        if (!c.isConnected) return false
        return try {
            c.publish("${cfg.topic}/api", MqttMessage(json.toByteArray(Charsets.UTF_8)).apply { qos = 1 })
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun dispose(c: MqttAsyncClient) {
        runCatching { c.setCallback(null) }
        runCatching { c.disconnectForcibly(200, 200) }
        runCatching { c.close(true) }
    }

    fun close() {
        closed = true
        job?.cancel()
        val c = client
        client = null
        if (c != null) Thread { dispose(c) }.start()
    }

    private companion object {
        val LEAVES = listOf("g", "c", "v", "status")
    }
}
