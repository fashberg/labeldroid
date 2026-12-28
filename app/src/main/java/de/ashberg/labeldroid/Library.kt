package de.ashberg.labeldroid

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Gespeicherte Etiketten und die letzten 50, jeweils eine JSON-Datei samt Maßen. */
class Library(ctx: Context) {
    class Entry(val name: String, val doc: Doc, val time: Long, val file: File)

    private val savedDir = File(ctx.filesDir, "templates").apply { mkdirs() } // Ordnername aus Version 1.0
    private val recentDir = File(ctx.filesDir, "recent").apply { mkdirs() }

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
        recent = read(recentDir).sortedByDescending { it.name }
    }

    fun exists(name: String) = cleanName(name)?.let { File(savedDir, "$it.json").exists() } == true

    fun save(name: String, doc: Doc) {
        File(savedDir, "$name.json").writeText(doc.toJson())
        refresh()
    }

    /** Neueste zuerst; gleiche Etiketten kommen nur einmal vor. */
    @Synchronized
    fun addRecent(doc: Doc) {
        val json = doc.toJson()
        runCatching {
            recentDir.listFiles().orEmpty().filter { it.readText() == json }.forEach { it.delete() }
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
