package com.lumi.strip

import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID

data class MqttCfg(
    val host: String = "",
    val port: Int = 1883,
    val user: String = "",
    val pass: String = "",
    val topic: String = "",
) {
    val ready: Boolean get() = host.isNotBlank() && topic.isNotBlank()
}

/**
 * Віддалений канал до WLED через MQTT-брокер. Команди йдуть JSON-ом у "<topic>/api",
 * стан приходить із "<topic>/g" (яскравість), "/c" (колір) та "/v" (XML зі станом).
 */
class MqttLink(
    private val onMessage: (topic: String, payload: String) -> Unit,
    private val onStatus: (connected: Boolean) -> Unit,
) {
    private var client: MqttAsyncClient? = null
    private var topic = ""

    /** Блокує потік до підключення, тож викликати з фонового потоку. */
    fun connect(cfg: MqttCfg) {
        close()
        topic = cfg.topic
        val c = MqttAsyncClient(
            "tcp://${cfg.host}:${cfg.port}",
            "lumi-" + UUID.randomUUID().toString().take(8),
            MemoryPersistence(),
        )
        c.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                try {
                    c.subscribe(arrayOf("$topic/g", "$topic/c", "$topic/v"), intArrayOf(0, 0, 0))
                } catch (_: Exception) {
                }
                onStatus(true)
            }

            override fun connectionLost(cause: Throwable?) {
                onStatus(false)
            }

            override fun messageArrived(t: String?, message: MqttMessage?) {
                if (t != null && message != null) onMessage(t, String(message.payload, Charsets.UTF_8))
            }

            override fun deliveryComplete(token: IMqttDeliveryToken?) {}
        })
        val o = MqttConnectOptions().apply {
            isCleanSession = true
            isAutomaticReconnect = true
            connectionTimeout = 8
            keepAliveInterval = 30
            if (cfg.user.isNotBlank()) {
                userName = cfg.user
                password = cfg.pass.toCharArray()
            }
        }
        client = c
        try {
            c.connect(o).waitForCompletion(10_000)
        } catch (e: Exception) {
            onStatus(false)
        }
    }

    fun publish(json: String) {
        val c = client ?: return
        if (!c.isConnected) return
        try {
            c.publish("$topic/api", MqttMessage(json.toByteArray(Charsets.UTF_8)).apply { qos = 0 })
        } catch (_: Exception) {
        }
    }

    fun close() {
        val c = client
        client = null
        if (c != null) {
            try {
                c.setCallback(null)
                if (c.isConnected) c.disconnect(0)
                c.close()
            } catch (_: Exception) {
            }
        }
    }
}
