package com.lumi.strip

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test
    fun versions() {
        assertTrue(Updater.isNewer("1.3.0", "1.2.2"))
        assertTrue(Updater.isNewer("v1.10.0", "1.9.9"))
        assertTrue(Updater.isNewer("2", "1.9"))
        assertFalse(Updater.isNewer("1.2.2", "1.2.2"))
        assertFalse(Updater.isNewer("1.2", "1.2.0"))
        assertFalse(Updater.isNewer("", "1.0.0"))
        assertFalse(Updater.isNewer("1.2.0", "1.3.0-dev"))
    }

    @Test
    fun updateComesOnlyFromGithub() {
        assertTrue(Updater.trustedSource("https://github.com/a/b/x.apk"))
        assertTrue(Updater.trustedSource("https://release-assets.githubusercontent.com/x"))
        assertFalse(Updater.trustedSource("http://github.com/a/b/x.apk"))
        assertFalse(Updater.trustedSource("https://github.com.evil.io/x.apk"))
        assertFalse(Updater.trustedSource("https://evilgithub.com/x.apk"))
        assertFalse(Updater.trustedSource("сміття"))
    }

    @Test
    fun signerMustKnowInstalledKey() {
        assertTrue(Updater.signerTrusted(setOf("old"), setOf("old")))
        assertTrue(Updater.signerTrusted(setOf("old"), setOf("old", "new")))
        assertFalse(Updater.signerTrusted(setOf("new"), setOf("old")))
        assertFalse(Updater.signerTrusted(emptySet(), setOf("old")))
        assertFalse(Updater.signerTrusted(setOf("old"), emptySet()))
    }

    @Test
    fun releaseParsing() {
        val r = Updater.parseRelease(
            JSONObject("""{"tag_name":"v1.3.0","body":"x","assets":[{"name":"a.txt"},{"name":"Lumi.apk","browser_download_url":"B","url":"U"}]}""")
        )
        assertEquals(ReleaseInfo("1.3.0", "x", "B", "U"), r)
        assertNull(Updater.parseRelease(JSONObject("""{"tag_name":"v1"}""")).apkUrl)
    }

    @Test
    fun hosts() {
        for (ok in listOf("192.168.1.106", "10.0.2.2:8080", "172.16.0.5", "4.3.2.1", "wled-3726b0.local", "wled")) {
            assertNull(ok, Validate.stripHost(ok))
        }
        for (bad in listOf("", "8.8.8.8", "172.32.0.1", "192.168.1.300", "192.168.1", "example.com", "a b", "192.168.1.5:99999")) {
            assertNotNull(bad, Validate.stripHost(bad))
        }
        assertEquals("192.168.1.5", Validate.cleanHost(" http://192.168.1.5/settings "))
    }

    @Test
    fun mqttConfig() {
        val ok = MqttCfg("mqtt.flespi.io", 1883, "117362375", "p", "lumi-0123")
        assertNull(ok.problem())
        assertEquals("ssl://mqtt.flespi.io:8883", ok.uri)
        assertEquals("tcp://mqtt.flespi.io:1883", ok.copy(tls = false).uri)
        assertNotNull(ok.copy(host = "mqtt://x").problem())
        assertNotNull(ok.copy(host = "a".repeat(33)).problem())
        assertNotNull(ok.copy(port = 0).problem())
        assertNotNull(ok.copy(port = 70000).problem())
        assertNotNull(ok.copy(topic = "a/#").problem())
        assertNotNull(ok.copy(topic = "t".repeat(33)).problem())
        assertNotNull(ok.copy(user = "u".repeat(41)).problem())
    }

    @Test
    fun repoName() {
        assertNull(Validate.repo("vxvxtx/lumi"))
        for (bad in listOf("", "lumi", "a/b/c", "a/../b", "https://github.com/a/b")) assertNotNull(bad, Validate.repo(bad))
    }

    @Test
    fun shareCodeSurvivesMessenger() {
        val c = MqttCfg("mqtt.flespi.io", 1883, "u", "пароль/+=", "lumi-1")
        val code = ShareCode.make(c, "Спальня", "aabb")
        assertEquals(ShareCode.Access(c, "Спальня", "aabb"), ShareCode.parse("Ось код: $code\n"))
        assertNull(ShareCode.parse("lumi1.зламано"))
        assertNull(ShareCode.parse(code.dropLast(9)))
    }

    @Test
    fun wledState() {
        val s = parseState(
            JSONObject("""{"on":true,"bri":77,"nl":{"on":true,"dur":30,"rem":100},"seg":[{"col":[[1,2,3,0]],"fx":9,"sx":10,"ix":11,"pal":12}]}""")
        )
        assertEquals(WledState(true, 77, Rgb(1, 2, 3), 9, 10, 11, 12, true, 100, 30), s)
        assertFalse(parseState(JSONObject("{}")).on)
    }

    @Test
    fun mqttState() {
        val s = WledState(on = true, bri = 90)
        assertEquals(false, applyMqtt(s, "g", "0")?.on)
        assertEquals(90, applyMqtt(s, "g", "0")?.bri)
        assertEquals(Rgb(255, 16, 1), applyMqtt(s, "c", "#00FF1001")?.color)
        assertEquals(Rgb(255, 16, 1), applyMqtt(s, "c", "#FF1001")?.color)
        val v = applyMqtt(s, "v", "<vs><nl>1</nl><nd>15</nd><fx>5</fx><sx>6</sx><ix>7</ix><fp>8</fp><wv>-1</wv></vs>")!!
        assertEquals(listOf(5, 6, 7, 8, 15), listOf(v.fx, v.speed, v.intensity, v.pal, v.nlDurMin))
        assertTrue(v.nlOn)
        assertNull(applyMqtt(s, "g", "сміття"))
        assertNull(applyMqtt(s, "status", "online"))
    }

    @Test
    fun scanCoversOnlyRealAddresses() {
        val home = scanPlan("192.168.1.113", 24)
        assertEquals(253, home.hosts.size)
        assertFalse(home.partial)
        assertFalse("192.168.1.113" in home.hosts)
        assertEquals((97..110).filter { it != 100 }.map { "192.168.43.$it" }, scanPlan("192.168.43.100", 28).hosts)
        assertTrue(scanPlan("10.5.6.7", 16).partial)
        assertEquals(0, scanPlan("10.0.0.1", 32).hosts.size)
    }

    private fun nets(vararg n: String) = JSONArray(n.map { JSONObject().put("ssid", it).put("pskl", 8) })
    private fun names(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it).getString("ssid") }

    @Test
    fun wifiMergeKeepsOldNetworksInPlace() {
        assertEquals(listOf("home", "her"), names(mergeWifi(nets("home"), "her", "12345678")))
        assertEquals(listOf("her"), names(mergeWifi(nets(""), "her", "12345678")))
        assertEquals(listOf("her"), names(mergeWifi(null, "her", "12345678")))
        assertEquals(-1, wifiSlot(nets("a", "b", "c"), "her", "12345678"))
        assertEquals(1, wifiSlot(nets("a", "b", "c"), "b", ""))
        val same = mergeWifi(nets("home", "her"), "home", "newpass12")
        assertEquals(listOf("home", "her"), names(same))
        assertEquals("newpass12", same.getJSONObject(0).getString("psk"))
        assertEquals("000000000000", same.getJSONObject(0).getString("bssid"))
        assertFalse(same.getJSONObject(1).has("bssid"))
        assertFalse(mergeWifi(nets("home"), "her", "x").getJSONObject(0).has("psk"))
    }

    @Test
    fun wifiDeleteKeepsOthersInPlace() {
        val left = dropWifi(nets("old", "home"), "old")
        assertEquals(listOf(WIFI_FREE, "home"), names(left))
        assertEquals(listOf("home"), savedWifi(left))
        assertEquals("000000000000", left.getJSONObject(0).getString("bssid"))
        assertTrue(left.getJSONObject(0).getString("psk").length == 32)
        assertFalse(left.getJSONObject(1).has("psk"))
        // Вільне місце займає наступна мережа, але відкрита ні: там лишився б чужий пароль
        val reused = JSONArray(listOf(JSONObject().put("ssid", WIFI_FREE).put("pskl", 32), nets("home").getJSONObject(0)))
        assertEquals(0, wifiSlot(reused, "new", "12345678"))
        assertEquals(2, wifiSlot(reused, "cafe", ""))
    }

    @Test
    fun wifiCurrentAndReasons() {
        val seen = parseNetworks(
            JSONObject("""{"networks":[{"ssid":"H","rssi":-80,"bssid":"AA:01","enc":3},{"ssid":"H","rssi":-50,"bssid":"AA:02","enc":3},{"ssid":"far","rssi":-90,"bssid":"AA:03","enc":3}]}""")
        )
        assertEquals(listOf("H", "far"), seen.map { it.ssid })
        assertEquals(setOf("aa:01", "aa:02"), seen[0].bssids)
        assertEquals(-50, seen[0].rssi)
        assertTrue("пароль" in whyNotJoined("H", seen, true))
        assertTrue("слабкий" in whyNotJoined("far", seen, true))
        assertTrue("не чує" in whyNotJoined("X", seen, true))
        assertTrue("телефон" in whyNotJoined("H", seen, false))
    }

    @Test
    fun wifiInput() {
        assertNull(Validate.wifiPass("12345678"))
        assertNull(Validate.wifiPass(""))
        assertNotNull(Validate.wifiPass("1234567"))
        assertNotNull(Validate.ssid("Дуже довга назва мережі кирилицею"))
    }

    @Test
    fun bootConfig() {
        assertEquals("""{"on":false,"ps":0}""", bootCfg(true).getJSONObject("def").let { """{"on":${it.get("on")},"ps":${it.get("ps")}}""" })
        assertFalse(bootCfg(false).getJSONObject("def").has("ps"))
    }

    @Test
    fun knowsOwnStrip() {
        val i = WledInfo("WLED", "16.0.1", 300, "AABB")
        assertTrue(sameStrip(i, "aabb", "інша назва"))
        assertFalse(sameStrip(i, "ccdd", "WLED"))
        assertTrue(sameStrip(i, "", "WLED"))
        assertFalse(sameStrip(i, "", ""))
    }
}
