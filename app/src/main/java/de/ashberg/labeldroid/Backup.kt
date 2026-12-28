package de.ashberg.labeldroid

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.edit
import java.io.File

/**
 * Anwendungssicherung von Android (Google-Konto oder Umzug auf ein neues Gerät). Das System holt die Daten ab, die App
 * braucht dafür keinen Internetzugriff. Über der Obergrenze würde Android gar nichts sichern, deshalb gehen Einstellungen und
 * Etiketten vor, dann benutzte Bilder und Schriften, solange Platz ist.
 */
class Backup : BackupAgent() {
    override fun onBackup(old: ParcelFileDescriptor?, data: BackupDataOutput?, new: ParcelFileDescriptor?) = Unit
    override fun onRestore(data: BackupDataInput?, version: Int, new: ParcelFileDescriptor?) = Unit

    override fun onFullBackup(data: FullBackupDataOutput) {
        val quota = if (Build.VERSION.SDK_INT >= 28 && data.quota > 0) data.quota else QUOTA
        // Der Umzug auf ein neues Gerät läuft nicht über Google und ist von der Einstellung unabhängig.
        val transfer = Build.VERSION.SDK_INT >= 28 && data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER != 0
        if (!transfer && !enabled(this)) {
            // Eine leere Datei statt gar nichts: Nur so ersetzt Android die ältere Sicherung im Konto.
            val marker = File(filesDir, "backup_off")
            marker.writeText("")
            fullBackupFile(marker, data)
            marker.delete()
            status(this).delete()
            return
        }
        val (files, left) = select(this, quota)
        files.forEach { fullBackupFile(it, data) }
        status(this).writeText("${System.currentTimeMillis()} $left")
    }

    companion object {
        private const val QUOTA = 25_000_000L

        private fun prefs(ctx: Context) = ctx.getSharedPreferences("labeldroid", Context.MODE_PRIVATE)
        fun enabled(ctx: Context) = prefs(ctx).getBoolean("backup", true)
        fun enable(ctx: Context, on: Boolean) = prefs(ctx).edit { putBoolean("backup", on) }

        /** Dateien in der Reihenfolge ihrer Wichtigkeit und die Zahl derer, die nicht mehr hineinpassen. */
        fun select(ctx: Context, quota: Long): Pair<List<File>, Int> {
            fun list(name: String) = File(ctx.filesDir, name).listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }
            val docs = listOf(File(ctx.filesDir, "current.json")).filter { it.isFile } + list("templates") + list("own_templates") + list("recent")
            // Unbenutzte Bilder bleiben draußen; bei unlesbaren Etiketten lieber alle mitnehmen.
            val used = runCatching { docs.flatMap { docFromJson(it.readText()).elements }.map { it.image }.toSet() }.getOrNull()
            val prefs = File(ctx.dataDir, "shared_prefs/labeldroid.xml")
            val all = listOf(prefs).filter { it.isFile } + docs + list("images").filter { used == null || it.name in used } + list("fonts")
            var room = quota * 95 / 100
            val (fit, rest) = all.partition { f -> (f.length() + 2048).let { size -> (size <= room).also { if (it) room -= size } } }
            return fit to rest.size
        }

        private fun status(ctx: Context) = File(ctx.noBackupFilesDir, "backup.txt")

        /** Zeitpunkt der letzten Abholung und Zahl der ausgelassenen Dateien. */
        fun last(ctx: Context): Pair<Long, Int>? = runCatching { status(ctx).readText().split(" ").let { it[0].toLong() to it[1].toInt() } }.getOrNull()
    }
}
