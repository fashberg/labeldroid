package de.ashberg.labeldroid

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class FontDef(val id: String, val name: String, val group: Int = R.string.fonts_own)

class Fonts(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "fonts").apply { mkdirs() }
    private val cache = ConcurrentHashMap<String, Typeface>()

    private val builtIn = listOf(
        FontDef("sans", "Roboto (Sans)", R.string.fonts_plain),
        FontDef("sans-condensed", "Roboto Condensed", R.string.fonts_plain),
        FontDef("serif", "Serif", R.string.fonts_plain),
        FontDef("monospace", "Monospace", R.string.fonts_plain),
        FontDef("lato", "Lato", R.string.fonts_plain),
        FontDef("montserrat", "Montserrat", R.string.fonts_plain),
        FontDef("poppins", "Poppins", R.string.fonts_plain),
        FontDef("raleway", "Raleway", R.string.fonts_plain),
        FontDef("josefinsans", "Josefin Sans", R.string.fonts_plain),
        FontDef("quicksand", "Quicksand", R.string.fonts_plain),
        FontDef("comfortaa", "Comfortaa", R.string.fonts_plain),
        FontDef("oswald", "Oswald", R.string.fonts_plain),
        FontDef("archivonarrow", "Archivo Narrow", R.string.fonts_plain),
        FontDef("barlowcondensed", "Barlow Condensed", R.string.fonts_plain),
        FontDef("bebasneue", "Bebas Neue", R.string.fonts_plain),
        FontDef("anton", "Anton", R.string.fonts_plain),
        FontDef("staatliches", "Staatliches", R.string.fonts_plain),
        FontDef("hack", "Hack", R.string.fonts_plain),
        FontDef("playfairdisplay", "Playfair Display", R.string.fonts_elegant),
        FontDef("librebaskerville", "Libre Baskerville", R.string.fonts_elegant),
        FontDef("zillaslab", "Zilla Slab", R.string.fonts_elegant),
        FontDef("cinzel", "Cinzel", R.string.fonts_elegant),
        FontDef("cinzeldecorative", "Cinzel Decorative", R.string.fonts_elegant),
        FontDef("abrilfatface", "Abril Fatface", R.string.fonts_elegant),
        FontDef("poiretone", "Poiret One", R.string.fonts_elegant),
        FontDef("limelight", "Limelight", R.string.fonts_elegant),
        FontDef("greatvibes", "Great Vibes", R.string.fonts_script),
        FontDef("allura", "Allura", R.string.fonts_script),
        FontDef("alexbrush", "Alex Brush", R.string.fonts_script),
        FontDef("parisienne", "Parisienne", R.string.fonts_script),
        FontDef("tangerine", "Tangerine", R.string.fonts_script),
        FontDef("petitformalscript", "Petit Formal Script", R.string.fonts_script),
        FontDef("dancingscript", "Dancing Script", R.string.fonts_script),
        FontDef("sacramento", "Sacramento", R.string.fonts_script),
        FontDef("satisfy", "Satisfy", R.string.fonts_script),
        FontDef("courgette", "Courgette", R.string.fonts_script),
        FontDef("kaushanscript", "Kaushan Script", R.string.fonts_script),
        FontDef("lobster", "Lobster", R.string.fonts_script),
        FontDef("grandhotel", "Grand Hotel", R.string.fonts_script),
        FontDef("niconne", "Niconne", R.string.fonts_script),
        FontDef("yesteryear", "Yesteryear", R.string.fonts_script),
        FontDef("pacifico", "Pacifico", R.string.fonts_script),
        FontDef("berkshireswash", "Berkshire Swash", R.string.fonts_script),
        FontDef("merienda", "Merienda", R.string.fonts_script),
        FontDef("caveat", "Caveat", R.string.fonts_hand),
        FontDef("amaticsc", "Amatic SC", R.string.fonts_hand),
        FontDef("patrickhand", "Patrick Hand", R.string.fonts_hand),
        FontDef("kalam", "Kalam", R.string.fonts_hand),
        FontDef("indieflower", "Indie Flower", R.string.fonts_hand),
        FontDef("schoolbell", "Schoolbell", R.string.fonts_hand),
        FontDef("permanentmarker", "Permanent Marker", R.string.fonts_hand),
        FontDef("mountainsofchristmas", "Mountains of Christmas", R.string.fonts_fun),
        FontDef("fredoka", "Fredoka", R.string.fonts_fun),
        FontDef("chewy", "Chewy", R.string.fonts_fun),
        FontDef("bangers", "Bangers", R.string.fonts_fun),
        FontDef("bubblegumsans", "Bubblegum Sans", R.string.fonts_fun),
        FontDef("sniglet", "Sniglet", R.string.fonts_fun),
        FontDef("righteous", "Righteous", R.string.fonts_fun),
        FontDef("monoton", "Monoton", R.string.fonts_fun),
        FontDef("specialelite", "Special Elite", R.string.fonts_retro),
        FontDef("courierprime", "Courier Prime", R.string.fonts_retro),
        FontDef("rye", "Rye", R.string.fonts_retro),
        FontDef("alfaslabone", "Alfa Slab One", R.string.fonts_retro),
        FontDef("uncialantiqua", "Uncial Antiqua", R.string.fonts_retro),
        FontDef("vt323", "VT323", R.string.fonts_retro),
        FontDef("pressstart2p", "Press Start 2P", R.string.fonts_retro),
    )
    private val system = setOf("sans", "sans-condensed", "serif", "monospace")
    private val withBold = setOf(
        "lato", "zillaslab", "poppins", "cinzeldecorative", "barlowcondensed", "tangerine", "amaticsc", "kalam",
        "mountainsofchristmas", "courierprime",
    )
    /** Variable Schriften: Ohne Angabe zeigen manche nur ihren dünnsten Schnitt. */
    private val variable = setOf(
        "montserrat", "oswald", "raleway", "playfairdisplay", "cinzel", "librebaskerville", "josefinsans", "quicksand",
        "comfortaa", "archivonarrow", "dancingscript", "merienda", "fredoka", "caveat", SYMBOL_FONT,
    )

    var all by mutableStateOf(load())
        private set

    private fun load() = builtIn + dir.listFiles().orEmpty().sortedBy { it.name.lowercase() }
        .map { FontDef("file:${it.name}", it.nameWithoutExtension) }

    fun name(id: String) = if (id == SYMBOL_FONT) ctx.getString(R.string.symbols) else all.find { it.id == id }?.name ?: ctx.getString(R.string.font_missing, id.removePrefix("file:"))

    /** Schrift und ob Fett künstlich erzeugt werden muss. */
    fun typeface(id: String, bold: Boolean): Pair<Typeface, Boolean> {
        val realBold = bold && (id in system || id in withBold || id in variable)
        val tf = cache.getOrPut("$id|$realBold") {
            runCatching {
                when {
                    id in system -> Typeface.create(
                        if (id == "sans") "sans-serif" else if (id == "sans-condensed") "sans-serif-condensed" else id,
                        if (realBold) Typeface.BOLD else Typeface.NORMAL,
                    )
                    id.startsWith("file:") -> Typeface.createFromFile(File(dir, id.removePrefix("file:")))
                    id in variable -> Typeface.Builder(ctx.assets, "fonts/$id.ttf")
                        .setFontVariationSettings("'wght' ${if (realBold) 700 else if (id == SYMBOL_FONT) 500 else 400}").build()!!
                    else -> Typeface.createFromAsset(ctx.assets, "fonts/$id${if (realBold) "_bold" else ""}.ttf")
                }
            }.getOrDefault(Typeface.DEFAULT)
        }
        return tf to (bold && !realBold)
    }

    /** Kopiert eine TTF/OTF-Datei in die App. Wirft bei ungültigen Dateien. */
    fun import(uri: Uri): FontDef {
        val raw = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Font.ttf"
        val tmp = File(ctx.cacheDir, "import.font")
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            return install(tmp, cleanName(raw))
        } finally {
            tmp.delete()
        }
    }

    /** Datei einer eigenen Schrift, sonst null. */
    fun file(id: String) = if (id.startsWith("file:")) File(dir, cleanName(id.removePrefix("file:"))).takeIf { it.isFile } else null

    /** Übernimmt eine mitgelieferte Schrift, ohne eine andere gleichen Namens zu überschreiben. */
    fun add(rawName: String, data: ByteArray): String {
        val name = cleanName(rawName)
        val f = File(name)
        val target = generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) name else "${f.nameWithoutExtension} $it.${f.extension}") }
            .first { !it.exists() || it.length() == data.size.toLong() && it.readBytes().contentEquals(data) }
        if (target.exists()) return "file:${target.name}"
        val tmp = File(ctx.cacheDir, "import.font")
        try {
            tmp.writeBytes(data)
            return install(tmp, target.name).id
        } finally {
            tmp.delete()
        }
    }

    private fun install(tmp: File, name: String): FontDef {
        requireNotNull(Typeface.Builder(tmp).build()) { "Keine gültige Schriftdatei" }
        tmp.copyTo(File(dir, name), overwrite = true)
        cache.keys.removeAll { it.startsWith("file:$name|") }
        all = load()
        return FontDef("file:$name", File(name).nameWithoutExtension)
    }

    companion object {
        fun cleanName(raw: String) = raw.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trimStart('.').take(100).ifEmpty { "Font.ttf" }
    }
}
