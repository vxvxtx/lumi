package com.lumi.strip

import org.json.JSONObject

enum class SetupStep { INTRO, JOINING, LOADING, PICK, SAVING, WAITING, DONE, FAILED }

data class SetupState(
    val step: SetupStep = SetupStep.INTRO,
    val info: WledInfo? = null,
    val networks: List<WifiSeen> = emptyList(),
    val saved: List<String> = emptyList(),
    val searching: Boolean = false,
    val target: String = "",
    val viaInternet: Boolean = false,
    /** Мережа, в якій стрічка зараз; null = не визначили. */
    val current: String? = null,
    val deleting: Boolean = false,
    /** Чому минулого разу не вийшло (після перевірки через точку стрічки). */
    val reason: String? = null,
    val error: String? = null,
)

/** Чи світитись одразу після подачі живлення. Стартовий пресет теж вмикає світло, тому його знімаємо. */
fun bootCfg(off: Boolean): JSONObject {
    val def = JSONObject().put("on", !off)
    if (off) def.put("ps", 0)
    return JSONObject().put("def", def)
}

/**
 * Чому стрічка не увійшла в мережу. WLED причину не каже, тому судимо з того, чи чує вона цю мережу.
 * confirmed: стрічка точно поза мережею, бо ми щойно говорили з нею через її точку.
 */
fun whyNotJoined(ssid: String, heard: List<WifiSeen>, confirmed: Boolean): String {
    val n = heard.firstOrNull { it.ssid == ssid }
    val reason = when {
        heard.isEmpty() -> "Стрічка не змогла перевірити, які мережі поруч. Перевір пароль і відстань до роутера."
        n == null -> "Стрічка не чує мережі «$ssid». Перевір назву, постав стрічку ближче до роутера " +
            "і переконайся, що на ньому ввімкнено 2.4 ГГц."
        n.rssi < -82 -> "Стрічка ледь чує «$ssid»: сигнал дуже слабкий. Постав її ближче до роутера."
        else -> "Стрічка добре чує «$ssid», тож найімовірніше не підійшов пароль. Великі й малі літери різняться."
    }
    return if (confirmed) reason
    else "$reason\n\nЯкщо телефон зараз в іншій мережі, під'єднай його до «$ssid» і перевір ще раз."
}
