package nl.fordis.core

/** Eén diagnostische gebeurtenis. Alleen technische metadata, nooit berichtinhoud. */
class DiagnosticEvent(val timeMillis: Long, val type: String, val fields: Map<String, String>)

/**
 * Begrensd gebeurtenissenlogboek met CSV- en JSON-export (Diagnostics-scherm, testregistratie).
 */
class DiagnosticsLog(private val clock: Clock, private val capacity: Int = 5000) {
    private val events = ArrayDeque<DiagnosticEvent>()
    var listener: ((DiagnosticEvent) -> Unit)? = null

    fun event(type: String, vararg fields: Pair<String, Any?>) {
        val e = DiagnosticEvent(clock.nowMillis(), type, fields.associate { it.first to (it.second?.toString() ?: "") })
        if (events.size >= capacity) events.removeFirst()
        events.addLast(e)
        listener?.invoke(e)
    }

    fun snapshot(): List<DiagnosticEvent> = events.toList()
    fun clear() = events.clear()

    fun toCsv(): String = buildString {
        append("time_ms,type,fields\n")
        for (e in events) {
            append(e.timeMillis).append(',').append(csv(e.type)).append(',')
            append(csv(e.fields.entries.joinToString(";") { "${it.key}=${it.value}" })).append('\n')
        }
    }

    fun toJson(): String = buildString {
        append("[")
        events.forEachIndexed { i, e ->
            if (i > 0) append(',')
            append("{\"time_ms\":").append(e.timeMillis).append(",\"type\":").append(jsonString(e.type)).append(",\"fields\":{")
            e.fields.entries.forEachIndexed { j, (k, v) -> if (j > 0) append(','); append(jsonString(k)).append(':').append(jsonString(v)) }
            append("}}")
        }
        append("]")
    }

    companion object {
        fun csv(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' || it == ';' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        fun jsonString(s: String) = buildString {
            append('"')
            for (c in s) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c.code < 0x20 -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> append(c)
            }
            append('"')
        }
    }
}
