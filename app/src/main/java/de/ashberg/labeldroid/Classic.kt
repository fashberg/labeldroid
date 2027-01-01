package de.ashberg.labeldroid

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Klassisches Bluetooth mit seriellem Kanal (SPP). Die Bytes sind dieselben wie bei Bluetooth LE. Der Kanal bremst den Absender
 * selbst, wenn der Drucker nicht nachkommt. [closer] beendet die Verbindung und bricht wartende Aufrufe ab.
 */
class Classic(private val input: InputStream, private val output: OutputStream, private val closer: Closeable) {
    @Volatile private var closed = false
    val open get() = !closed

    /** Liest im Hintergrund. [lost] folgt, wenn die Gegenseite die Verbindung beendet, nicht nach [close]. */
    fun listen(receive: (ByteArray) -> Unit, lost: () -> Unit) = thread(name = "LabelDroid SPP", isDaemon = true) {
        val buffer = ByteArray(1024)
        try {
            while (true) { val n = input.read(buffer); if (n < 0) break; if (n > 0) receive(buffer.copyOf(n)) }
        } catch (_: IOException) { /* Verbindung zu Ende */ }
        if (!closed) { close(); lost() }
    }

    suspend fun write(bytes: ByteArray) = blocking(WRITE, ::close) { output.write(bytes); output.flush() }

    fun close() { closed = true; runCatching { closer.close() } }

    companion object {
        /** Größtes Stück auf einmal. */
        const val PACKET = 990
        /** So lange darf der Drucker die Annahme verweigern, etwa während er druckt. */
        private const val WRITE = 20_000L
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

        /** Führt [work] in einem eigenen Thread aus. Blockierende Aufrufe lassen sich nur durch [stop] abbrechen. */
        suspend fun blocking(ms: Long, stop: () -> Unit, work: () -> Unit) = try {
            withTimeout(ms) {
                suspendCancellableCoroutine { c: CancellableContinuation<Unit> ->
                    c.invokeOnCancellation { stop() }
                    thread(isDaemon = true) { try { work(); c.resume(Unit) } catch (e: Exception) { c.resumeWithException(e) } }
                }
            }
        } catch (e: TimeoutCancellationException) { throw IOException(e) }

        /** [secure] verlangt eine Kopplung, sonst fragt Android nur, wenn der Drucker darauf besteht. */
        @SuppressLint("MissingPermission")
        suspend fun connect(device: BluetoothDevice, secure: Boolean, ms: Long): Classic {
            val s: BluetoothSocket = if (secure) device.createRfcommSocketToServiceRecord(SPP) else device.createInsecureRfcommSocketToServiceRecord(SPP)
            val close = { runCatching { s.close() }; Unit }
            try { blocking(ms, close) { s.connect() } } catch (e: Throwable) { close(); throw e }
            return Classic(s.inputStream, s.outputStream, s)
        }
    }
}
