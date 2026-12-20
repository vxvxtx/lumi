package com.lumi.strip

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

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

data class WledInfo(val name: String, val version: String, val ledCount: Int, val mac: String)

data class Named(val id: Int, val name: String)

class WledClient(private val host: String) {

    private fun request(
        path: String,
        method: String = "GET",
        body: String? = null,
        timeoutMs: Int = 3500,
    ): String {
        val conn = URL("http://$host$path").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.requestMethod = method
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun getState(timeoutMs: Int = 3500): WledState = parseState(JSONObject(request("/json/state", timeoutMs = timeoutMs)))

    fun getInfo(timeoutMs: Int = 3500): WledInfo {
        val o = JSONObject(request("/json/info", timeoutMs = timeoutMs))
        if (!o.has("leds")) throw IOException("not a WLED device")
        return WledInfo(
            name = o.optString("name", "WLED"),
            version = o.optString("ver", "?"),
            ledCount = o.optJSONObject("leds")?.optInt("count", 0) ?: 0,
            mac = o.optString("mac", ""),
        )
    }

    fun getEffects(): List<Named> =
        namedList(JSONArray(request("/json/eff", timeoutMs = 6000)))
            .filter { it.name.isNotBlank() && it.name != "RSVD" && it.name != "-" }

    fun getPalettes(): List<Named> =
        namedList(JSONArray(request("/json/pal", timeoutMs = 6000)))
            .filter { it.name.isNotBlank() }

    fun getPresets(): List<Named> {
        val o = JSONObject(request("/presets.json", timeoutMs = 6000))
        val out = ArrayList<Named>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val id = k.toIntOrNull() ?: continue
            val p = o.optJSONObject(k) ?: continue
            val n = p.optString("n", "")
            if (id > 0 && n.isNotBlank()) out.add(Named(id, n))
        }
        return out.sortedBy { it.id }
    }

    fun post(json: JSONObject) {
        request("/json/state", method = "POST", body = json.toString())
    }

    fun getCfg(): JSONObject = JSONObject(request("/json/cfg", timeoutMs = 6000))

    fun postCfg(cfg: JSONObject) {
        request("/json/cfg", method = "POST", body = cfg.toString(), timeoutMs = 6000)
    }

    /** Змінює назву пристрою (видно на всіх телефонах). */
    fun setName(name: String) {
        val cfg = JSONObject().put("id", JSONObject().put("name", name))
        request("/json/cfg", method = "POST", body = cfg.toString())
    }

    private fun namedList(arr: JSONArray): List<Named> =
        (0 until arr.length()).map { Named(it, arr.optString(it, "")) }

    private fun parseState(o: JSONObject): WledState {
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
}
