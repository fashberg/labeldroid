package de.ashberg.labeldroid

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.UUID

/** Aus einer anderen App gedruckte Seite, die auf den Zuschnitt wartet. Nur im Hauptthread benutzen. */
object Inbox {
    private const val CHANNEL = "print"
    private const val NOTE = 1
    val file = MutableStateFlow<File?>(null)
    private var job: PrintJob? = null

    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
    fun mayNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun put(ctx: Context, f: File, j: PrintJob) {
        job?.cancel(); file.value?.delete()
        job = j
        // Hält den Auftrag im System sichtbar, bis der Ausschnitt gewählt ist.
        j.block(ctx.getString(R.string.print_waiting))
        val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mayNotify(ctx)) {
            manager(ctx).createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.print_channel), NotificationManager.IMPORTANCE_HIGH))
            manager(ctx).notify(NOTE, android.app.Notification.Builder(ctx, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_crop)
                .setContentTitle(ctx.getString(R.string.app_name)).setContentText(ctx.getString(R.string.print_waiting)).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE)).build())
        }
        // Android erlaubt das nur, wenn die App gerade sichtbar war; sonst bleibt die Meldung.
        runCatching { ctx.startActivity(open) }
        file.value = f
    }

    fun drop(ctx: Context, j: PrintJob) {
        j.cancel()
        if (j.id != job?.id) return
        job = null; file.value?.delete(); file.value = null
        manager(ctx).cancel(NOTE)
    }

    /** Übernimmt die wartende Seite, auch wenn die App inzwischen beendet war. */
    fun take(ctx: Context): File? {
        val f = file.value ?: ctx.cacheDir.listFiles { x -> x.name.startsWith("print-") && x.name.endsWith(".pdf") }?.maxByOrNull { it.lastModified() }
        job?.let { if (it.start()) it.complete() }
        job = null; file.value = null
        if (f == null) return null
        manager(ctx).cancel(NOTE)
        // Umbenannt findet sie ein zweiter Aufruf nicht noch einmal; Reste dieses Namens räumt die App beim Start weg.
        return File(ctx.cacheDir, "import-${f.name}.tmp").takeIf { f.renameTo(it) }
    }
}

/** Bietet LabelDroid im Druckdialog anderer Apps als Drucker an. */
class LabelPrintService : PrintService() {
    private val main = Handler(Looper.getMainLooper())

    private fun printer(): PrinterInfo {
        val id = generatePrinterId("labeldroid")
        fun size(name: String, w: Int, h: Int) = PrintAttributes.MediaSize("label_${w}x$h", name, w, h)
        // Seiten kommen in Papiergröße an und werden dann zugeschnitten; wer schon ein Etikett druckt, wählt dessen Größe.
        val can = PrinterCapabilitiesInfo.Builder(id)
            .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true).addMediaSize(PrintAttributes.MediaSize.NA_LETTER, false)
            .addMediaSize(size("100 × 150 mm", 3937, 5906), false).addMediaSize(size("4 × 6″", 4000, 6000), false).addMediaSize(PrintAttributes.MediaSize.ISO_A6, false)
            .addResolution(PrintAttributes.Resolution("300", "300 dpi", 300, 300), true)
            .setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME, PrintAttributes.COLOR_MODE_MONOCHROME)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()
        return PrinterInfo.Builder(id, getString(R.string.app_name), PrinterInfo.STATUS_IDLE).setDescription(getString(R.string.cut_title)).setCapabilities(can).build()
    }

    override fun onCreatePrinterDiscoverySession() = object : PrinterDiscoverySession() {
        override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) = addPrinters(listOf(printer()))
        override fun onStopPrinterDiscovery() = Unit
        override fun onValidatePrinters(printerIds: MutableList<PrinterId>) = addPrinters(listOf(printer()))
        override fun onStartPrinterStateTracking(printerId: PrinterId) = addPrinters(listOf(printer()))
        override fun onStopPrinterStateTracking(printerId: PrinterId) = Unit
        override fun onDestroy() = Unit
    }

    override fun onPrintJobQueued(printJob: PrintJob) {
        val data = printJob.document.data
        if (data == null || !printJob.start()) { printJob.cancel(); return }
        Thread {
            // Erst die vollständige Datei bekommt den Namen, nach dem [Inbox.take] sucht.
            val f = File(cacheDir, "part-${UUID.randomUUID()}.pdf")
            val ok = runCatching { android.os.ParcelFileDescriptor.AutoCloseInputStream(data).use { i -> f.outputStream().use { i.copyTo(it) } } }.isSuccess
            main.post { val done = File(cacheDir, "print-${UUID.randomUUID()}.pdf"); if (ok && f.renameTo(done)) Inbox.put(this, done, printJob) else { f.delete(); printJob.fail(getString(R.string.cut_failed)) } }
        }.start()
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) = Inbox.drop(this, printJob)
}
