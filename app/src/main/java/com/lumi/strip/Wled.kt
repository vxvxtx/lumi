package com.lumi.strip

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

data class Rgb(val r: Int, val g: Int, val b: Int)

data class WledState(
    val on: Boolean = false,
    val bri: Int = 128,
    val color: Rgb = Rgb(255, 140, 40),
    val fx: Int = 0,
    val speed: Int = 128,
    val intensity: Int = 128,
    val pal: Int = 0,
    val nlOn: Boolean = false,
    val nlRemainingSec: Int = -1,
    val nlDurMin: Int = 60,
)

data class WledInfo(val name: String, val version: String, val ledCount: Int, val mac: String, val bssid: String = "")

data class Named(val id: Int, val name: String)

class WledClient(
    private val host: String,
    private val openers: List<Opener> = LocalNet.openers(host),
) {
    private suspend fun request(
        path: String,
        method: String = "GET",
        body: String? = null,
        connectMs: Int = 3500,
        readMs: Int = connectMs,
    ): String {
        var last: IOException? = null
        for (open in openers) {
            try {
                return Http.text("http://$host$path", method, body, connectMs = connectMs, readMs = readMs, open = open)
            } catch (e: HttpCodeException) {
                throw e
            } catch (e: java.net.SocketTimeoutException) {
                throw e // шлях є, але ніхто не відповів: інший шлях не допоможе
            } catch (e: IOException) {
                last = e // наприклад, VPN забороняє прив'язку до Wi-Fi: пробуємо інший шлях
            }
        }
        throw last ?: IOException("немає мережі")
    }

    suspend fun getState(timeoutMs: Int = 3500): WledState =
        parseState(JSONObject(request("/json/state", connectMs = timeoutMs)))

    suspend fun getInfo(connectMs: Int = 3500, readMs: Int = connectMs): WledInfo =
        parseInfo(JSONObject(request("/json/info", connectMs = connectMs, readMs = readMs)))

    suspend fun getEffects(): List<Named> =
        namedList(JSONArray(request("/json/eff", connectMs = 6000)))
            .filter { it.name.isNotBlank() && it.name != "RSVD" && it.name != "-" }

    suspend fun getPalettes(): List<Named> =
        namedList(JSONArray(request("/json/pal", connectMs = 6000))).filter { it.name.isNotBlank() }

    suspend fun getPresets(): List<Named> = parsePresets(JSONObject(request("/presets.json", connectMs = 6000)))

    /** Мережі, які чує сама стрічка (лише 2.4 ГГц). Перший запит запускає пошук і повертає порожній список. */
    suspend fun getNetworks(): List<WifiSeen> = parseNetworks(JSONObject(request("/json/net", connectMs = 5000)))

    /** Виконує команду і повертає стан, який стрічка підтвердила. */
    suspend fun command(json: JSONObject): WledState? {
        val body = JSONObject(json.toString()).put("v", true)
        val o = JSONObject(request("/json/state", method = "POST", body = body.toString()))
        return (o.optJSONObject("state") ?: o.takeIf { it.has("bri") })?.let { parseState(it) }
    }

    suspend fun reboot() {
        request("/json/state", method = "POST", body = JSONObject().put("rb", true).toString())
    }

    suspend fun getCfg(): JSONObject = JSONObject(request("/json/cfg", connectMs = 6000))

    suspend fun postCfg(cfg: JSONObject) {
        request("/json/cfg", method = "POST", body = cfg.toString(), connectMs = 6000)
    }

    /** Змінює назву пристрою (видно на всіх телефонах). */
    suspend fun setName(name: String) = postCfg(JSONObject().put("id", JSONObject().put("name", name)))
}

/** bssids: адреси всіх роутерів із цією назвою, за ними видно, в якій мережі стрічка зараз. */
data class WifiSeen(val ssid: String, val rssi: Int, val open: Boolean, val bssids: Set<String> = emptySet())

fun namedList(arr: JSONArray): List<Named> = (0 until arr.length()).map { Named(it, arr.optString(it, "")) }

fun parseInfo(o: JSONObject): WledInfo {
    if (!o.has("leds")) throw IOException("це не WLED")
    return WledInfo(
        name = o.optString("name", "WLED"),
        version = o.optString("ver", "?"),
        ledCount = o.optJSONObject("leds")?.optInt("count", 0) ?: 0,
        mac = o.optString("mac", ""),
        bssid = o.optJSONObject("wifi")?.optString("bssid", "").orEmpty(),
    )
}

fun parsePresets(o: JSONObject): List<Named> {
    val out = ArrayList<Named>()
    for (k in o.keys()) {
        val id = k.toIntOrNull() ?: continue
        val n = o.optJSONObject(k)?.optString("n", "") ?: continue
        if (id > 0 && n.isNotBlank()) out.add(Named(id, n))
    }
    return out.sortedBy { it.id }
}

fun parseNetworks(o: JSONObject): List<WifiSeen> {
    val a = o.optJSONArray("networks") ?: return emptyList()
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        .map {
            WifiSeen(
                it.optString("ssid", ""), it.optInt("rssi", -100), it.optInt("enc", 1) == 0,
                setOf(it.optString("bssid", "").lowercase()) - "",
            )
        }
        .filter { it.ssid.isNotBlank() }
        .groupBy { it.ssid }
        .map { (_, same) -> same.maxBy { it.rssi }.copy(bssids = same.flatMap { it.bssids }.toSet()) }
        .sortedByDescending { it.rssi }
}

const val WLED_MAX_WIFI = 3

/**
 * Назва звільненого запису. Прибрати запис зовсім не можна: WLED зсунув би паролі наступних мереж,
 * а порожню назву в налаштуваннях він ігнорує.
 */
const val WIFI_FREE = "lumi-free"

private fun JSONArray?.items(): List<JSONObject> =
    (0 until (this?.length() ?: 0)).map { this!!.optJSONObject(it) ?: JSONObject() }

private fun isFree(e: JSONObject) = e.optString("ssid").let { it.isBlank() || it == WIFI_FREE }

/** Назви мереж, які стрічка справді пам'ятає. */
fun savedWifi(existing: JSONArray?): List<String> =
    existing.items().filterNot(::isFree).map { it.optString("ssid") }

/** Місце для мережі або -1, якщо вільного немає. */
fun wifiSlot(existing: JSONArray?, ssid: String, pass: String): Int {
    val all = existing.items()
    val same = all.indexOfFirst { it.optString("ssid") == ssid }
    if (same >= 0) return same
    // Старий пароль через налаштування не стерти, тому відкрита мережа туди не підійде
    val free = all.indexOfFirst { isFree(it) && (pass.isNotEmpty() || it.optInt("pskl", 0) == 0) }
    return if (free >= 0) free else if (all.size < WLED_MAX_WIFI) all.size else -1
}

/** Забуває мережу: запис лишається вільним, а пароль замінюється випадковим. */
fun dropWifi(existing: JSONArray, ssid: String): JSONArray {
    val out = JSONArray()
    for (e in existing.items()) {
        out.put(
            if (e.optString("ssid") == ssid) wifiEntry(WIFI_FREE, UUID.randomUUID().toString().replace("-", ""))
            else JSONObject(e.toString())
        )
    }
    return out
}

private fun wifiEntry(ssid: String, pass: String) = JSONObject()
    .put("ssid", ssid)
    .put("psk", pass)
    // WLED лишає стару прив'язку до конкретного роутера, якщо її не скинути явно
    .put("bssid", "000000000000")
    .put("ip", JSONArray(listOf(0, 0, 0, 0)))
    .put("gw", JSONArray(listOf(0, 0, 0, 0)))
    .put("sn", JSONArray(listOf(255, 255, 255, 0)))

/**
 * Додає мережу до тих, які стрічка вже знає. Порядок наявних записів не можна міняти:
 * WLED зіставляє збережені паролі за номером запису і в налаштуваннях їх не віддає.
 */
fun mergeWifi(existing: JSONArray?, ssid: String, pass: String): JSONArray {
    val slot = wifiSlot(existing, ssid, pass)
    require(slot >= 0) { "немає вільного місця" }
    val out = JSONArray()
    existing.items().forEach { out.put(JSONObject(it.toString())) }
    out.put(slot, wifiEntry(ssid, pass))
    return out
}

fun parseState(o: JSONObject): WledState {
    val seg = o.optJSONArray("seg")?.optJSONObject(0)
    val col = seg?.optJSONArray("col")?.optJSONArray(0)
    val nl = o.optJSONObject("nl")
    val color = if (col != null && col.length() >= 3) {
        Rgb(col.optInt(0), col.optInt(1), col.optInt(2))
    } else {
        Rgb(255, 140, 40)
    }
    return WledState(
        on = o.optBoolean("on", false),
        bri = o.optInt("bri", 128),
        color = color,
        fx = seg?.optInt("fx", 0) ?: 0,
        speed = seg?.optInt("sx", 128) ?: 128,
        intensity = seg?.optInt("ix", 128) ?: 128,
        pal = seg?.optInt("pal", 0) ?: 0,
        nlOn = nl?.optBoolean("on", false) ?: false,
        nlRemainingSec = nl?.optInt("rem", -1) ?: -1,
        nlDurMin = nl?.optInt("dur", 60) ?: 60,
    )
}

/** Оновлює стан за повідомленням стрічки з MQTT; null = повідомлення не про стан. */
fun applyMqtt(st: WledState, leaf: String, payload: String): WledState? = when (leaf) {
    "g" -> payload.trim().toIntOrNull()?.let { b -> st.copy(on = b > 0, bri = if (b > 0) b else st.bri) }

    "c" -> payload.trim().removePrefix("#").takeLast(6).toIntOrNull(16)?.let { n ->
        st.copy(color = Rgb((n shr 16) and 255, (n shr 8) and 255, n and 255))
    }

    "v" -> {
        fun tag(name: String) = Regex("<$name>(-?\\d+)</$name>").find(payload)?.groupValues?.get(1)?.toIntOrNull()
        st.copy(
            fx = tag("fx") ?: st.fx,
            speed = tag("sx") ?: st.speed,
            intensity = tag("ix") ?: st.intensity,
            pal = tag("fp") ?: st.pal,
            nlOn = tag("nl")?.let { it == 1 } ?: st.nlOn,
            nlDurMin = tag("nd") ?: st.nlDurMin,
        )
    }

    else -> null
}
