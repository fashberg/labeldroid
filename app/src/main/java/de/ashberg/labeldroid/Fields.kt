package de.ashberg.labeldroid

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Felder in Texten, QR- und Barcodes, die erst beim Drucken ihren Wert bekommen: „{Datum:dd.MM.yyyy}“, „{Uhrzeit:HH:mm}“,
 * „{Datum+Uhrzeit:…}“ und „{Zähler:001}“. Der Zähler trägt seinen nächsten Wert selbst; Englisch und Deutsch gelten immer beide.
 */
object Fields {
    enum class Type(val en: String, val de: String, val label: Int) {
        DATE("date", "Datum", R.string.field_date),
        TIME("time", "Uhrzeit", R.string.field_time),
        BOTH("date+time", "Datum+Uhrzeit", R.string.field_both),
        COUNTER("counter", "Zähler", R.string.field_counter),
    }

    class Field(val type: Type, val value: String, val range: IntRange)

    private val PATTERN = Regex("""\{(date\+time|datum\+uhrzeit|date|datum|time|uhrzeit|counter|zähler):([^{}\n]*)\}""", RegexOption.IGNORE_CASE)

    fun find(text: String): List<Field> = if ('{' !in text) emptyList() else PATTERN.findAll(text).map { m ->
        val name = m.groupValues[1].lowercase(Locale.ROOT)
        Field(Type.entries.first { it.en == name || it.de.lowercase(Locale.ROOT) == name }, m.groupValues[2], m.range)
    }.toList()

    fun token(type: Type, value: String, german: Boolean) = "{${if (german) type.de else type.en}:$value}"

    /** Ersetzt nur den Wert des Feldes [f] und lässt den Namen, wie er geschrieben wurde. */
    fun withValue(text: String, f: Field, value: String): String {
        val token = text.substring(f.range)
        return text.replaceRange(f.range, token.substringBefore(':') + ":" + value + "}")
    }

    /** Null bei ungültigem Format. */
    fun format(pattern: String, now: ZonedDateTime, locale: Locale = Locale.getDefault()): String? =
        if (pattern.isBlank()) null else runCatching { DateTimeFormatter.ofPattern(pattern, locale).format(now) }.getOrNull()

    fun valid(f: Field, now: ZonedDateTime = ZonedDateTime.now()) =
        if (f.type == Type.COUNTER) next(f.value) != null else format(f.value, now) != null

    /** Text, wie er gedruckt wird; [step] zählt weitere Exemplare. Ungültige Felder bleiben stehen. */
    fun expand(text: String, now: ZonedDateTime = ZonedDateTime.now(), step: Int = 0) = replace(text) { f ->
        if (f.type == Type.COUNTER) count(f.value, step) else format(f.value, now)
    }

    /** Stellt alle Zähler um [steps] weiter. */
    fun advance(text: String, steps: Int = 1) = replace(text) { f ->
        if (f.type == Type.COUNTER) count(f.value, steps)?.let { withValue(text.substring(f.range), Field(f.type, f.value, 0..f.range.last - f.range.first), it) } else null
    }

    private fun replace(text: String, value: (Field) -> String?): String {
        val fields = find(text)
        if (fields.isEmpty()) return text
        val out = StringBuilder()
        var pos = 0
        for (f in fields) {
            out.append(text, pos, f.range.first).append(value(f) ?: text.substring(f.range))
            pos = f.range.last + 1
        }
        return out.append(text, pos, text.length).toString()
    }

    private fun count(value: String, steps: Int): String? {
        var v = value
        if (steps == 0) return v.takeIf { next(it) != null }
        repeat(steps) { v = next(v) ?: return null }
        return v
    }

    /**
     * Zählt die letzte Ziffern- oder Buchstabengruppe weiter: 001 → 002, 99 → 100, a → b, z → aa, A9 → A10.
     * Null, wenn es nichts zu zählen gibt.
     */
    fun next(value: String): String? {
        fun kind(c: Char) = if (c in '0'..'9') 1 else if (c in 'a'..'z' || c in 'A'..'Z') 2 else 0
        val end = value.indexOfLast { kind(it) != 0 }
        if (end < 0) return null
        var start = end
        while (start > 0 && kind(value[start - 1]) == kind(value[end])) start--
        val run = value.substring(start, end + 1).toCharArray()
        var i = run.lastIndex
        while (i >= 0) {
            when (run[i]) {
                '9' -> run[i] = '0'
                'z' -> run[i] = 'a'
                'Z' -> run[i] = 'A'
                else -> { run[i]++; break }
            }
            i--
        }
        val carry = if (i >= 0) "" else if (run[0] == '0') "1" else run[0].toString()
        return value.substring(0, start) + carry + String(run) + value.substring(end + 1)
    }
}
