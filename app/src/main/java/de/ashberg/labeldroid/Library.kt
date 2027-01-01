package de.ashberg.labeldroid

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Gespeicherte Etiketten, eigene Vorlagen und die letzten [MAX_RECENT], jeweils eine JSON-Datei samt Maßen. */
class Library(ctx: Context) {
    class Entry(val name: String, val doc: Doc, val time: Long, val file: File)

    private val savedDir = File(ctx.filesDir, "templates").apply { mkdirs() } // Ordnername aus Version 1.0
    private val recentDir = File(ctx.filesDir, "recent").apply { mkdirs() }

    private val ownDir = File(ctx.filesDir, "own_templates").apply { mkdirs() }

    var own by mutableStateOf(emptyList<Entry>())
        private set
    var saved by mutableStateOf(emptyList<Entry>())
        private set
    var recent by mutableStateOf(emptyList<Entry>())
        private set

    private fun entry(f: File) = runCatching { Entry(f.nameWithoutExtension, docFromJson(f.readText()), f.lastModified(), f) }.getOrNull()

    private fun read(dir: File) = dir.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull(::entry)

    private var loaded = false

    /** Liest alles neu ein, beim ersten Mal auch bis zu [MAX_RECENT] letzte Etiketten: nicht im Vordergrund aufrufen. */
    @Synchronized
    fun refresh() {
        refreshNamed()
        // Diese Dateien ändern sich nie, nur neue müssen gelesen werden.
        val known = recent.associateBy { it.file.name }
        recent = recentDir.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { f -> known[f.name] ?: entry(f) }.sortedByDescending { it.name }
        loaded = true
    }

    private fun refreshNamed() {
        saved = read(savedDir).sortedBy { it.name.lowercase() }
        own = read(ownDir).sortedBy { it.name.lowercase() }
    }

    private fun file(name: String, template: Boolean) = File(if (template) ownDir else savedDir, "$name.json")

    fun exists(name: String, template: Boolean = false) = cleanName(name)?.let { file(it, template).exists() } == true

    @Synchronized
    fun save(name: String, doc: Doc, template: Boolean = false) {
        file(name, template).writeText(doc.toJson())
        refreshNamed()
    }

    /**
     * Nimmt ein importiertes Etikett auf, ohne Vorhandenes zu überschreiben. Liefert den Namen oder null, wenn genau dieses
     * Etikett schon da ist.
     */
    @Synchronized
    fun add(l: Exchange.Label): String? {
        if (!loaded) refresh()
        val list = if (l.recent) recent else if (l.template) own else saved
        val copy = Regex(Regex.escape(l.name) + "( \\d+)?")
        if (list.any { it.doc == l.doc && (l.recent || copy.matches(it.name)) }) return null
        if (!l.recent) return freeName(l.name, l.template).also { save(it, l.doc, l.template) }
        putRecent(l.doc.toJson(), l.name.toLongOrNull()?.takeIf { it in 1..System.currentTimeMillis() } ?: System.currentTimeMillis())
        return l.name
    }

    /** Legt ein letztes Etikett ab, ohne die übrigen neu zu lesen, und löscht, was über [MAX_RECENT] hinausgeht. */
    private fun putRecent(json: String, from: Long) {
        var time = from
        fun file() = File(recentDir, "%015d.json".format(time))
        while (file().exists()) time++
        val f = file().apply { writeText(json); setLastModified(time) }
        val all = (recent + listOfNotNull(entry(f))).sortedByDescending { it.name }
        all.drop(MAX_RECENT).forEach { it.file.delete() }
        recent = all.take(MAX_RECENT)
    }

    /** Freier Name für Importiertes: „Name“, „Name 2“ … */
    fun freeName(name: String, template: Boolean) =
        if (!exists(name, template)) name else generateSequence(2) { it + 1 }.map { "$name $it" }.first { !exists(it, template) }

    /** Ändert ein gespeichertes Etikett, sofern es noch existiert. */
    @Synchronized
    fun update(name: String, change: (Doc) -> Doc) {
        val f = file(name, false)
        runCatching {
            val old = docFromJson(f.readText())
            val new = change(old)
            if (new != old) f.writeText(new.toJson())
        }
        refreshNamed()
    }

    /** Neueste zuerst; gleiche Etiketten kommen nur einmal vor. [replaces] ist derselbe Eintrag mit altem Zählerstand. */
    @Synchronized
    fun addRecent(doc: Doc, replaces: Doc? = null) {
        runCatching {
            if (!loaded) refresh()
            val json = doc.toJson()
            // So verglichen, wie sie gespeichert sind.
            val same = listOfNotNull(json, replaces?.toJson()).map(::docFromJson)
            val (gone, rest) = recent.partition { it.doc in same }
            gone.forEach { it.file.delete() }
            recent = rest
            putRecent(json, System.currentTimeMillis())
        }
    }

    @Synchronized
    fun delete(e: Entry) {
        e.file.delete()
        recent = recent.filter { it.file != e.file }
        refreshNamed()
    }

    companion object {
        const val MAX_RECENT = 1000
        /** Anfang eines Textes als Namensteil: erste Zeile, ohne Sonderzeichen, möglichst an einer Wortgrenze gekürzt. */
        private fun start(text: String, max: Int = 30): String {
            val t = text.lineSequence().map { it.replace(Regex("[^\\p{L}\\p{N} _-]+"), " ").replace(Regex("\\s+"), " ").trim(' ', '-', '_') }.firstOrNull { it.isNotEmpty() }.orEmpty()
            if (t.length <= max) return t
            return t.take(max + 1).let { c -> c.lastIndexOf(' ').takeIf { it >= max / 2 }?.let { c.take(it) } ?: c.take(max) }.trim(' ', '-', '_')
        }

        /**
         * Namensvorschlag: Name der Vorlage und Anfang des ersten eigenen Textes aus [texts], ohne beides [fallback]. Ist er
         * vergeben, kommt [date] dazu, danach eine Nummer.
         */
        fun suggest(template: String?, texts: List<String>, fallback: String, date: String, taken: (String) -> Boolean): String {
            val base = listOf(start(template.orEmpty(), 40), texts.firstNotNullOfOrNull { t -> start(t).ifEmpty { null } }.orEmpty())
                .filter { it.isNotEmpty() }.distinct().joinToString(" ").ifEmpty { fallback }
            return (sequenceOf(base, "$base $date") + generateSequence(2) { it + 1 }.map { "$base $date $it" }).first { !taken(it) }
        }

        fun cleanName(name: String) = name.trim().replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(80).ifEmpty { null }
    }
}
