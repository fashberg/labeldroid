package de.ashberg.labeldroid

import org.json.JSONArray

/** Zeichen [from] bis vor [to]. */
data class Span(val from: Int, val to: Int)

/** Merkmale, die auch nur für einen Teil eines Textes gelten können. */
enum class Mark { BOLD, ITALIC, UNDERLINE, STRIKE, SUPER, SUB }

/** Ausgezeichnete Stellen in einem Text: sortiert, ohne Lücken der Länge null und ohne Berührung. */
object Marks {
    private fun of(flags: BooleanArray): List<Span> {
        val out = ArrayList<Span>()
        var i = 0
        while (i < flags.size) {
            if (!flags[i]) { i++; continue }
            val from = i
            while (i < flags.size && flags[i]) i++
            out += Span(from, i)
        }
        return out
    }

    fun flags(marks: List<Span>, length: Int) = BooleanArray(length).also { f ->
        for (m in marks) for (i in m.from.coerceAtLeast(0) until m.to.coerceAtMost(length)) f[i] = true
    }

    fun covers(marks: List<Span>, from: Int, to: Int) = from < to && marks.any { it.from <= from && it.to >= to }

    fun set(marks: List<Span>, from: Int, to: Int, length: Int, on: Boolean): List<Span> =
        of(flags(marks, length).also { f -> for (i in from until minOf(to, length)) f[i] = on })

    /** Hält die Markierungen beim Bearbeiten an ihren Buchstaben. Eingefügtes übernimmt den Zustand des Zeichens davor. */
    fun shift(marks: List<Span>, old: String, new: String): List<Span> {
        if (marks.isEmpty() || old == new) return marks
        // Beim Umbrechen wird nur ein Leerzeichen zum Zeilenwechsel, da bleibt alles an seinem Platz.
        if (old.length == new.length && old.indices.all { old[it] == new[it] || old[it].isWhitespace() && new[it].isWhitespace() }) return marks
        val a = flags(marks, old.length)
        // Ganz markierter Text bleibt es, auch wenn er komplett ersetzt wird.
        if (old.isNotEmpty() && a.all { it }) return of(BooleanArray(new.length) { true })
        var head = 0
        while (head < minOf(old.length, new.length) && old[head] == new[head]) head++
        var tail = 0
        while (tail < minOf(old.length, new.length) - head && old[old.length - 1 - tail] == new[new.length - 1 - tail]) tail++
        val replaced = old.length - head - tail
        val filler = if (replaced > 0) a[head] else head > 0 && a[head - 1]
        return of(BooleanArray(new.length) { i ->
            when {
                i < head -> a[i]
                i >= new.length - tail -> a[old.length - (new.length - i)]
                else -> filler
            }
        })
    }

    /** Überträgt Markierungen auf den Text mit eingesetzten Feldern; ein Feld gilt als markiert, wenn sein Anfang es ist. */
    fun expand(marks: List<Span>, text: String, value: (String) -> String): List<Span> {
        val fields = Fields.find(text)
        if (marks.isEmpty() || fields.isEmpty()) return marks
        val a = flags(marks, text.length)
        val out = ArrayList<Boolean>()
        var pos = 0
        for (f in fields) {
            for (i in pos until f.range.first) out += a[i]
            repeat(value(text.substring(f.range)).length) { out += a[f.range.first] }
            pos = f.range.last + 1
        }
        for (i in pos until text.length) out += a[i]
        return of(out.toBooleanArray())
    }

    fun toJson(marks: List<Span>) = JSONArray(marks.flatMap { listOf(it.from, it.to) })

    fun fromJson(a: JSONArray?, length: Int): List<Span> {
        if (a == null) return emptyList()
        return of(flags((0 until a.length() / 2).map { Span(a.optInt(2 * it), a.optInt(2 * it + 1)) }, length))
    }
}
