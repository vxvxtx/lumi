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
        )
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var lastInteract = 0L
    private val jobs = HashMap<String, Job>()
    private var nsd: NsdFinder? = null
    private var scanJob: Job? = null
    private var backgroundAt = 0L
    private var failures = 0

    init {
        if (prefs.host.isNotEmpty()) refresh(full = true)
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
                _ui.update { it.copy(connected = true, state = st, timerEndsAt = endsAt(st)) }
                if (full || _ui.value.effects.isEmpty()) {
                    withContext(Dispatchers.IO) {
                        val info = runCatching { c.getInfo() }.getOrNull()
                        val fx = runCatching { c.getEffects() }.getOrNull()
                        val pal = runCatching { c.getPalettes() }.getOrNull()
                        val ps = runCatching { c.getPresets() }.getOrNull()
                        if (info != null && info.name.isNotBlank()) prefs.name = info.name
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
                _ui.update { it.copy(connected = false) }
            }
        }
    }

    fun poll() {
        if (System.currentTimeMillis() - lastInteract < 2500) return
        val host = _ui.value.host
        if (host.isEmpty()) return
        viewModelScope.launch {
            try {
                val st = withContext(Dispatchers.IO) { WledClient(host).getState() }
                failures = 0
                if (System.currentTimeMillis() - lastInteract >= 2500) {
                    _ui.update { it.copy(connected = true, state = st, timerEndsAt = endsAt(st)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                _ui.update { it.copy(connected = false) }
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
        if (host.isEmpty()) return
        if (key != null) jobs[key]?.cancel()
        val job = viewModelScope.launch(Dispatchers.IO) {
            if (delayMs > 0) delay(delayMs)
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
        _ui.update {
            it.copy(
                state = it.state.copy(on = true, nlOn = true, nlDurMin = minutes),
                timerEndsAt = System.currentTimeMillis() + minutes * 60_000L,
            )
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
        stopDiscovery()
        super.onCleared()
    }
}
