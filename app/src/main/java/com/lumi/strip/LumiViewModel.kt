package com.lumi.strip

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class Found(val name: String, val host: String)

data class UiState(
    val host: String = "",
    val deviceName: String = "",
    val connected: Boolean = false,
    /** Перша спроба зв'язку вже завершилась: до того не лякаємо написом «немає зв'язку». */
    val linkKnown: Boolean = false,
    val connecting: Boolean = false,
    val state: WledState = WledState(),
    val timerEndsAt: Long = 0L,
    val info: WledInfo? = null,
    val effects: List<Named> = emptyList(),
    val palettes: List<Named> = emptyList(),
    val presets: List<Named> = emptyList(),
    val found: List<Found> = emptyList(),
    val scanning: Boolean = false,
    val scan: ScanProgress? = null,
    val noWifi: Boolean = false,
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
    /** У віддаленому режимі: null = ще не знаємо, чи сама стрічка на зв'язку. */
    val stripOnline: Boolean? = null,
    val broker: BrokerState = BrokerState.CONNECTING,
    /** Чому остання команда не спрацювала; зникає сам. */
    val notice: String? = null,
    /** Вимкнена після подачі живлення; null = ще не прочитали зі стрічки. */
    val bootOff: Boolean? = null,
    val bootBusy: Boolean = false,
    val remoteReady: Boolean = false,
    val mqttInfo: String = "",
    val mqttBusy: Boolean = false,
) {
    /** Зв'язку точно немає (а не «ще з'єднуюсь»). */
    val offline: Boolean
        get() = !connected && if (remote) {
            stripOnline == false || (broker != BrokerState.CONNECTING && broker != BrokerState.READY)
        } else linkKnown

    val mqttStatus: String
        get() = when (broker) {
            BrokerState.CONNECTING -> "підключаюсь…"
            BrokerState.NO_BROKER -> "немає зв'язку з брокером"
            BrokerState.REFUSED -> "брокер не прийняв логін або пароль"
            BrokerState.TLS_FAILED -> "не вдалося встановити захищене з'єднання"
            BrokerState.READY -> when (stripOnline) {
                true -> "стрічка на зв'язку"
                false -> "стрічка офлайн"
                null -> "чекаю на стрічку…"
            }
        }
}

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
            remoteReady = prefs.mqttCfg().ready,
        )
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var lastInteract = 0L
    private var nsd: NsdFinder? = null
    private var scanJob: Job? = null
    private var backgroundAt = 0L
    private var failures = 0
    private var mqtt: MqttLink? = null
    private var rediscovering = false
    private var lastRediscover = 0L
    private var rediscoverGap = 45_000L
    private var refreshJob: Job? = null
    private var pollJob: Job? = null
    private var noticeJob: Job? = null
    private var onlineJob: Job? = null

    /** Останній стан, який підтвердила сама стрічка. До нього повертаємось, якщо команда не дійшла. */
    private var truth: WledState? = null

    /** Лічильник повідомлень стану з MQTT: за ним видно, що стрічка відповіла на команду. */
    private val answers = MutableStateFlow(0)

    // ---------- стан ----------

    private fun endsAt(st: WledState, ui: UiState): Long {
        if (!st.nlOn) return 0L
        // MQTT не каже, скільки лишилося: тримаємо відлік, який уже йде
        if (st.nlRemainingSec < 0 && ui.timerEndsAt > System.currentTimeMillis()) return ui.timerEndsAt
        val sec = if (st.nlRemainingSec >= 0) st.nlRemainingSec else st.nlDurMin * 60
        return System.currentTimeMillis() + sec * 1000L
    }

    private val busy: Boolean get() = pending.isNotEmpty() || executing

    /** Стан зі стрічки. Поки людина щось крутить, екран не смикаємо. */
    private fun accept(st: WledState, force: Boolean = false) {
        truth = st
        if (busy || (!force && System.currentTimeMillis() - lastInteract < 1500)) return
        _ui.update { it.copy(state = st, timerEndsAt = endsAt(st, it)) }
    }

    /** Телефон зовсім не в локальній мережі: немає сенсу чекати на відповідь по Wi-Fi. */
    private fun canReachLocally(): Boolean = _ui.value.host.isNotEmpty() && LocalNet.subnets().isNotEmpty()

    fun refresh(full: Boolean = false) {
        if (refreshJob?.isActive == true && !full) return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            if (!canReachLocally()) {
                if (prefs.mqttCfg().ready) enterRemote() else _ui.update { it.copy(connected = false, linkKnown = true) }
                return@launch
            }
            val c = WledClient(_ui.value.host)
            val seq = commandSeq
            try {
                val st = c.getState(if (prefs.mqttCfg().ready) 2000 else 3500)
                onLocalOk()
                if (seq == commandSeq) accept(st)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onLocalFailure(limit = 1)
                return@launch
            }
            if (full || _ui.value.info == null || _ui.value.effects.isEmpty()) loadDetails(c)
        }
    }

    /** Запити йдуть по одному: ESP32 погано переносить кілька важких відповідей одночасно. */
    private suspend fun loadDetails(c: WledClient) {
        soft { c.getInfo() }?.let { info ->
            if (info.name.isNotBlank()) prefs.name = info.name
            if (info.mac.isNotBlank()) prefs.mac = info.mac
            _ui.update { it.copy(info = info, deviceName = info.name.ifBlank { it.deviceName }) }
        }
        soft { c.getEffects() }?.takeIf { it.isNotEmpty() }?.let { l ->
            prefs.saveNamed("fx", l)
            _ui.update { it.copy(effects = l) }
        }
        soft { c.getPalettes() }?.takeIf { it.isNotEmpty() }?.let { l ->
            prefs.saveNamed("pal", l)
            _ui.update { it.copy(palettes = l) }
        }
        soft { c.getPresets() }?.let { l ->
            prefs.saveNamed("ps", l)
            _ui.update { it.copy(presets = l) }
        }
        soft { c.getCfg() }?.let { cfg ->
            _ui.update { it.copy(bootOff = readBootOff(cfg)) }
            // Щоб віддалено одразу бачити справжній стан, брокер має пам'ятати останні повідомлення стрічки
            val m = cfg.optJSONObject("if")?.optJSONObject("mqtt")
            if (m != null && m.optBoolean("en") && !m.optBoolean("rtn")) soft { c.postCfg(retainCfg()) }
        }
    }

    private suspend fun <T> soft(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun onLocalOk() {
        failures = 0
        rediscoverGap = 45_000L
        if (_ui.value.remote) leaveRemote()
        _ui.update { it.copy(connected = true) }
    }

    private fun onLocalFailure(limit: Int = 2) {
        failures = maxOf(failures + 1, if (limit == 1) 2 else 0)
        if (!_ui.value.remote) {
            if (failures >= 2 && prefs.mqttCfg().ready) enterRemote()
            else if (failures >= 2) _ui.update { it.copy(connected = false, linkKnown = true) }
        }
        if (failures >= 2) rediscover()
    }

    /**
     * Стрічка могла отримати іншу IP-адресу (DHCP) або опинитися в іншій Wi-Fi мережі.
     * Шукаємо її за MAC і, якщо знайшли, тихо перемикаємося на нову адресу.
     */
    private fun rediscover() {
        val now = System.currentTimeMillis()
        if (rediscovering || now - lastRediscover < rediscoverGap) return
        if (prefs.host.isEmpty()) return
        rediscovering = true
        lastRediscover = now
        // Стрічка може бути в іншому місті: шукаємо поруч дедалі рідше, щоб не розряджати телефон
        rediscoverGap = (rediscoverGap * 2).coerceAtMost(600_000L)
        viewModelScope.launch {
            try {
                adopt(findStrip(prefs.mac, prefs.name))
            } finally {
                rediscovering = false
            }
        }
    }

    private fun adopt(host: String?) {
        if (host == null) return
        prefs.host = host
        failures = 0
        _ui.update { it.copy(host = host) }
        refresh(full = true)
    }

    /** Кнопка «Повторити»: пробуємо все спочатку, і по Wi-Fi, і через інтернет. */
    fun reconnect() {
        leaveRemote()
        failures = 0
        lastRediscover = 0L
        _ui.update { it.copy(linkKnown = false) }
        refresh(full = true)
    }

    fun poll() {
        if (System.currentTimeMillis() - lastInteract < 2500 || busy) return
        if (pollJob?.isActive == true || refreshJob?.isActive == true) return
        if (!canReachLocally()) {
            if (prefs.mqttCfg().ready) enterRemote() else _ui.update { it.copy(connected = false, linkKnown = true) }
            return
        }
        pollJob = viewModelScope.launch {
            val seq = commandSeq
            try {
                val st = WledClient(_ui.value.host).getState(if (_ui.value.remote) 1500 else 3500)
                val wasAway = !_ui.value.connected || _ui.value.remote
                onLocalOk()
                // Поки чекали на відповідь, людина могла щось змінити: така відповідь уже застаріла
                if (seq == commandSeq) accept(st)
                if (wasAway || _ui.value.info == null) refresh(full = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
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
        if (_ui.value.remote && setup.value.step != SetupStep.WAITING) leaveRemote()
    }

    fun onForeground() {
        rediscoverGap = 45_000L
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
        viewModelScope.launch {
            if (_ui.value.remote || soft { WledClient(host).setName(n) } == null) {
                notice("Назву збережено лише на цьому телефоні. На стрічку її можна записати, коли ви в одній Wi-Fi мережі.")
            }
        }
    }

    // ---------- черга команд ----------

    /**
     * key: нова команда з тим самим ключем замінює стару, яка ще не пішла.
     * final = false: проміжне значення, поки палець рухається; його можна загубити.
     * done: чи відповідає підтверджений стан команді; null = стрічка на таку команду не відповідає.
     */
    private class Cmd(
        val key: String,
        val json: JSONObject,
        val final: Boolean,
        val done: ((WledState) -> Boolean)?,
    )

    private val pending = LinkedHashMap<String, Cmd>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var executing = false
    private var commandSeq = 0

    private fun send(json: JSONObject, key: String, final: Boolean = true, done: ((WledState) -> Boolean)? = null) {
        lastInteract = System.currentTimeMillis()
        commandSeq++
        if (_ui.value.host.isEmpty() && !_ui.value.remoteReady) return
        pending.remove(key) // свіжа команда стає в кінець, щоб порядок дій зберігся
        pending[key] = Cmd(key, json, final, done)
        wake.trySend(Unit)
    }

    private suspend fun commandLoop() {
        for (u in wake) {
            while (pending.isNotEmpty()) {
                val k = pending.keys.first()
                val cmd = pending.remove(k) ?: continue
                executing = true
                val error = try {
                    execute(cmd)
                } finally {
                    executing = false
                }
                if (pending.isEmpty()) {
                    if (error != null && cmd.final) {
                        notice(error)
                        truth?.let { accept(it, force = true) }
                    } else if (cmd.final) {
                        truth?.let { accept(it, force = true) }
                    }
                }
                if (!cmd.final) delay(if (_ui.value.remote) 200 else 60)
            }
        }
    }

    /** null = стрічка підтвердила команду, інакше причина невдачі. */
    private suspend fun execute(cmd: Cmd): String? {
        if (!_ui.value.remote) {
            if (canReachLocally()) {
                repeat(if (cmd.final) 2 else 1) {
                    try {
                        val st = WledClient(_ui.value.host).command(cmd.json)
                        failures = 0
                        _ui.update { it.copy(connected = true) }
                        if (st != null) truth = st
                        return null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }
            if (!cmd.final) return "Стрічка не відповідає"
            if (!prefs.mqttCfg().ready) {
                _ui.update { it.copy(connected = false, linkKnown = true) }
                failures = failures.coerceAtLeast(2)
                rediscover()
                return "Стрічка не відповідає. Команду не виконано."
            }
            enterRemote()
        }
        return executeRemote(cmd)
    }

    private suspend fun executeRemote(cmd: Cmd): String? {
        val ready = withTimeoutOrNull(if (cmd.final) 12_000 else 500) {
            _ui.first { it.broker == BrokerState.READY && it.stripOnline != null }
        }
        if (ready == null) {
            return if (_ui.value.broker == BrokerState.READY) "Стрічка не відповідає" else "Команду не надіслано: ${_ui.value.mqttStatus}"
        }
        if (_ui.value.stripOnline == false) return "Стрічка офлайн. Команду не виконано."
        val body = cmd.json.toString()
        if (!cmd.final) {
            mqtt?.publish(body)
            return null
        }
        val done = cmd.done
        repeat(2) {
            val before = answers.value
            if (mqtt?.publish(body) != true) return "Немає зв'язку з інтернетом. Команду не надіслано."
            if (done == null) return null
            // Якщо все й так уже як треба, WLED нічого не змінює і мовчить
            if (truth?.let(done) == true) return null
            val ok = withTimeoutOrNull(5_000) { answers.first { it > before && truth?.let(done) == true } }
            if (ok != null) return null
            if (pending.isNotEmpty()) return null // уже є новіша команда, підтвердимо її
        }
        return "Стрічка не підтвердила команду. Спробуй ще раз."
    }

    fun notice(text: String) {
        _ui.update { it.copy(notice = text) }
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch {
            delay(6_000)
            _ui.update { it.copy(notice = null) }
        }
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

    private fun storeMqtt(cfg: MqttCfg) {
        prefs.mqttHost = cfg.host
        prefs.mqttPort = cfg.port
        prefs.mqttUser = cfg.user
        prefs.mqttPass = cfg.pass
        prefs.mqttTopic = cfg.topic
        prefs.mqttTls = cfg.tls
        _ui.update { it.copy(remoteReady = cfg.ready) }
    }

    fun saveMqtt(cfg: MqttCfg): Boolean {
        cfg.problem()?.let { p ->
            _ui.update { it.copy(mqttInfo = p) }
            return false
        }
        storeMqtt(cfg)
        _ui.update { it.copy(mqttInfo = "Збережено на цьому телефоні") }
        if (_ui.value.remote) {
            leaveRemote()
            enterRemote()
        }
        return true
    }

    /** Код для другого телефона. Містить пароль до брокера, тому показуємо попередження. */
    fun shareCode(): String = ShareCode.make(prefs.mqttCfg(), _ui.value.deviceName, prefs.mac)

    fun acceptShareCode(text: String): Boolean {
        val a = ShareCode.parse(text) ?: return false
        storeMqtt(a.cfg)
        if (a.name.isNotBlank()) prefs.name = a.name
        if (a.mac.isNotBlank()) prefs.mac = a.mac
        _ui.update { it.copy(deviceName = prefs.name, error = null) }
        leaveRemote()
        enterRemote()
        viewModelScope.launch { adopt(findStrip(prefs.mac, prefs.name)) }
        return true
    }

    private fun enterRemote() {
        val cfg = prefs.mqttCfg()
        if (!cfg.ready || _ui.value.remote) return
        _ui.update { it.copy(remote = true, connected = false, broker = BrokerState.CONNECTING, stripOnline = null) }
        var self: MqttLink? = null
        val link = MqttLink(
            cfg = cfg,
            scope = viewModelScope,
            onMessage = { leaf, payload, retained ->
                viewModelScope.launch { if (mqtt === self) onMqtt(leaf, payload, retained) }
            },
            onState = { st -> viewModelScope.launch { if (mqtt === self) onBroker(st) } },
        )
        self = link
        mqtt = link
        link.start()
    }

    private fun leaveRemote() {
        val l = mqtt
        mqtt = null
        onlineJob?.cancel()
        _ui.update { it.copy(remote = false, broker = BrokerState.CONNECTING, stripOnline = null) }
        l?.close()
    }

    private fun onBroker(st: BrokerState) {
        _ui.update { it.copy(broker = st, stripOnline = null, connected = false) }
        onlineJob?.cancel()
        if (st == BrokerState.READY) {
            onlineJob = viewModelScope.launch {
                // Брокер віддає збережений статус одразу. Тиша означає, що стрічка ніколи не виходила на зв'язок
                delay(6_000)
                if (_ui.value.stripOnline == null) setStripOnline(false)
            }
        }
    }

    private fun setStripOnline(on: Boolean) {
        _ui.update { it.copy(stripOnline = on, connected = it.broker == BrokerState.READY && on) }
    }

    private fun onMqtt(leaf: String, payload: String, retained: Boolean) {
        if (leaf == "status") {
            val on = payload.trim().equals("online", ignoreCase = true)
            setStripOnline(on)
            if (on && !retained) freshOnline.value++
            return
        }
        val st = applyMqtt(truth ?: _ui.value.state, leaf, payload) ?: return
        accept(st)
        if (!retained) {
            if (_ui.value.stripOnline != true) setStripOnline(true)
            answers.value++
        }
    }

    /** Скільки разів стрічка щойно вийшла на зв'язок (збережені старі повідомлення не рахуються). */
    private val freshOnline = MutableStateFlow(0)

    /** Записує налаштування брокера на саму стрічку (потрібне пряме з'єднання) і перезавантажує її. */
    fun pushMqttToStrip(cfg: MqttCfg) {
        val host = _ui.value.host
        if (host.isEmpty() || _ui.value.remote) {
            _ui.update { it.copy(mqttInfo = "Для запису на стрічку під'єднайся до домашньої Wi-Fi мережі.") }
            return
        }
        if (!saveMqtt(cfg)) return
        _ui.update { it.copy(mqttBusy = true, mqttInfo = "Записую на стрічку…") }
        viewModelScope.launch {
            val msg = run {
                try {
                    val c = WledClient(host)
                    val m = JSONObject()
                        .put("en", true)
                        .put("broker", cfg.host)
                        .put("port", cfg.port)
                        .put("user", cfg.user)
                        .put("psk", cfg.pass)
                        .put("cid", "lumi-strip")
                        .put("rtn", true)
                        .put("topics", JSONObject().put("device", cfg.topic).put("group", cfg.topic + "-all"))
                    c.postCfg(JSONObject().put("if", JSONObject().put("mqtt", m)))
                    val back = c.getCfg().optJSONObject("if")?.optJSONObject("mqtt")
                    val ok = back != null && back.optString("broker") == cfg.host &&
                        back.optJSONObject("topics")?.optString("device") == cfg.topic
                    if (ok) {
                        delay(1500) // WLED спершу дописує налаштування у пам'ять
                        soft { c.reboot() }
                        "Готово: налаштування записані, стрічка перезавантажується (~20 с)."
                    } else {
                        "Стрічка не прийняла налаштування. Введи їх вручну у веб-панелі: Wi-Fi → Sync Interfaces → MQTT."
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Не вдалося записати: ${Http.explain(e)}"
                }
            }
            _ui.update { it.copy(mqttBusy = false, mqttInfo = msg) }
        }
    }

    // ---------- керування ----------

    fun setPower(on: Boolean) {
        local { it.copy(on = on) }
        send(JSONObject().put("on", on), key = "on") { it.on == on }
    }

    fun togglePower() = setPower(!_ui.value.state.on)

    fun setBrightness(v: Int, final: Boolean = false) {
        val b = v.coerceIn(1, 255)
        local { it.copy(bri = b, on = true) }
        send(JSONObject().put("on", true).put("bri", b), key = "bri", final = final) { it.on && it.bri == b }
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
        send(JSONObject().put("on", true).put("seg", seg), key = "col", final = final) { it.on && it.color == c }
    }

    fun setEffect(id: Int) {
        local { it.copy(fx = id, on = true) }
        send(JSONObject().put("on", true).put("seg", segment { put("fx", id) }), key = "fx") { it.on && it.fx == id }
    }

    fun setPalette(id: Int) {
        local { it.copy(pal = id, on = true) }
        send(JSONObject().put("on", true).put("seg", segment { put("pal", id) }), key = "pal") { it.on && it.pal == id }
    }

    fun setSpeed(v: Int, final: Boolean = false) {
        local { it.copy(speed = v) }
        send(JSONObject().put("seg", segment { put("sx", v) }), key = "sx", final = final) { it.speed == v }
    }

    fun setIntensity(v: Int, final: Boolean = false) {
        local { it.copy(intensity = v) }
        send(JSONObject().put("seg", segment { put("ix", v) }), key = "ix", final = final) { it.intensity == v }
    }

    fun commitSpeed() = setSpeed(_ui.value.state.speed, true)
    fun commitIntensity() = setIntensity(_ui.value.state.intensity, true)

    fun applyPreset(id: Int) {
        send(JSONObject().put("on", true).put("ps", id), key = "ps")
        viewModelScope.launch {
            delay(600)
            lastInteract = 0L
            refresh()
        }
    }

    fun startTimer(minutes: Int) {
        val nl = JSONObject().put("on", true).put("dur", minutes).put("mode", 1).put("tbri", 0)
        send(JSONObject().put("on", true).put("nl", nl), key = "nl") { it.nlOn }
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
                    if (s.timerEndsAt == ends && s.stripOnline == true) s.copy(state = s.state.copy(nlOn = false, on = false), timerEndsAt = 0L) else s
                }
            }
        }
    }

    fun cancelTimer() {
        truth = truth?.copy(nlOn = false)
        send(JSONObject().put("nl", JSONObject().put("on", false)), key = "nl")
        _ui.update { it.copy(state = it.state.copy(nlOn = false), timerEndsAt = 0L) }
    }

    fun reboot() {
        // Після цієї команди стрічка зникає на кілька секунд і може не встигнути відповісти
        viewModelScope.launch {
            if (_ui.value.remote) mqtt?.publish(JSONObject().put("rb", true).toString())
            else soft { WledClient(_ui.value.host).reboot() }
            notice("Стрічка перезавантажується, це до 20 секунд")
        }
    }

    private fun retainCfg() = JSONObject().put("if", JSONObject().put("mqtt", JSONObject().put("rtn", true)))

    // ---------- поведінка після подачі живлення ----------

    private fun readBootOff(cfg: JSONObject): Boolean? {
        val def = cfg.optJSONObject("def") ?: return null
        return !def.optBoolean("on", true) && def.optInt("ps", 0) == 0
    }

    fun setBootOff(off: Boolean) {
        if (_ui.value.remote || _ui.value.host.isEmpty()) {
            notice("Це налаштування записується, коли телефон і стрічка в одній Wi-Fi мережі.")
            return
        }
        _ui.update { it.copy(bootBusy = true) }
        viewModelScope.launch {
            val c = WledClient(_ui.value.host)
            val real = soft {
                c.postCfg(bootCfg(off))
                readBootOff(c.getCfg())
            }
            _ui.update { it.copy(bootBusy = false, bootOff = real ?: it.bootOff) }
            if (real != off) notice("Стрічка не прийняла налаштування. Спробуй ще раз.")
        }
    }

    // ---------- Wi-Fi самої стрічки ----------

    private val ap = StripAp(app)
    private val _setup = MutableStateFlow(SetupState())
    val setup: StateFlow<SetupState> = _setup.asStateFlow()
    private var setupClient: WledClient? = null
    private var setupJob: Job? = null

    fun setupReset() {
        setupJob?.cancel()
        setupClient = null
        ap.release()
        _setup.value = SetupState()
    }

    /** Стрічка вже доступна (вдома або через роздачу телефона): точка WLED-AP не потрібна. */
    fun setupDirect() = beginSetup { WledClient(_ui.value.host) }

    /** Людина сама під'єдналася до WLED-AP у налаштуваннях телефона. */
    fun setupManualAp() = beginSetup { WledClient(WLED_AP_IP) }

    private var apPassword = "wled1234"

    private suspend fun joinAp(): WledClient? {
        _setup.update { it.copy(step = SetupStep.JOINING) }
        return ap.join(apPassword)?.let { WledClient(WLED_AP_IP, listOf(it)) }
    }

    fun setupViaAp(password: String) {
        apPassword = password
        beginSetup { joinAp() }
    }

    /** Стрічка не вийшла в мережу: питаємо її саму через її точку, що сталося, і даємо виправити. */
    fun setupDiagnose() {
        val before = _setup.value
        beginSetup(before) { joinAp() }
    }

    private fun beginSetup(failed: SetupState? = null, open: suspend () -> WledClient?) {
        fun fail(why: String) {
            _setup.value = failed?.copy(step = SetupStep.FAILED, error = why) ?: SetupState(error = why)
        }
        setupJob?.cancel()
        _setup.value = SetupState(step = SetupStep.LOADING)
        setupJob = viewModelScope.launch {
            val c = open()
            if (c == null) {
                fail(
                    if (failed == null) "Не вдалося під'єднатися до точки стрічки. Вона то з'являється, то зникає, тому спробуй ще раз."
                    else "Точки стрічки не видно. Коли стрічка входить у мережу, точка зникає, тож натисни «Перевірити ще раз». " +
                        "Якщо не допоможе, вимкни й увімкни її живлення."
                )
                return@launch
            }
            _setup.update { it.copy(step = SetupStep.LOADING) }
            val info = retry(4) { c.getInfo() }
            if (info == null) {
                ap.release()
                fail("Під'єдналися, але стрічка не відповіла. Вимкни й увімкни її живлення та спробуй ще раз.")
                return@launch
            }
            setupClient = c
            val known = retry(3) { c.getCfg() }?.optJSONObject("nw")?.optJSONArray("ins")
            _setup.update {
                it.copy(step = SetupStep.PICK, info = info, saved = savedWifi(known), searching = true, target = failed?.target.orEmpty())
            }
            scanFromStrip(c)
            if (failed != null) {
                _setup.update { it.copy(reason = whyNotJoined(failed.target, it.networks, confirmed = true)) }
            }
        }
    }

    fun setupRescan() {
        val c = setupClient ?: return
        setupJob?.cancel()
        setupJob = viewModelScope.launch { scanFromStrip(c) }
    }

    private suspend fun scanFromStrip(c: WledClient) {
        _setup.update { it.copy(searching = true) }
        for (i in 0 until 8) {
            val l = soft { c.getNetworks() }.orEmpty()
            if (l.isNotEmpty()) {
                _setup.update { s ->
                    val here = s.info?.bssid.orEmpty().lowercase()
                    s.copy(networks = l, current = l.firstOrNull { here in it.bssids }?.ssid)
                }
                break
            }
            delay(1500)
        }
        _setup.update { it.copy(searching = false) }
    }

    private suspend fun <T> retry(n: Int, block: suspend () -> T): T? {
        repeat(n) { i ->
            soft { block() }?.let { return it }
            if (i < n - 1) delay(1000)
        }
        return null
    }

    /** Стрічка забуває мережу. Останню не чіпаємо: інакше вона лишиться зовсім без зв'язку. */
    fun setupDelete(ssid: String) {
        val c = setupClient ?: return
        val s = _setup.value
        if (s.deleting || ssid == s.current || s.saved.size < 2) return
        setupJob?.cancel()
        _setup.update { it.copy(deleting = true, searching = false, error = null) }
        setupJob = viewModelScope.launch {
            val left = retry(3) {
                val nw = c.getCfg().getJSONObject("nw").getJSONArray("ins")
                if (ssid in savedWifi(nw)) {
                    check(savedWifi(nw).size > 1)
                    c.postCfg(JSONObject().put("nw", JSONObject().put("ins", dropWifi(nw, ssid))))
                }
                savedWifi(c.getCfg().getJSONObject("nw").getJSONArray("ins")).also { check(ssid !in it) }
            }
            _setup.update {
                it.copy(
                    deleting = false,
                    saved = left ?: it.saved,
                    error = if (left == null) "Не вдалося видалити мережу. Спробуй ще раз." else null,
                )
            }
        }
    }

    fun setupSave(ssid: String, pass: String) {
        val c = setupClient ?: return
        val err = Validate.ssid(ssid) ?: Validate.wifiPass(pass)
        if (err != null) {
            _setup.update { it.copy(error = err) }
            return
        }
        val seen = _setup.value.networks.firstOrNull { it.ssid == ssid }
        if (pass.isEmpty() && seen?.open != true && ssid !in _setup.value.saved) {
            _setup.update { it.copy(error = "Введи пароль від цієї мережі") }
            return
        }
        setupJob?.cancel()
        _setup.update { it.copy(step = SetupStep.SAVING, target = ssid, error = null, reason = null) }
        setupJob = viewModelScope.launch {
            val mac = _setup.value.info?.mac.orEmpty()
            val name = _setup.value.info?.name.orEmpty()
            val ok = retry(3) {
                val known = c.getCfg().optJSONObject("nw")?.optJSONArray("ins")
                if (wifiSlot(known, ssid, pass) < 0) return@retry false
                val body = bootCfg(true).put("nw", JSONObject().put("ins", mergeWifi(known, ssid, pass)))
                c.postCfg(body)
                val now = c.getCfg().optJSONObject("nw")?.optJSONArray("ins")
                check((0 until (now?.length() ?: 0)).any { now?.optJSONObject(it)?.optString("ssid") == ssid })
                true
            }
            if (ok != true) {
                _setup.update {
                    it.copy(
                        step = SetupStep.PICK,
                        error = if (ok == false) "Стрічка вже пам'ятає $WLED_MAX_WIFI мережі. Видали одну зі списку вгорі."
                        else "Стрічка не зберегла мережу. Спробуй ще раз.",
                    )
                }
                return@launch
            }
            if (mac.isNotBlank()) prefs.mac = mac
            if (name.isNotBlank()) prefs.name = name
            _ui.update { it.copy(deviceName = prefs.name, bootOff = true) }
            delay(1500)
            soft { c.reboot() }
            setupClient = null
            ap.release()
            truth = null
            _setup.update { it.copy(step = SetupStep.WAITING) }
            waitForStrip(ssid)
        }
    }

    /** Чекаємо, поки стрічка з'явиться в мережі: шукаємо її поруч або чуємо через брокера. */
    private suspend fun waitForStrip(ssid: String) {
        leaveRemote()
        enterRemote()
        val seen = freshOnline.value
        delay(6_000)
        var where: String? = null
        val ok = withTimeoutOrNull(100_000) {
            while (true) {
                where = findStrip(prefs.mac, prefs.name)
                if (where != null || freshOnline.value > seen) break
                delay(3_000)
            }
            true
        }
        if (ok == true) {
            adopt(where)
            _setup.update { it.copy(step = SetupStep.DONE, viaInternet = where == null) }
        } else {
            _setup.update {
                it.copy(
                    step = SetupStep.FAILED,
                    error = whyNotJoined(ssid, it.networks, confirmed = false),
                )
            }
        }
    }

    fun setupCheckAgain() {
        val ssid = _setup.value.target
        setupJob?.cancel()
        _setup.update { it.copy(step = SetupStep.WAITING, error = null) }
        setupJob = viewModelScope.launch { waitForStrip(ssid) }
    }

    // ---------- пошук і підключення ----------

    private fun addFound(name: String, host: String) {
        _ui.update { s ->
            if (s.found.any { it.host == host }) s else s.copy(found = s.found + Found(name, host))
        }
    }

    fun startDiscovery() {
        stopDiscovery()
        val nets = LocalNet.subnets()
        _ui.update { it.copy(found = emptyList(), scanning = nets.isNotEmpty(), noWifi = nets.isEmpty(), scan = null, error = null) }
        if (nets.isEmpty()) return
        nsd = NsdFinder(getApplication<Application>()) { n, h -> addFound(n, h) }.also { it.start() }
        scanJob = viewModelScope.launch {
            scanSubnets(nets, onProgress = { p -> _ui.update { it.copy(scan = p) } }) { i, h -> addFound(i.name, h) }
            _ui.update { it.copy(scanning = false) }
        }
    }

    fun stopDiscovery() {
        nsd?.stop()
        nsd = null
        scanJob?.cancel()
        scanJob = null
        _ui.update { it.copy(scanning = false) }
    }

    fun connect(raw: String, onSuccess: () -> Unit) {
        val host = Validate.cleanHost(raw)
        Validate.stripHost(host)?.let { p ->
            _ui.update { it.copy(error = p) }
            return
        }
        _ui.update { it.copy(connecting = true, error = null) }
        viewModelScope.launch {
            val info = try {
                WledClient(host).getInfo(4000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        connecting = false,
                        error = "Не вдалося підключитися до $host: ${Http.explain(e)}. Перевір, що телефон у тій самій Wi-Fi мережі, що й стрічка.",
                    )
                }
                return@launch
            }
            prefs.host = host
            prefs.name = info.name
            if (info.mac.isNotBlank()) prefs.mac = info.mac
            if (_ui.value.remote) leaveRemote()
            failures = 0
            _ui.update {
                it.copy(host = host, deviceName = info.name, connecting = false, connected = true, info = info, bootOff = null)
            }
            stopDiscovery()
            refresh(full = true)
            onSuccess()
        }
    }

    // ---------- оновлення з GitHub ----------

    fun setRepo(v: String) {
        val r = v.trim()
        Validate.repo(r)?.let { p ->
            _ui.update { it.copy(updateStatus = p) }
            return
        }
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
            val res = runCatching { Updater.fetchLatest(repo, prefs.token) }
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
                        updateStatus = if (manual) "Не вдалося перевірити: ${Http.explain(e)}" else it.updateStatus,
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
            val res = runCatching {
                val f = Updater.download(app, r, prefs.token) { p -> _ui.update { s -> s.copy(downloadProgress = p) } }
                val problem = withContext(Dispatchers.IO) { Updater.verify(app, f) }
                if (problem != null) {
                    f.delete()
                    throw java.io.IOException("$problem. Встановлення зупинено.")
                }
                f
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
                    it.copy(downloadProgress = -1f, updateStatus = "Не вдалося оновити: ${Http.explain(e)}")
                }
            }
        }
    }

    // Наприкінці класу: до цього моменту всі поля вже створені
    init {
        LocalNet.init(app)
        viewModelScope.launch { commandLoop() }
        if (prefs.host.isEmpty() && prefs.mqttCfg().ready) enterRemote()
        checkUpdate(manual = false)
    }

    override fun onCleared() {
        mqtt?.close()
        ap.release()
        stopDiscovery()
        super.onCleared()
    }
}
