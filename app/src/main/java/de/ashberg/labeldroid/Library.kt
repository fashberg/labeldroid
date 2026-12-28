package de.ashberg.labeldroid

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Gespeicherte Etiketten, eigene Vorlagen und die letzten 50, jeweils eine JSON-Datei samt Maßen. */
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

    private fun read(dir: File) = dir.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { f ->
        runCatching { Entry(f.nameWithoutExtension, docFromJson(f.readText()), f.lastModified(), f) }.getOrNull()
    }

    @Synchronized
    fun refresh() {
        saved = read(savedDir).sortedBy { it.name.lowercase() }
        own = read(ownDir).sortedBy { it.name.lowercase() }
        recent = read(recentDir).sortedByDescending { it.name }
    }

    private fun file(name: String, template: Boolean) = File(if (template) ownDir else savedDir, "$name.json")

    fun exists(name: String, template: Boolean = false) = cleanName(name)?.let { file(it, template).exists() } == true

    fun save(name: String, doc: Doc, template: Boolean = false) {
        file(name, template).writeText(doc.toJson())
        refresh()
    }

    /**
     * Nimmt ein importiertes Etikett auf, ohne Vorhandenes zu überschreiben. Liefert den Namen oder null, wenn genau dieses
     * Etikett schon da ist.
     */
    @Synchronized
    fun add(l: Exchange.Label): String? {
        val list = if (l.recent) recent else if (l.template) own else saved
        val copy = Regex(Regex.escape(l.name) + "( \\d+)?")
        if (list.any { it.doc == l.doc && (l.recent || copy.matches(it.name)) }) return null
        if (!l.recent) return freeName(l.name, l.template).also { save(it, l.doc, l.template) }
        var time = l.name.toLongOrNull()?.takeIf { it in 1..System.currentTimeMillis() } ?: System.currentTimeMillis()
        fun file() = File(recentDir, "%015d.json".format(time))
        while (file().exists()) time++
        file().apply { writeText(l.doc.toJson()); setLastModified(time) }
        recentDir.listFiles().orEmpty().sortedByDescending { it.name }.drop(MAX_RECENT).forEach { it.delete() }
        refresh()
        return l.name
    }

    /** Freier Name für Importiertes: „Name“, „Name 2“ … */
    fun freeName(name: String, template: Boolean) =
        if (!exists(name, template)) name else generateSequence(2) { it + 1 }.map { "$name $it" }.first { !exists(it, template) }

    /** Ändert ein gespeichertes Etikett, sofern es noch existiert. */
    fun update(name: String, change: (Doc) -> Doc) {
        val f = file(name, false)
        runCatching {
            val old = docFromJson(f.readText())
            val new = change(old)
            if (new != old) f.writeText(new.toJson())
        }
        refresh()
    }

    /** Neueste zuerst; gleiche Etiketten kommen nur einmal vor. [replaces] ist derselbe Eintrag mit altem Zählerstand. */
    @Synchronized
    fun addRecent(doc: Doc, replaces: Doc? = null) {
        val json = doc.toJson()
        val old = replaces?.toJson()
        runCatching {
            recentDir.listFiles().orEmpty().filter { f -> f.readText().let { it == json || it == old } }.forEach { it.delete() }
            File(recentDir, "%015d.json".format(System.currentTimeMillis())).writeText(json)
            recentDir.listFiles().orEmpty().sortedByDescending { it.name }.drop(MAX_RECENT).forEach { it.delete() }
        }
        refresh()
    }

    fun delete(e: Entry) { e.file.delete(); refresh() }

    companion object {
        const val MAX_RECENT = 50
        fun cleanName(name: String) = name.trim().replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(80).ifEmpty { null }
    }
}
