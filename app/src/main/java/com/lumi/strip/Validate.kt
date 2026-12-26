package com.lumi.strip

/** Перевірки введених значень. Чисті функції без Android, покриті тестами. */
object Validate {
    private val label = Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")

    fun ipv4(s: String): IntArray? {
        val p = s.split('.')
        if (p.size != 4) return null
        val n = p.map { if (it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit)) it.toInt() else -1 }
        return if (n.all { it in 0..255 }) n.toIntArray() else null
    }

    private fun hostname(s: String) = s.length in 1..253 && s.split('.').all { label.matches(it) }

    /** Прибирає http:// і зайвий шлях, лишає адресу з необов'язковим портом. */
    fun cleanHost(raw: String): String =
        raw.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').trim()

    /** Адреса з домашньої мережі: лише з такими додаток говорить без шифрування. */
    fun isLocalHost(hostPort: String): Boolean {
        val h = hostPort.substringBefore(':')
        val ip = ipv4(h)
        if (ip != null) {
            return when {
                ip[0] == 10 || ip[0] == 127 -> true
                ip[0] == 172 && ip[1] in 16..31 -> true
                ip[0] == 192 && ip[1] == 168 -> true
                ip[0] == 169 && ip[1] == 254 -> true
                h == WLED_AP_IP -> true
                else -> false
            }
        }
        if (h.isNotEmpty() && h.all { it.isDigit() || it == '.' }) return false
        return hostname(h) && (!h.contains('.') || h.endsWith(".local", ignoreCase = true))
    }

    /** null = усе гаразд, інакше текст помилки. */
    fun stripHost(hostPort: String): String? {
        if (hostPort.isBlank()) return "Введи адресу стрічки"
        val port = hostPort.substringAfter(':', "80").toIntOrNull()
        if (port == null || port !in 1..65535) return "Неправильний порт"
        return if (isLocalHost(hostPort)) null else "Це не схоже на адресу в домашній мережі, наприклад 192.168.1.50"
    }

    fun port(s: String): String? =
        if ((s.trim().toIntOrNull() ?: 0) in 1..65535) null else "Порт має бути від 1 до 65535"

    // Обмеження полів у WLED: довші значення стрічка мовчки обрізає
    fun broker(s: String): String? = when {
        s.isBlank() -> "Введи адресу брокера"
        s.length > 32 -> "Стрічка приймає адресу до 32 символів"
        s.contains("://") || (ipv4(s) == null && !hostname(s)) -> "Лише адреса, без mqtt:// і порту"
        else -> null
    }

    fun topic(s: String): String? = when {
        s.isBlank() -> "Введи топік"
        s.length > 32 -> "Стрічка приймає топік до 32 символів"
        s.any { it == '#' || it == '+' || it.isWhitespace() || it.code < 32 } -> "Топік без пробілів і знаків # та +"
        else -> null
    }

    fun mqttUser(s: String): String? = if (s.length > 40) "Стрічка приймає до 40 символів" else null
    fun mqttPass(s: String): String? = if (s.length > 64) "Стрічка приймає до 64 символів" else null

    fun repo(s: String): String? =
        if (Regex("^[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}$").matches(s.trim())) null
        else "Формат: користувач/репозиторій"

    fun ssid(s: String): String? = when {
        s.isEmpty() -> "Вибери або введи мережу"
        s.toByteArray(Charsets.UTF_8).size > 32 -> "Назва мережі задовга"
        else -> null
    }

    fun wifiPass(s: String): String? =
        if (s.isEmpty() || s.length in 8..63) null else "Пароль Wi-Fi має від 8 до 63 символів"
}

const val WLED_AP_IP = "4.3.2.1"

/** Адреси для перебору. partial = мережа більша за /24, перевіряємо лише сусідні 254 адреси. */
data class ScanPlan(val hosts: List<String>, val partial: Boolean)

fun scanPlan(ip: String, prefix: Int): ScanPlan {
    val p = Validate.ipv4(ip) ?: return ScanPlan(emptyList(), false)
    if (prefix > 30) return ScanPlan(emptyList(), false)
    val bits = prefix.coerceAtLeast(24)
    val size = 1 shl (32 - bits)
    val base = p[3] / size * size
    val hosts = (base + 1 until base + size - 1).filter { it != p[3] }.map { "${p[0]}.${p[1]}.${p[2]}.$it" }
    return ScanPlan(hosts, prefix < 24)
}
