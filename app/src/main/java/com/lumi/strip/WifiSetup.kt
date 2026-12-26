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
    val error: String? = null,
)

/** Чи світитись одразу після подачі живлення. Стартовий пресет теж вмикає світло, тому його знімаємо. */
fun bootCfg(off: Boolean): JSONObject {
    val def = JSONObject().put("on", !off)
    if (off) def.put("ps", 0)
    return JSONObject().put("def", def)
}
