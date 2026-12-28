package de.ashberg.labeldroid

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Felder in Texten, QR- und Barcodes, die erst beim Drucken ihren Wert bekommen: „{Datum:dd.MM.yyyy}“, „{Uhrzeit:HH:mm}“,
 * „{Datum+Uhrzeit:…}“ und „{Zähler:001}“. „{Feld:3}“ übernimmt den Inhalt des Elements 3, „{Feld:3,4}“ erst ab dessen
 * viertem Zeichen. Der Zähler trägt seinen nächsten Wert selbst; Englisch und Deutsch gelten immer beide.
 */
object Fields {
    enum class Type(val en: String, val de: String, val label: Int) {
        DATE("date", "Datum", R.string.field_date),
        TIME("time", "Uhrzeit", R.string.field_time),
        BOTH("date+time", "Datum+Uhrzeit", R.string.field_both),
        COUNTER("counter", "Zähler", R.string.field_counter),
        LINK("field", "Feld", R.string.field_link),
    }

    class Field(val type: Type, val value: String, val range: IntRange) {
        /** Bei Verweisen: Nummer des Elements und erstes Zeichen, ab 1 gezählt. */
        val link: Pair<Long, Int>? get() = LINK_VALUE.matchEntire(value.trim())?.takeIf { type == Type.LINK }?.let { m ->
            val id = m.groupValues[1].toLongOrNull() ?: return null
            id to (m.groupValues[2].ifEmpty { "1" }.toIntOrNull()?.takeIf { it > 0 } ?: return null)
        }
    }

    private val LINK_VALUE = Regex("""(\d+)(?:\s*,\s*(\d+))?""")

    private val PATTERN = Regex("""\{(date\+time|datum\+uhrzeit|date|datum|time|uhrzeit|counter|zähler|field|feld):([^{}\n]*)\}""", RegexOption.IGNORE_CASE)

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

    fun valid(f: Field, refs: Map<Long, String> = emptyMap()): Boolean = when (f.type) {
        Type.COUNTER -> next(f.value) != null
        Type.LINK -> follow(f, refs, emptySet()) { true } != null
        else -> format(f.value, ZonedDateTime.now()) != null
    }

    /** Alle Texte, auf die [text] direkt oder über weitere Verweise zugreift, nach Nummer des Elements. */
    fun links(text: String, texts: Map<Long, String>): Map<Long, String> {
        val out = linkedMapOf<Long, String>()
        fun walk(t: String) {
            for (f in find(t)) {
                val id = f.link?.first ?: continue
                val target = texts[id] ?: continue
                if (id !in out) { out[id] = target; walk(target) }
            }
        }
        walk(text)
        return out
    }

    fun hasLink(text: String) = find(text).any { it.type == Type.LINK }

    fun linkToken(id: Long, from: Int, german: Boolean) = token(Type.LINK, linkValue(id, from), german)
    fun linkValue(id: Long, from: Int) = if (from > 1) "$id,$from" else "$id"

    /** Lässt Verweise auf kopierte Elemente auf die Kopien zeigen. */
    fun relocate(text: String, ids: Map<Long, Long>) = replace(text) { f ->
        f.link?.let { (id, from) -> ids[id]?.let { withValue(text.substring(f.range), Field(f.type, f.value, 0..f.range.last - f.range.first), linkValue(it, from)) } }
    }

    /** Setzt nur Verweise ein; Datum und Zähler bleiben Felder, soweit der ganze Inhalt übernommen wird. */
    fun unlink(text: String, refs: Map<Long, String>): String = if (!hasLink(text)) text else replace(text) { f ->
        val (id, from) = f.link ?: return@replace null
        if (from == 1 && valid(f, refs)) unlink(refs.getValue(id), refs) else expand(text.substring(f.range), refs = refs)
    }

    /** Null, wenn das Ziel fehlt, im Kreis verweist oder ein ungültiges Feld enthält; [value] liefert den Inhalt der übrigen Felder. */
    private fun follow(f: Field, refs: Map<Long, String>, seen: Set<Long>, value: (Field) -> Any?): String? {
        val (id, from) = f.link ?: return null
        val target = refs[id]?.takeIf { id !in seen } ?: return null
        var ok = true
        val text = replace(target) { g ->
            if (g.type == Type.LINK) follow(g, refs, seen + id, value).also { if (it == null) ok = false }
            else { if (!valid(g)) ok = false; value(g) as? String }
        }
        return if (ok) text.drop(from - 1) else null
    }

    /** Text, wie er gedruckt wird; [step] zählt weitere Exemplare. Ungültige Felder bleiben stehen. */
    fun expand(text: String, now: ZonedDateTime = ZonedDateTime.now(), step: Int = 0, refs: Map<Long, String> = emptyMap()): String {
        fun value(f: Field) = if (f.type == Type.COUNTER) count(f.value, step) else format(f.value, now)
        return replace(text) { f -> if (f.type == Type.LINK) follow(f, refs, emptySet(), ::value) else value(f) }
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
