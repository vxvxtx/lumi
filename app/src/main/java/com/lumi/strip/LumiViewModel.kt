package com.lumi.strip

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class Found(val name: String, val host: String)

data class UiState(
    val host: String = "",
    val deviceName: String = "",
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val state: WledState = WledState(),
    val timerEndsAt: Long = 0L,
    val info: WledInfo? = null,
    val effects: List<Named> = emptyList(),
    val palettes: List<Named> = emptyList(),
    val presets: List<Named> = emptyList(),
    val found: List<Found> = emptyList(),
    val scanning: Boolean = false,
    val error: String? = null,
    val repo: String = "",
    val update: ReleaseInfo? = null,
    val updateStatus: String = "",
    val updateChecking: Boolean = false,
    val downloadProgress: Float = -1f,
    val locked: Boolean = false,
    val hasPin: Boolean = false,
    val hasToken: Boolean = false,
    val remote: Boolean = false,
    val mqttStatus: String = "",
    val mqttInfo: String = "",
    val mqttBusy: Boolean = false,
)

class LumiViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val _ui = MutableStateFlow(
        UiState(
            host = prefs.host,
            deviceName = prefs.name,
            repo = prefs.repo,
            locked = prefs.pinHash.isNotEmpty(),
            hasPin = prefs.pinHash.isNotEmpty(),
            hasToken = prefs.token.isNotEmpty(),
            effects = prefs.loadNamed("fx"),
            palettes = prefs.loadNamed("pal"),
            presets = prefs.loadNamed("ps"),
        )
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var lastInteract = 0L
    private val jobs = HashMap<String, Job>()
    private var nsd: NsdFinder? = null
    private var scanJob: Job? = null
    private var backgroundAt = 0L
    private var failures = 0
    private var mqtt: MqttLink? = null
    private var rediscovering = false
    private var lastRediscover = 0L

    init {
        if (prefs.host.isNotEmpty()) refresh(full = true) else if (prefs.mqttCfg().ready) enterRemote()
        checkUpdate(manual = false)
    }

    // ---------- стан ----------

    private fun endsAt(st: WledState): Long {
        if (!st.nlOn) return 0L
        val sec = if (st.nlRemainingSec >= 0) st.nlRemainingSec else st.nlDurMin * 60
        return System.currentTimeMillis() + sec * 1000L
    }

    fun refresh(full: Boolean = false) {
        val host = _ui.value.host
        if (host.isEmpty()) return
        viewModelScope.launch {
            try {
                val c = WledClient(host)
                val st = withContext(Dispatchers.IO) { c.getState() }
                failures = 0
                if (_ui.value.remote) leaveRemote()
                _ui.update { it.copy(connected = true, state = st, timerEndsAt = endsAt(st)) }
                if (full || _ui.value.effects.isEmpty()) {
                    withContext(Dispatchers.IO) {
                        val info = runCatching { c.getInfo() }.getOrNull()
                        val fx = runCatching { c.getEffects() }.getOrNull()
                        val pal = runCatching { c.getPalettes() }.getOrNull()
                        val ps = runCatching { c.getPresets() }.getOrNull()
                        if (info != null && info.name.isNotBlank()) prefs.name = info.name
                        if (info != null && info.mac.isNotBlank()) prefs.mac = info.mac
                        if (!fx.isNullOrEmpty()) prefs.saveNamed("fx", fx)
                        if (!pal.isNullOrEmpty()) prefs.saveNamed("pal", pal)
                        if (ps != null) prefs.saveNamed("ps", ps)
                        _ui.update {
                            it.copy(
                                deviceName = if (info != null && info.name.isNotBlank()) info.name else it.deviceName,
                                info = info ?: it.info,
                                effects = fx ?: it.effects,
                                palettes = pal ?: it.palettes,
                                presets = ps ?: it.presets,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onLocalFailure()
            }
        }
    }

    private fun onLocalFailure() {
        failures++
        if (!_ui.value.remote) {
            if (failures >= 2 && prefs.mqttCfg().ready) enterRemote() else _ui.update { it.copy(connected = false) }
        }
        if (failures >= 2) rediscover()
    }

    /**
     * Стрічка могла отримати іншу IP-адресу (DHCP) або опинитися в іншій Wi-Fi мережі.
     * Шукаємо її за MAC і, якщо знайшли, тихо перемикаємося на нову адресу.
     */
    private fun rediscover() {
        val now = System.currentTimeMillis()
        if (rediscovering || now - lastRediscover < 45_000) return
        if (prefs.host.isEmpty()) return
        rediscovering = true
        lastRediscover = now
        viewModelScope.launch {
            try {
                val found = withContext(Dispatchers.IO) {
                    findStrip(getApplication<Application>(), prefs.mac, prefs.name)
                }
                if (found != null && found != _ui.value.host) {
                    prefs.host = found
                    failures = 0
                    _ui.update { it.copy(host = found) }
                    refresh(full = true)
                }
            } finally {
                rediscovering = false
            }
        }
    }

    fun poll() {
        if (System.currentTimeMillis() - lastInteract < 2500) return
        val host = _ui.value.host
        if (host.isEmpty()) return
        viewModelScope.launch {
            try {
                val timeout = if (_ui.value.remote) 1500 else 3500
                val st = withContext(Dispatchers.IO) { WledClient(host).getState(timeout) }
                failures = 0
                if (_ui.value.remote) leaveRemote()
                if (System.currentTimeMillis() - lastInteract >= 2500) {
                    _ui.update { it.copy(connected = true, state = st, timerEndsAt = endsAt(st)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onLocalFailure()
            }
        }
    }

    /**
     * Пауза між опитуваннями. Кілька телефонів не мають перевантажувати ESP32:
     * 5 с з випадковим зсувом, а при втраті зв'язку рідше.
     */
    fun nextPollDelay(): Long {
        val base = if (failures >= 2) 12_000L else 5_000L
        return base + (0..1500).random()
    }

    // ---------- захист і перейменування ----------

    fun onBackground() {
        backgroundAt = System.currentTimeMillis()
    }

    fun onForeground() {
        val away = System.currentTimeMillis() - backgroundAt
        if (backgroundAt > 0 && _ui.value.hasPin && away > 30_000) {
            _ui.update { it.copy(locked = true) }
        }
    }

    fun tryUnlock(pin: String): Boolean {
        val ok = prefs.hashPin(pin) == prefs.pinHash
        if (ok) _ui.update { it.copy(locked = false) }
        return ok
    }

    /** null вимикає PIN. */
    fun setPin(pin: String?) {
        prefs.pinHash = if (pin == null) "" else prefs.hashPin(pin)
        _ui.update { it.copy(hasPin = pin != null) }
    }

    fun setToken(t: String) {
        prefs.token = t
        prefs.lastUpdateCheck = 0L
        _ui.update { it.copy(hasToken = t.isNotBlank(), update = null, updateStatus = "") }
    }

    fun rename(raw: String) {
        val n = raw.trim().take(32)
        val host = _ui.value.host
        if (n.isEmpty() || host.isEmpty()) return
        prefs.name = n
        _ui.update { it.copy(deviceName = n, info = it.info?.copy(name = n)) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { WledClient(host).setName(n) }
        }
    }

    private fun send(json: JSONObject, key: String? = null, delayMs: Long = 0L) {
        lastInteract = System.currentTimeMillis()
        val host = _ui.value.host
        val remote = _ui.value.remote
        if (host.isEmpty() && !remote) return
        if (key != null) jobs[key]?.cancel()
        val job = viewModelScope.launch(Dispatchers.IO) {
            if (delayMs > 0) delay(delayMs)
            if (remote) {
                mqtt?.publish(json.toString())
                return@launch
            }
            try {
                WledClient(host).post(json)
                _ui.update { it.copy(connected = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(connected = false) }
            }
        }
        if (key != null) jobs[key] = job
    }

    private fun segment(build: JSONObject.() -> Unit): JSONArray {
        val seg = JSONObject()
        seg.build()
        return JSONArray().put(seg)
    }

    private fun local(block: (WledState) -> WledState) {
        _ui.update { it.copy(state = block(it.state)) }
    }

    // ---------- віддалений режим (MQTT) ----------

    fun mqttCfg(): MqttCfg = prefs.mqttCfg()

    fun saveMqtt(cfg: MqttCfg) {
        prefs.mqttHost = cfg.host
        prefs.mqttPort = cfg.port
        prefs.mqttUser = cfg.user
        prefs.mqttPass = cfg.pass
        prefs.mqttTopic = cfg.topic
        _ui.update { it.copy(mqttInfo = "Збережено на цьому телефоні") }
        if (_ui.value.remote) {
            leaveRemote()
            enterRemote()
        }
    }

    private fun enterRemote() {
        val cfg = prefs.mqttCfg()
        if (!cfg.ready || _ui.value.remote) return
        _ui.update { it.copy(remote = true, mqttStatus = "підключаюсь…") }
        val link = MqttLink(
            onMessage = { t, p -> onMqtt(t, p) },
            onStatus = { ok ->
                _ui.update {
                    it.copy(
                        connected = ok || !it.remote,
                        mqttStatus = if (ok) "підключено" else "немає зв'язку з брокером",
                    )
                }
            },
        )
        mqtt = link
        viewModelScope.launch(Dispatchers.IO) { link.connect(cfg) }
    }

    private fun leaveRemote() {
        val l = mqtt
        mqtt = null
        _ui.update { it.copy(remote = false, mqttStatus = "") }
        if (l != null) viewModelScope.launch(Dispatchers.IO) { l.close() }
    }

    private fun onMqtt(topic: String, payload: String) {
        if (System.currentTimeMillis() - lastInteract < 2500) return
        val t = prefs.mqttTopic
        when (topic) {
            "$t/g" -> payload.trim().toIntOrNull()?.let { b ->
                _ui.update { s ->
                    s.copy(connected = true, state = s.state.copy(on = b > 0, bri = if (b > 0) b else s.state.bri))
                }
            }

            "$t/c" -> {
                val hex = payload.trim().removePrefix("#")
                val n = hex.takeLast(6).toIntOrNull(16)
                if (n != null) {
                    val c = Rgb((n shr 16) and 255, (n shr 8) and 255, n and 255)
                    _ui.update { s -> s.copy(state = s.state.copy(color = c)) }
                }
            }

            "$t/v" -> {
                fun tag(name: String) = Regex("<$name>(\\d+)</$name>").find(payload)?.groupValues?.get(1)?.toIntOrNull()
                val fx = tag("fx")
                val sx = tag("sx")
                val ix = tag("ix")
                val fp = tag("fp")
                _ui.update { s ->
                    s.copy(
                        state = s.state.copy(
                            fx = fx ?: s.state.fx,
                            speed = sx ?: s.state.speed,
                            intensity = ix ?: s.state.intensity,
                            pal = fp ?: s.state.pal,
                        )
                    )
                }
            }
        }
    }

    /** Записує налаштування брокера на саму стрічку (потрібне пряме з'єднання) і перезавантажує її. */
    fun pushMqttToStrip(cfg: MqttCfg) {
        val host = _ui.value.host
        if (host.isEmpty() || _ui.value.remote) {
            _ui.update { it.copy(mqttInfo = "Для запису на стрічку під'єднайся до домашньої Wi-Fi мережі.") }
            return
        }
        saveMqtt(cfg)
        _ui.update { it.copy(mqttBusy = true, mqttInfo = "Записую на стрічку…") }
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    val c = WledClient(host)
                    val m = JSONObject()
                        .put("en", true)
                        .put("broker", cfg.host)
                        .put("port", cfg.port)
                        .put("user", cfg.user)
                        .put("psk", cfg.pass)
                        .put("cid", "lumi-strip")
                        .put("topics", JSONObject().put("device", cfg.topic).put("group", cfg.topic + "-all"))
                    c.postCfg(JSONObject().put("if", JSONObject().put("mqtt", m)))
                    val back = c.getCfg().optJSONObject("if")?.optJSONObject("mqtt")
                    val ok = back != null && back.optString("broker") == cfg.host &&
                        back.optJSONObject("topics")?.optString("device") == cfg.topic
                    if (ok) {
                        c.post(JSONObject().put("rb", true))
                        "Готово: налаштування записані, стрічка перезавантажується (~20 с)."
                    } else {
                        "Стрічка не прийняла налаштування. Введи їх вручну у веб-панелі: Wi-Fi → Sync Interfaces → MQTT."
                    }
                } catch (e: Exception) {
                    "Не вдалося записати: ${e.message ?: "помилка мережі"}"
                }
            }
            _ui.update { it.copy(mqttBusy = false, mqttInfo = msg) }
        }
    }

    // ---------- керування ----------

    fun setPower(on: Boolean) {
        local { it.copy(on = on) }
        send(JSONObject().put("on", on))
    }

    fun togglePower() = setPower(!_ui.value.state.on)

    fun setBrightness(v: Int, final: Boolean = false) {
        val b = v.coerceIn(1, 255)
        local { it.copy(bri = b, on = true) }
        send(JSONObject().put("on", true).put("bri", b), key = "bri", delayMs = if (final) 0L else 70L)
    }

    fun loadSwatches(defaults: List<Rgb>): List<Rgb> {
        val parsed = prefs.swatchCsv.split(",").mapNotNull {
            runCatching {
                val x = it.trim().toInt(16)
                Rgb((x shr 16) and 255, (x shr 8) and 255, x and 255)
            }.getOrNull()
        }
        return if (parsed.size == defaults.size) parsed else defaults
    }

    fun saveSwatches(list: List<Rgb>) {
        prefs.swatchCsv = list.joinToString(",") { "%02x%02x%02x".format(it.r, it.g, it.b) }
    }

    fun commitBrightness() = setBrightness(_ui.value.state.bri, final = true)

    /** Вибір кольору = суцільний колір (ефект Solid, палітра за замовчуванням). */
    fun setColor(c: Rgb, final: Boolean = true) {
        local { it.copy(color = c, on = true, fx = 0, pal = 0) }
        val seg = segment {
            put("col", JSONArray().put(JSONArray().put(c.r).put(c.g).put(c.b)))
            put("fx", 0)
            put("pal", 0)
        }
        send(JSONObject().put("on", true).put("seg", seg), key = "col", delayMs = if (final) 0L else 70L)
    }

    fun setEffect(id: Int) {
        local { it.copy(fx = id, on = true) }
        send(JSONObject().put("on", true).put("seg", segment { put("fx", id) }))
    }

    fun setPalette(id: Int) {
        local { it.copy(pal = id, on = true) }
        send(JSONObject().put("on", true).put("seg", segment { put("pal", id) }))
    }

    fun setSpeed(v: Int, final: Boolean = false) {
        local { it.copy(speed = v) }
        send(JSONObject().put("seg", segment { put("sx", v) }), key = "sx", delayMs = if (final) 0L else 70L)
    }

    fun setIntensity(v: Int, final: Boolean = false) {
        local { it.copy(intensity = v) }
        send(JSONObject().put("seg", segment { put("ix", v) }), key = "ix", delayMs = if (final) 0L else 70L)
    }

    fun commitSpeed() = setSpeed(_ui.value.state.speed, true)
    fun commitIntensity() = setIntensity(_ui.value.state.intensity, true)

    fun applyPreset(id: Int) {
        send(JSONObject().put("on", true).put("ps", id))
        viewModelScope.launch {
            delay(600)
            lastInteract = 0L
            refresh()
        }
    }

    fun startTimer(minutes: Int) {
        val nl = JSONObject().put("on", true).put("dur", minutes).put("mode", 1).put("tbri", 0)
        send(JSONObject().put("on", true).put("nl", nl))
        val ends = System.currentTimeMillis() + minutes * 60_000L
        _ui.update {
            it.copy(
                state = it.state.copy(on = true, nlOn = true, nlDurMin = minutes),
                timerEndsAt = ends,
            )
        }
        if (_ui.value.remote) {
            viewModelScope.launch {
                delay(minutes * 60_000L + 2000L)
                _ui.update { s ->
                    if (s.timerEndsAt == ends) s.copy(state = s.state.copy(nlOn = false, on = false), timerEndsAt = 0L) else s
                }
            }
        }
    }

    fun cancelTimer() {
        send(JSONObject().put("nl", JSONObject().put("on", false)))
        _ui.update { it.copy(state = it.state.copy(nlOn = false), timerEndsAt = 0L) }
    }

    fun reboot() {
        send(JSONObject().put("rb", true))
    }

    // ---------- пошук і підключення ----------

    private fun addFound(name: String, host: String) {
        _ui.update { s ->
            if (s.found.any { it.host == host }) s else s.copy(found = s.found + Found(name, host))
        }
    }

    fun startDiscovery() {
        stopDiscovery()
        _ui.update { it.copy(found = emptyList(), scanning = true, error = null) }
        nsd = NsdFinder(getApplication<Application>()) { n, h -> addFound(n, h) }.also { it.start() }
        scanJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    scanSubnet(getApplication<Application>()) { n, h -> addFound(n, h) }
                }
            } finally {
                _ui.update { it.copy(scanning = false) }
            }
        }
    }

    fun stopDiscovery() {
        nsd?.stop()
        nsd = null
        scanJob?.cancel()
        scanJob = null
    }

    fun connect(raw: String, onSuccess: () -> Unit) {
        val host = raw.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (host.isEmpty()) return
        _ui.update { it.copy(connecting = true, error = null) }
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) {
                runCatching { WledClient(host).getInfo(3000) }.getOrNull()
            }
            if (info == null) {
                _ui.update {
                    it.copy(
                        connecting = false,
                        error = "Не вдалося підключитися до $host. Перевір, що телефон у тій самій Wi-Fi мережі, що й стрічка.",
                    )
                }
                return@launch
            }
            prefs.host = host
            prefs.name = info.name
            if (info.mac.isNotBlank()) prefs.mac = info.mac
            _ui.update {
                it.copy(host = host, deviceName = info.name, connecting = false, connected = true, info = info)
            }
            stopDiscovery()
            refresh(full = true)
            onSuccess()
        }
    }

    // ---------- оновлення з GitHub ----------

    fun setRepo(v: String) {
        val r = v.trim()
        prefs.repo = r
        _ui.update { it.copy(repo = r) }
    }

    fun checkUpdate(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.lastUpdateCheck < 6 * 3600_000L) return
        _ui.update {
            it.copy(updateChecking = true, updateStatus = if (manual) "Перевіряю…" else it.updateStatus)
        }
        viewModelScope.launch {
            val repo = _ui.value.repo
            val res = withContext(Dispatchers.IO) { runCatching { Updater.fetchLatest(repo, prefs.token) } }
            res.onSuccess { r ->
                prefs.lastUpdateCheck = now
                val newer = Updater.isNewer(r.version, BuildConfig.VERSION_NAME) && r.apkUrl != null
                _ui.update {
                    it.copy(
                        updateChecking = false,
                        update = if (newer) r else null,
                        updateStatus = when {
                            newer -> "Доступна версія ${r.version}"
                            manual -> "У тебе остання версія"
                            else -> it.updateStatus
                        },
                    )
                }
            }
            res.onFailure { e ->
                _ui.update {
                    it.copy(
                        updateChecking = false,
                        updateStatus = if (manual) "Не вдалося перевірити: ${e.message ?: "помилка мережі"}" else it.updateStatus,
                    )
                }
            }
        }
    }

    fun downloadAndInstall() {
        val r = _ui.value.update ?: return
        if (r.apkUrl == null) return
        if (_ui.value.downloadProgress >= 0f) return
        _ui.update { it.copy(downloadProgress = 0f, updateStatus = "Завантажую…") }
        viewModelScope.launch {
            val app = getApplication<Application>()
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    Updater.download(app, r, prefs.token) { p -> _ui.update { s -> s.copy(downloadProgress = p) } }
                }
            }
            res.onSuccess { f ->
                val ok = Updater.install(app, f)
                _ui.update {
                    it.copy(
                        downloadProgress = -1f,
                        updateStatus = if (ok) "Відкриваю встановлення…"
                        else "Дозволь встановлення з цього додатка в налаштуваннях і натисни ще раз",
                    )
                }
            }
            res.onFailure { e ->
                _ui.update {
                    it.copy(downloadProgress = -1f, updateStatus = "Помилка завантаження: ${e.message ?: ""}")
                }
            }
        }
    }

    override fun onCleared() {
        mqtt?.close()
        stopDiscovery()
        super.onCleared()
    }
}
