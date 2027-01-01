package de.ashberg.labeldroid

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/** Einstellbare Druckstärke: Stufen und die übliche. */
data class Darkness(val range: IntRange, val normal: Int) { fun of(wanted: Int?) = (wanted ?: normal).coerceIn(range) }

/** [classic]: nur über klassisches Bluetooth gesehen, nicht über Bluetooth LE. */
data class Found(val address: String, val name: String, val rssi: Int, val classic: Boolean = false) {
    companion object {
        /** Nimmt [f] in die Trefferliste auf. Meldet sich ein Drucker auf beiden Wegen, gilt Bluetooth LE. */
        fun merge(list: List<Found>, f: Found): List<Found> {
            fun same(o: Found) = o.address == f.address || o.classic != f.classic && o.name == f.name
            if (f.classic && list.any { same(it) && !it.classic }) return list
            return (list.filterNot(::same) + f).sortedBy { it.name }
        }
        /** Modelle mit gleichem Protokoll: D30, D30S, D35, Q30, Q30S. */
        private val MODELS = Regex("^(Phomemo[ _-]?)?(D30|D35|Q30)S?([ _-].*)?$", RegexOption.IGNORE_CASE)
        /** NIIMBOT hängt die Seriennummer an den Modellnamen, etwa „D110_M-G123456789“. */
        private val NIIMBOT = Regex("^D(11|110|101)([ _-]?(S|H|M|PRO))?([ _-].*)?$", RegexOption.IGNORE_CASE)
        fun isNiimbot(name: String) = NIIMBOT.matches(name.trim()) || B_SERIES.matches(name.trim())
        private val NELKO = Regex("^(Nelko[ _-]?)?P2[12]([ _-].*)?$", RegexOption.IGNORE_CASE)
        fun isNelko(name: String) = NELKO.matches(name.trim())
        /** Drucker mit 48 mm breitem Kopf; die Pro-Modelle mit 300 dpi gehören nicht dazu. */
        private val M_SERIES = Regex("^(Phomemo[ _-]?)?M1[12]0([ _-].*)?$", RegexOption.IGNORE_CASE)
        /** Der M220 mit 72-mm-Kopf meldet sich oft nur mit seiner Seriennummer. */
        private val BROAD = Regex("^((Phomemo[ _-]?)?M220L?([ _-].*)?|Q(054|155|198)[A-Z0-9]{6,})$", RegexOption.IGNORE_CASE)
        private val B_SERIES = Regex("^B(1|21)(?![ _-]?PRO)([ _-]?(SE|S|C2B|L2B))?([ _-].*)?$", RegexOption.IGNORE_CASE)
        /** Versanddrucker, die Text-Kommandos (TSPL) verstehen. Der D450BT meldet sich mit seiner Seriennummer, etwa „Q356E…“. */
        private val TSPL = Regex("^(((Phomemo|ETIKEZ|Omezizy)[ _-]?)?(PM[ _-]?241|D450|D520|PL[ _-]?50E)([ _-]?BT)?([ _-].*)?|Q356[A-Z0-9]{5,})$", RegexOption.IGNORE_CASE)
        private val M421 = Regex("^(Phomemo[ _-]?)?M-?421([ _-].*)?$", RegexOption.IGNORE_CASE)
        /** Auch DP230S, DP27P und DP300: dieselbe Reihe, manche mit 300 dpi. */
        private val DETONGER = Regex("^(Detonger[ _-]?)?(P[12]|DP(2[37]|30)\\d?[A-Z]{0,2})([ _-].*)?$", RegexOption.IGNORE_CASE)
        private val SERIAL_NAME = Regex("^Q\\d{3}[A-Z0-9]{5,}$", RegexOption.IGNORE_CASE)
        /** NIIMBOT-Modelle mit fünf Stufen der Druckstärke, die übrigen haben drei. */
        private val FIVE_STEPS = Regex("^(B.*|D11[ _]?(H|PRO)([ _-].*)?|D110[ _]?M([ _-].*)?)$", RegexOption.IGNORE_CASE)
        fun isCompatible(name: String) = MODELS.matches(name.trim()) || M_SERIES.matches(name.trim()) || BROAD.matches(name.trim()) || TSPL.matches(name.trim()) || M421.matches(name.trim()) || isNiimbot(name) || isNelko(name) || DETONGER.matches(name.trim())
    }

    /** Phomemo M220: breiterer Kopf, die Rolle liegt rechts an statt in der Mitte. */
    val broad get() = BROAD.matches(name.trim())
    val tspl get() = TSPL.matches(name.trim())
    private val m421 get() = M421.matches(name.trim())
    /** Versanddrucker mit 102 mm breitem Kopf. Sie sagen selbst, wie viele Pakete sie annehmen. */
    val ship get() = tspl || m421
    /** Druckt auch über klassisches Bluetooth: Den PM-241-BT und den P1 gibt es (auch) ohne Bluetooth LE. */
    val viaClassic get() = detonger || ship
    /** Kann Pakete einzeln freigeben ([Flow]). Beim M110 am Gerät gesehen; ohne das druckt er nicht. Ältere ohne Freigaben laufen mit Bestätigung. */
    val paced get() = mSeries
    /** M110, M120, M220: Manche Geräte drucken nur auf Originalrollen mit Chip und brechen sonst sofort ab. */
    val rollLock get() = M_SERIES.matches(name.trim()) || broad
    private val mSeries get() = M_SERIES.matches(name.trim()) || broad || ship
    /** Punkte je Zeile, die der Drucker erwartet: TSPL in Etikettbreite, der M421 mehr, als er bedruckt. */
    fun row(tapeMm: Int) = if (niimbot) Niimbot.columns(tapeMm) else if (tspl) minOf(tapeMm * DOTS_PER_MM, SHIP_DOTS) else if (m421) 864 else head
    /** So weit liegt die Mitte des Etiketts hinter der Mitte der Zeile; null = es liegt rechts an. */
    val shift get() = if (broad) null else if (m421) 16 else 0
    /** Zeilen, die in einen Druckauftrag passen; mehr zerlegt der M220 in Stücke mit Lücken. */
    val maxRows get() = if (broad) 1200 else Int.MAX_VALUE
    /** Detonger P1, P2, DP23, DP30. Auflösung und Kopfbreite sagt der Drucker selbst, siehe [Printer.head]. */
    val detonger get() = DETONGER.matches(name.trim())
    /** Der DP30 hat einen 72-mm-Kopf, das Etikett liegt mittig. */
    val dp30 get() = detonger && name.contains("DP30", ignoreCase = true)
    val wide get() = mSeries || detonger || B_SERIES.matches(name.trim())
    /** Punkte des Druckkopfs. */
    val head get() = if (ship) SHIP_DOTS else if (broad || dp30) BROAD_DOTS else if (wide) WIDE_DOTS else HEAD_DOTS
    /** Etikettbreiten, die hineinpassen. */
    val tapes get() = if (ship) Layout.SHIP else if (broad || dp30) Layout.BROAD else if (wide) Layout.WIDE else Layout.NARROW
    /** Ob der Drucker hier Endlosband bedruckt. */
    val endless get() = !niimbot
    val niimbot get() = isNiimbot(name)
    val nelko get() = isNelko(name)
    /** Der P21 schiebt auf Endlosband nach jedem Druck leeres Band nach, mit keinem Kommando abzustellen; der P22 soll es nicht tun. */
    val blankFeed get() = nelko && !name.contains("P22", ignoreCase = true)
    /** Manche Phomemo melden sich unter ihrer Seriennummer, etwa „Q356E…“. */
    val serial get() = name.trim().takeIf { SERIAL_NAME.matches(it) }
    /** Druckstärke, soweit am Namen erkennbar; null = kein Kommando dafür bekannt (D30). Genauer weiß es [Niimbot.Model]. */
    val darkness get() = if (nelko) Nelko.DARKNESS else if (detonger) Detonger.DARKNESS else if (mSeries) PrintEncoder.DARKNESS else if (niimbot) (if (FIVE_STEPS.matches(name.trim())) 3 else 2).let { Darkness(1..2 * it - 1, it) } else null
    /** Phomemo D30 und Verwandte, ohne die M-Serie. */
    val phomemo get() = !niimbot && !nelko && !mSeries && !detonger
}

/** Bluetooth LE, für manche Drucker auch klassisch ([Classic]). Aufrufer müssen die Berechtigungen vorher eingeholt haben. */
@SuppressLint("MissingPermission")
class Printer(private val ctx: Context) {
    /** Diagnose per USB: `adb shell setprop log.tag.LabelDroid DEBUG` schreibt den Verkehr mit dem Drucker ins Log, sonst bleibt es still. */
    private inline fun trace(text: () -> String) { if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, text()) }
    private fun hex(b: ByteArray) = b.take(24).joinToString(" ") { "%02x".format(it) } + if (b.size > 24) " … (${b.size})" else ""

    private val adapter get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    val available get() = adapter != null
    val enabled get() = adapter?.isEnabled == true

    fun scan() = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(IOException(ctx.getString(R.string.bt_off))); return@callbackFlow
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val name = r.scanRecord?.deviceName ?: r.device.name ?: return
                // Der D30 wirbt mit dem Dienst af30, daran ist er auch unter anderem Namen erkennbar.
                val service = r.scanRecord?.serviceUuids.orEmpty().any { it.uuid == ADVERTISED }
                if (service || Found.isCompatible(name)) trySend(Found(r.device.address, name, r.rssi))
            }
            override fun onScanFailed(code: Int) { close(IOException(ctx.getString(R.string.scan_failed, code))) }
        }
        // Klassisches Bluetooth: erst die gekoppelten, denn die melden sich bei der Suche nicht immer.
        fun classic(d: BluetoothDevice, name: String?, rssi: Int) {
            if (d.type == BluetoothDevice.DEVICE_TYPE_LE) return
            val f = Found(d.address, name ?: d.name ?: return, rssi, classic = true)
            if (f.viaClassic) trySend(f)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val d = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
                classic(d, i.getStringExtra(BluetoothDevice.EXTRA_NAME), i.getShortExtra(BluetoothDevice.EXTRA_RSSI, 0).toInt())
            }
        }
        // Der Bluetooth-Dienst ist eine eigene App, deshalb „exported“; die Meldungen darf nur das System senden.
        ContextCompat.registerReceiver(ctx, receiver, IntentFilter().apply { addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothDevice.ACTION_NAME_CHANGED) }, ContextCompat.RECEIVER_EXPORTED)
        runCatching { adapter?.bondedDevices?.forEach { classic(it, null, 0) }; adapter?.startDiscovery() }
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        awaitClose {
            runCatching { scanner.stopScan(cb) }
            runCatching { adapter?.cancelDiscovery() }
            ctx.unregisterReceiver(receiver)
        }
    }

    enum class State { DISCONNECTED, CONNECTING, CONNECTED }

    /** Was der Drucker über sich meldet; null = (noch) unbekannt. */
    data class Info(val battery: Int? = null, val paper: Boolean? = null, val firmware: String? = null, val serial: String? = null,
        /** Ob der Drucker Statusmeldungen schickt; der D30 tut das nur, wenn er gekoppelt ist. */
        val status: Boolean = false,
        /** Eingelegte Rolle, bei NIIMBOT und Nelko. */
        val roll: Niimbot.Roll? = null, val niimbot: Niimbot.Details? = null,
        /** Erst nach [settings] bekannt. */
        val settings: Niimbot.Settings? = null, val nelko: Nelko.Config? = null,
        /** Hardware-Version, bei NIIMBOT und Nelko. */
        val hardware: String? = null, val charging: Boolean? = null)

    val state = MutableStateFlow(State.DISCONNECTED)
    val info = MutableStateFlow(Info())

    /** Der Weg zum Drucker: Bluetooth LE oder klassisch. */
    private interface Wire { suspend fun write(bytes: ByteArray, response: Boolean); fun close() }
    private inner class Gatt(private val gatt: BluetoothGatt, private val link: Link, private val ch: BluetoothGattCharacteristic) : Wire {
        override suspend fun write(bytes: ByteArray, response: Boolean) = write(gatt, link, ch, bytes, response)
        override fun close() { gatt.disconnect(); gatt.close() }
    }
    private inner class Serial(private val line: Classic) : Wire {
        override suspend fun write(bytes: ByteArray, response: Boolean) {
            trace { "> spp: ${hex(bytes)}" }
            try { line.write(bytes) } catch (_: IOException) { throw IOException(ctx.getString(R.string.send_failed, -1)) }
        }
        override fun close() = line.close()
    }

    private class Session(
        val address: String, val wire: Wire, val link: Link, val chunk: Int, val status: Boolean,
        /** Gesetzt, wenn der Drucker das NIIMBOT-Protokoll spricht. */
        val niimbot: Niimbot? = null, val nelko: Nelko? = null, val detonger: Detonger? = null,
    )

    @Volatile private var live: Session? = null
    private val mutex = Mutex()

    private sealed interface Event {
        data class State(val status: Int, val state: Int) : Event
        data class Services(val status: Int) : Event
        data class Mtu(val mtu: Int, val status: Int) : Event
        data class Written(val status: Int) : Event
        data class Descriptor(val status: Int) : Event
    }

    /** Meldungen des Druckers auf ff03: 1a 04 Akku, 1a 06 Papier, 1a 0f 0c fertig, 1a 0b b8 abgebrochen. */
    private inner class Link : BluetoothGattCallback() {
        val events = Channel<Event>(Channel.UNLIMITED)
        val done = Channel<Boolean>(Channel.UNLIMITED)
        @Volatile var niimbot: Niimbot? = null
        @Volatile var nelko: Nelko? = null
        @Volatile var detonger: Detonger? = null
        /** Nur bei Versanddruckern und Detonger. */
        @Volatile var flow: Flow? = null

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            trace { "state $state status $status" }
            events.trySend(Event.State(status, state))
            if (state == BluetoothProfile.STATE_DISCONNECTED && live?.link === this) drop()
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { events.trySend(Event.Services(status)) }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { events.trySend(Event.Mtu(mtu, status)) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            events.trySend(Event.Written(status))
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            events.trySend(Event.Descriptor(status))
        }
        @Deprecated("Bis Android 12")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) { status(c, c.value ?: return) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = status(c, value)

        private fun status(c: BluetoothGattCharacteristic, v: ByteArray) = receive(c.uuid, v)

        /** [from] ist der Kanal, null bei klassischem Bluetooth: Dort kommt alles auf einem. */
        fun receive(from: UUID?, v: ByteArray) {
            trace { "< ${from?.toString()?.substring(4, 8) ?: "spp"}: ${hex(v)}" }
            niimbot?.let { return it.receive(v) }
            nelko?.let { if (from == ANSWER) it.receive(v); return }
            detonger?.let { if (from == NOTIFY) flow?.receive(v) else it.receive(v); return }
            flow?.let { f ->
                if (from != null && f.receive(v)) return
                // Der M421 meldet jedes fertige Etikett mit 1a 0f, die übrigen mit Text.
                if (v.size >= 2 && v[0].toInt() == 0x1a && v[1].toInt() == 0x0f || f.finished(v)) { done.trySend(true); return }
                f.answer(VERSION)?.let { a -> info.update { it.copy(firmware = a.removePrefix("V")) } }
                f.answer(SERIAL)?.let { a -> info.update { it.copy(serial = a) } }
            }
            if (v.size < 3 || v[0].toInt() != 0x1a) return
            val b = v[2].toInt() and 0xFF
            when (v[1].toInt()) {
                0x04 -> {
                    val percent = when (b) { 0xa4 -> 0; 0xa3 -> 3; 0xa2 -> 5; 0xa1 -> 10; else -> b.takeIf { it <= 100 } }
                    info.update { it.copy(battery = percent) }
                }
                0x06 -> info.update { it.copy(paper = b != 0x88) }
                0x07 -> info.update { it.copy(firmware = v.drop(2).joinToString(".") { x -> (x.toInt() and 0xFF).toString() }) }
                0x08 -> info.update { it.copy(serial = String(v, 2, v.size - 2, Charsets.US_ASCII).filter { c -> c in '!'..'~' }) }
                0x0b -> if (b == 0xb8) done.trySend(false)
                0x0f -> if (b == 0x0c) done.trySend(true)
            }
        }

        /** Wartet auf das nächste Ereignis vom Typ T; ein Verbindungsabbruch wird zum Fehler. */
        suspend inline fun <reified T : Event> await(ms: Long, step: Int): T = try {
            withTimeout(ms) {
                while (true) {
                    val e = events.receive()
                    if (e is T) return@withTimeout e
                    if (e is Event.State && e.state == BluetoothProfile.STATE_DISCONNECTED)
                        throw IOException(ctx.getString(R.string.conn_lost, e.status))
                }
                @Suppress("UNREACHABLE_CODE") error("")
            }
        } catch (_: TimeoutCancellationException) {
            throw IOException(ctx.getString(R.string.timed_out, ctx.getString(step)))
        }
    }

    private class NoStatus : IOException()

    /** Verbindet und bleibt verbunden, bis [disconnect] gerufen wird oder der Drucker ausgeht. */
    suspend fun connect(d: Found, attempts: Int = 3, pair: Boolean = false) = mutex.withLock {
        if (pair || live?.address != d.address) open(d, attempts, pair)
        Unit
    }

    /** Adresse des verbundenen Druckers. */
    val address get() = live?.address

    fun disconnect() = drop()

    private fun drop() {
        val s = live
        live = null
        s?.wire?.close()
        state.value = State.DISCONNECTED
        info.value = Info()
    }

    /**
     * Das Abonnieren der Statusmeldungen löst bei ungekoppeltem Drucker die Kopplungsanfrage von Android aus.
     * Drucken geht auch ohne, deshalb nur bei bestehender Kopplung oder auf Wunsch ([pair]).
     */
    private suspend fun open(d: Found, attempts: Int, pair: Boolean = false): Session {
        disconnect()
        state.value = State.CONNECTING
        try {
            val device = (adapter ?: throw IOException(ctx.getString(R.string.no_bt))).getRemoteDevice(d.address)
            if (d.classic) return openClassic(device, attempts, d)
            if (d.niimbot) return openNiimbot(device, attempts)
            if (d.nelko) return openNelko(device, attempts)
            if (d.detonger) return openDetonger(device, attempts, d)
            val s = try {
                val bonded = device.bondState == BluetoothDevice.BOND_BONDED
                // Beim ersten Mal fragt Android nach der Kopplung, das braucht Zeit zum Antworten.
                session(device, pair || d.paced || bonded, attempts, if (pair || d.paced && !bonded) 30_000 else 4000, d)
            } catch (_: NoStatus) {
                // Nach einer hängenden Anmeldung ist die Verbindung blockiert, daher neu und ohne Status.
                delay(500)
                session(device, false, attempts, 0, d)
            }
            live = s
            // TSPL kennt die Abfragen der übrigen Phomemo nicht; Kopplung brächte dort nichts.
            info.value = Info(status = s.status || d.tspl)
            state.value = State.CONNECTED
            if (s.status) for (q in listOf(0x08, 0x11, 0x07, 0x09)) query(s, q)
            if (d.tspl && s.link.flow?.active == true) {
                // Eine Frage auf einmal; wer sie nicht kennt, schweigt.
                put(s, "$VERSION\r\n".toByteArray())
                withTimeoutOrNull(1000) { info.first { it.firmware != null } }
                put(s, "$SERIAL\r\n".toByteArray())
            }
            return s
        } catch (e: Throwable) {
            disconnect()
            throw e
        }
    }

    private suspend fun openNiimbot(device: BluetoothDevice, attempts: Int): Session = try {
        val s = niimbotSession(device, attempts)
        val i = s.niimbot!!.details!!
        live = s
        info.value = Info(battery = i.battery, firmware = i.firmware?.toString(), serial = i.serial, status = true, niimbot = i, hardware = i.hardware?.toString())
        state.value = State.CONNECTED
        val roll = s.niimbot.roll()
        info.update { it.copy(roll = roll) }
        s
    } catch (e: Niimbot.Failure) {
        throw translate(e)
    }

    /** Hier läuft alles über eine Characteristic, die schreiben und melden kann; ohne Meldungen geht nichts. */
    private suspend fun niimbotSession(device: BluetoothDevice, attempts: Int): Session {
        val link = Link()
        val gatt = connect(device, link, attempts)
        try {
            val mtu = discover(gatt, link)
            val need = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            val ch = gatt.services.sortedByDescending { it.uuid == NIIMBOT }.flatMap { it.characteristics }
                .find { it.properties and need == need } ?: throw IOException(ctx.getString(R.string.not_compatible))
            val n = Niimbot { p ->
                for (part in p.asIterable().chunked(mtu - 3)) write(gatt, link, ch, part.toByteArray(), response = false)
                delay(10)
            }
            link.niimbot = n
            val ok = try { subscribe(gatt, link, ch, 15_000) } catch (_: NoStatus) { false }
            if (!ok) throw IOException(ctx.getString(R.string.timed_out, ctx.getString(R.string.step_connect)))
            n.connect()
            return Session(device.address, Gatt(gatt, link, ch), link, mtu - 3, true, n)
        } catch (e: Throwable) {
            gatt.disconnect()
            gatt.close()
            throw e
        }
    }

    private suspend fun openNelko(device: BluetoothDevice, attempts: Int): Session {
        val s = nelkoSession(device, attempts)
        try {
            val n = s.nelko!!
            val config = n.config()
            val battery = n.battery()
            val label = n.label()
            live = s
            info.value = Info(battery = battery, firmware = config.firmware, status = true, nelko = config, hardware = config.hardware, charging = n.charging).with(label)
            state.value = State.CONNECTED
            return s
        } catch (e: Throwable) {
            if (live !== s) s.wire.close()
            throw silent(e)
        }
    }

    /** Die Antworten kommen auf ff01; Kopplung braucht der Drucker über Bluetooth LE nicht. */
    private suspend fun nelkoSession(device: BluetoothDevice, attempts: Int): Session {
        val link = Link()
        val gatt = connect(device, link, attempts)
        try {
            val chunk = minOf(Nelko.CHUNK, discover(gatt, link) - 3)
            val service = gatt.getService(SERVICE)
            val ch = service?.getCharacteristic(WRITE) ?: throw IOException(ctx.getString(R.string.not_compatible))
            val answer = service.getCharacteristic(ANSWER) ?: throw IOException(ctx.getString(R.string.not_compatible))
            val n = Nelko(chunk) { p -> for (part in p.asIterable().chunked(chunk)) write(gatt, link, ch, part.toByteArray(), response = false) }
            link.nelko = n
            val ok = try { subscribe(gatt, link, answer, 15_000) } catch (_: NoStatus) { false }
            if (!ok) throw IOException(ctx.getString(R.string.timed_out, ctx.getString(R.string.step_connect)))
            return Session(device.address, Gatt(gatt, link, ch), link, chunk, true, nelko = n)
        } catch (e: Throwable) {
            gatt.disconnect()
            gatt.close()
            throw e
        }
    }

    private suspend fun openDetonger(device: BluetoothDevice, attempts: Int, d: Found): Session {
        val s = try { detongerSession(device, attempts, d, true) } catch (_: NoStatus) {
            // Wie in [open]: nach einer hängenden Anmeldung neu und ohne Antworten.
            delay(500)
            detongerSession(device, attempts, d, false)
        }
        live = s
        info.value = about(s.detonger!!)
        state.value = State.CONNECTED
        return s
    }

    private fun about(p: Detonger) = p.details.let { Info(firmware = it.firmware, serial = it.serial, hardware = it.hardware, status = true) }

    /** Die DP-Reihe gibt es mit 203 und 300 dpi; geraten käme das Etikett in falscher Größe heraus. */
    private fun known(p: Detonger, d: Found) {
        if (p.details.dpi == null && d.name.contains("DP", ignoreCase = true)) throw IOException(ctx.getString(R.string.timed_out, ctx.getString(R.string.step_connect)))
    }

    /** Klassisches Bluetooth: gleiche Kommandos, aber ein einziger Kanal ohne Pakete und Freigaben. */
    private suspend fun openClassic(device: BluetoothDevice, attempts: Int, d: Found): Session {
        runCatching { adapter?.cancelDiscovery() }
        val link = Link()
        link.flow = Flow()
        val line = dial(device, attempts)
        try {
            lateinit var s: Session
            val p = if (d.detonger) Detonger(d.dp30) { put(s, it) } else null
            s = Session(device.address, Serial(line), link, Classic.PACKET, false, detonger = p)
            link.detonger = p
            // Auch ein Abbruch während der ersten Fragen beendet die Verbindung, das Senden scheitert dann.
            line.listen({ link.receive(null, it) }) { trace { "spp lost" }; if (live === s) drop() }
            if (p != null) { p.connect(); if (line.open) known(p, d) }
            live = s
            // Erst jetzt prüfen: Ein Abbruch davor hätte niemanden mehr erreicht.
            if (!line.open) throw IOException(ctx.getString(R.string.conn_lost, 0))
            info.value = if (p != null) about(p) else Info(status = true)
            state.value = State.CONNECTED
            return s
        } catch (e: Throwable) {
            line.close()
            throw e
        }
    }

    /** Erst ohne Kopplung, dann mit: Manche Drucker lassen nur das eine zu. */
    private suspend fun dial(device: BluetoothDevice, attempts: Int): Classic {
        repeat(attempts) { i ->
            // Beim Koppeln fragt Android nach; das braucht Zeit zum Antworten.
            try { return Classic.connect(device, i % 2 == 1, if (device.bondState == BluetoothDevice.BOND_BONDED) 12_000 else 30_000) }
            catch (e: IOException) { trace { "spp $i: ${e.message}" } }
            delay(500)
        }
        throw IOException(ctx.getString(R.string.conn_failed, -1))
    }

    private suspend fun detongerSession(device: BluetoothDevice, attempts: Int, d: Found, answers: Boolean): Session {
        val link = Link()
        val flow = Flow()
        link.flow = flow
        val gatt = connect(device, link, attempts)
        try {
            val mtu = discover(gatt, link)
            // Je nach Bluetooth-Baustein heißt der Dienst anders.
            val (ch, answer) = DETONGER.firstNotNullOfOrNull { (out, back) ->
                gatt.services.firstNotNullOfOrNull { sv -> sv.getCharacteristic(out)?.let { it to sv.getCharacteristic(back) } }
            } ?: throw IOException(ctx.getString(R.string.not_compatible))
            lateinit var s: Session
            val p = Detonger(d.dp30) { put(s, it) }
            s = Session(device.address, Gatt(gatt, link, ch), link, minOf(Flow.PACKET, mtu - 3), false, detonger = p)
            link.detonger = p
            if (answers && answer != null && subscribe(gatt, link, answer, 15_000)) {
                ch.service.getCharacteristic(NOTIFY)?.let { if (subscribe(gatt, link, it, 4000)) flow.ready() }
                p.connect()
            }
            known(p, d)
            return s
        } catch (e: Throwable) {
            gatt.disconnect()
            gatt.close()
            throw e
        }
    }

    /** Druckkopf eines Detonger: Punkte je Zeile und Punkte je Punkt der App ([Detonger.scale]). Verbindet, wenn nötig. */
    suspend fun head(d: Found): Pair<Int, Float> = mutex.withLock {
        val s = live?.takeIf { it.address == d.address } ?: open(d, 3)
        headOf(s, d)
    }

    private fun headOf(s: Session, d: Found): Pair<Int, Float> {
        val i = s.detonger?.details
        val scale = Detonger.scale(i?.dpi ?: 203)
        return (i?.dots ?: ((d.head * scale).toInt() / 8 * 8)) to scale
    }

    private fun translate(e: Detonger.Failure) = Reported(when (e.status) {
        Detonger.STUCK, Detonger.ERROR -> ctx.getString(R.string.print_aborted)
        0x1e -> ctx.getString(R.string.battery_low)
        0x21 -> ctx.getString(R.string.too_hot)
        0x22 -> ctx.getString(R.string.cover_open)
        0x23, 0x2a, 0x2c -> ctx.getString(R.string.no_paper)
        else -> ctx.getString(R.string.printer_error, e.status)
    })

    private fun show(l: Nelko.Label) = info.update { it.with(l) }

    private fun Info.with(l: Nelko.Label) =
        copy(paper = if (l.status == 0x04 || l.status == 0x24) false else if (l.status == 0) true else null,
            roll = l.code?.let { c -> Niimbot.Roll(c, size = l.size, tape = l.tape) })

    /** Keine oder eine unverständliche Antwort; alle anderen Fehler bleiben, wie sie sind. */
    private fun silent(e: Throwable) = if (e is IOException && (e.message == "?" || e.message == "CONFIG" || e.message == "BATTERY"))
        IOException(ctx.getString(R.string.timed_out, ctx.getString(R.string.step_connect))) else e

    private fun translate(e: Nelko.Failure) = Reported(when (e.status) {
        Nelko.DISCARDED -> ctx.getString(R.string.print_aborted)
        0x01 -> ctx.getString(R.string.cover_open)
        0x04, 0x24 -> ctx.getString(R.string.no_paper)
        0x30 -> ctx.getString(R.string.battery_low)
        0x80 -> ctx.getString(R.string.too_hot)
        else -> ctx.getString(R.string.printer_error, e.status)
    })

    /** Wie [settings], für Nelko. */
    suspend fun nelkoSettings(change: suspend (Nelko) -> Unit) = mutex.withLock {
        val s = live ?: return@withLock
        val n = s.nelko ?: return@withLock
        try {
            change(n)
            val now = n.config()
            if (live === s) info.update { it.copy(nelko = now) }
        } catch (e: IOException) { throw silent(e) }
    }

    /** Liest die Rolle neu ein, falls sie seit dem Verbinden gewechselt wurde. */
    suspend fun refreshRoll() = mutex.withLock {
        val s = live ?: return@withLock
        s.nelko?.let { n ->
            try { val l = n.label(); if (live === s) show(l) } catch (_: IOException) { /* wie unten */ }
            return@withLock
        }
        val n = s.niimbot ?: return@withLock
        try {
            val roll = n.roll()
            if (live === s) info.update { it.copy(roll = roll) }
        } catch (_: IOException) { /* Der nächste Druck verbindet neu. */ }
    }

    /** Fragt den Ladestand neu ab; ohne Antwort bleibt der alte stehen. */
    suspend fun refreshBattery() = mutex.withLock {
        val s = live ?: return@withLock
        try {
            val n = s.nelko
            if (n != null || s.niimbot != null) {
                val b = n?.battery() ?: s.niimbot?.battery()
                if (live === s && b != null) info.update { it.copy(battery = b, charging = n?.charging) }
            } else if (s.status) query(s, 0x08)
        } catch (_: IOException) { /* Der nächste Druck verbindet neu. */ }
    }

    /** Liest die Einstellungen des Druckers, auf Wunsch nach einer Änderung. Angezeigt wird, was der Drucker danach meldet. */
    suspend fun settings(change: (suspend (Niimbot) -> Unit)? = null) = mutex.withLock {
        val s = live ?: return@withLock
        val n = s.niimbot ?: return@withLock
        val failed = try { change?.invoke(n); null } catch (e: Niimbot.Failure) { e }
        val now = n.settings()
        if (live === s) info.update { it.copy(settings = now) }
        if (failed != null) throw translate(failed)
    }

    /** Überträgt Firmware auf den verbundenen Drucker; danach startet er neu und die Verbindung ist weg. */
    suspend fun flash(image: Firmware.Image, onProgress: (Float) -> Unit) = mutex.withLock {
        val n = live?.niimbot ?: throw IOException(ctx.getString(R.string.fw_connect))
        try {
            // Ein begonnener Vorgang wird nicht mehr abgebrochen.
            withContext(NonCancellable) { n.flash(image, onProgress) }
        } catch (e: Niimbot.Failure) {
            throw translate(e)
        } finally {
            disconnect()
        }
    }

    private fun translate(e: Niimbot.Failure): IOException = when (e.code) {
        Niimbot.Failure.TIMEOUT -> IOException(ctx.getString(R.string.timed_out, e.detail))
        Niimbot.Failure.MODEL -> IOException(ctx.getString(R.string.unknown_model, e.detail))
        Niimbot.Failure.FIRMWARE -> IOException(ctx.getString(R.string.fw_refused, e.detail))
        Niimbot.Failure.REFUSED -> IOException(ctx.getString(R.string.refused, e.detail))
        0x01 -> Reported(ctx.getString(R.string.cover_open))
        0x02, 0x08 -> Reported(ctx.getString(R.string.no_paper))
        0x03 -> Reported(ctx.getString(R.string.battery_low))
        0x07 -> Reported(ctx.getString(R.string.too_hot))
        // Neuere Firmware druckt nur mit gültigem RFID-Chip und lehnt schon den Druckstart ab.
        0x14 -> Reported(listOfNotNull(ctx.getString(R.string.no_chip),
            info.value.niimbot?.let(Firmware::withoutChip)?.let { ctx.getString(R.string.no_chip_fix, info.value.firmware, it.toString()) },
        ).joinToString(" "))
        else -> Reported(ctx.getString(R.string.printer_error, e.code))
    }

    private suspend fun query(s: Session, code: Int) = put(s, byteArrayOf(0x1f, 0x11, code.toByte()))

    private suspend fun session(device: BluetoothDevice, useStatus: Boolean, attempts: Int, statusTimeout: Long, d: Found): Session {
        val link = Link()
        if (d.paced) link.flow = Flow()
        val gatt = connect(device, link, attempts)
        try {
            val mtu = discover(gatt, link)
            val service = gatt.getService(SERVICE)
            // Beim PL50E ist der Dienst nicht bekannt: Fehlt der übliche, kommt einer der Verwandten dran, dann ohne Rückmeldungen.
            val ch = service?.getCharacteristic(WRITE)
                ?: (if (d.tspl) OTHER_WRITE.firstNotNullOfOrNull { id -> gatt.services.firstNotNullOfOrNull { it.getCharacteristic(id) } } else null)
                ?: throw IOException(ctx.getString(R.string.not_compatible))
            val status = useStatus && service?.getCharacteristic(NOTIFY)?.let { subscribe(gatt, link, it, statusTimeout) } == true
            val flow = link.flow ?: return Session(device.address, Gatt(gatt, link, ch), link, minOf(128, mtu - 3), status)
            // Der D520 antwortet auf ff01 statt ff03.
            if (d.tspl && useStatus) service?.getCharacteristic(ANSWER)?.let { subscribe(gatt, link, it, statusTimeout) }
            if (status) flow.ready()
            return Session(device.address, Gatt(gatt, link, ch), link, minOf(if (d.ship || flow.active) Flow.PACKET else 128, mtu - 3), status && !d.tspl)
        } catch (e: Throwable) {
            gatt.disconnect()
            gatt.close()
            throw e
        }
    }

    /** Handelt die Paketgröße aus und sucht die Dienste; liefert die MTU. */
    private suspend fun discover(gatt: BluetoothGatt, link: Link): Int {
        gatt.requestMtu(247)
        // Ohne Antwort geht es mit der Mindestgröße weiter; ein Abbruch fällt bei der Dienstsuche auf.
        val mtu = runCatching { link.await<Event.Mtu>(3000, R.string.step_connect) }.getOrNull()
            ?.takeIf { it.status == BluetoothGatt.GATT_SUCCESS }?.mtu ?: 23
        currentCoroutineContext().ensureActive()
        if (!gatt.discoverServices()) throw IOException(ctx.getString(R.string.conn_failed, -1))
        val services = link.await<Event.Services>(15000, R.string.step_connect)
        if (services.status != BluetoothGatt.GATT_SUCCESS)
            throw IOException(ctx.getString(R.string.conn_failed, services.status))
        trace { "mtu $mtu bond ${gatt.device.bondState}" }
        for (sv in gatt.services) trace { "service ${sv.uuid}: " + sv.characteristics.joinToString { "${it.uuid.toString().substring(4, 8)}/%02x".format(it.properties) } }
        return mtu
    }

    /**
     * [raster] kommt von [PrintEncoder.raster]. [endless] stellt die Papierart um; null lässt sie, wie sie ist. Die Kommandos sind vom M110 bekannt (0a = Lücken,
     * 0b = endlos), die Original-App schickt 0a auch an den D30. [density]: Druckstärke, null = die übliche.
     */
    suspend fun print(d: Found, raster: ByteArray, copies: Int, endless: Boolean?, tapeMm: Int, density: Int? = null, onProgress: (Float) -> Unit) = mutex.withLock {
        if (d.niimbot && endless == true) throw IOException(ctx.getString(R.string.no_endless))
        var s = live?.takeIf { it.address == d.address } ?: open(d, 3)
        try {
            if (s.niimbot != null) {
                // War eine alte Verbindung unbemerkt tot, wird einmal neu verbunden.
                val battery = try { s.niimbot.battery() } catch (_: IOException) { s = open(d, 3); info.value.battery }
                info.update { it.copy(battery = battery) }
                try { s.niimbot!!.print(raster, copies, Niimbot.columns(tapeMm), density, onProgress) } catch (e: Niimbot.Failure) { throw translate(e) }
                // Der Druck ist fertig; scheitert nur noch das Nachlesen des Zählers, ist das kein Fehler.
                if (info.value.roll?.barcode != null) runCatching { s.niimbot.tag() }.getOrNull()?.let { t ->
                    info.update { it.copy(roll = t.copy(size = it.roll?.size)) }
                }
                currentCoroutineContext().ensureActive()
            } else if (s.nelko != null) {
                val battery = try { s.nelko.battery() } catch (_: IOException) { s = open(d, 3); info.value.battery }
                info.update { it.copy(battery = battery, charging = s.nelko?.charging) }
                try { s.nelko!!.print(raster, tapeMm, endless == true, copies, density, onProgress) }
                catch (e: Nelko.Failure) { throw translate(e) }
                catch (e: IOException) { throw silent(e) }
            } else if (s.detonger != null) {
                // War eine alte Verbindung unbemerkt tot, wird einmal neu verbunden.
                val alive = try { !s.detonger.answers || s.detonger.status() != null } catch (_: IOException) { false }
                if (!alive) s = open(d, 3)
                try { s.detonger!!.print(raster, headOf(s, d).first / 8, endless == true, copies, density, onProgress) }
                catch (e: Detonger.Failure) { if (e.status == Detonger.STUCK) disconnect(); throw translate(e) }
            } else {
                s = checkPaper(s, d)
                val row = d.row(tapeMm) / 8
                trace { "print ${d.name}: $row bytes x ${raster.size / row} rows, black ${raster.sumOf { Integer.bitCount(it.toInt() and 0xFF) }}, tape $tapeMm, endless $endless, status ${s.status}, chunk ${s.chunk}" }
                if (d.tspl) send(s, PrintEncoder.tspl(raster, endless == true, row, tapeMm, PrintEncoder.DARKNESS.of(density)), copies, onProgress, d)
                else if (d.wide) send(s, PrintEncoder.m110(raster, endless == true, row, PrintEncoder.DARKNESS.of(density)), copies, onProgress, d)
                else {
                    if (endless != null) query(s, if (endless) 0x0b else 0x0a)
                    send(s, PrintEncoder.d30(raster), copies, onProgress, d)
                }
            }
        } catch (e: Throwable) {
            // Nach einem Abbruch mitten im Bild ist der Zustand des Druckers unklar: neu verbinden.
            if (e !is Reported) disconnect()
            throw e
        }
    }

    /** Vom Drucker selbst gemeldeter Fehler: Die Verbindung ist in Ordnung und bleibt bestehen. */
    private class Reported(message: String) : IOException(message)

    /** Prüft das Papier; war eine alte Verbindung unbemerkt tot, wird einmal neu verbunden. */
    private suspend fun checkPaper(old: Session, d: Found): Session {
        var s = old
        if (!s.status) return s
        info.update { it.copy(paper = null) }
        try { query(s, 0x11) } catch (_: IOException) { s = open(d, 3) }
        val paper = withTimeoutOrNull(1000) { info.first { it.paper != null }.paper }
        if (paper == false) throw Reported(ctx.getString(R.string.no_paper))
        return s
    }

    private fun size(s: Session) = if (s.wire is Serial) s.chunk else minOf(s.chunk, s.link.flow?.packet ?: s.chunk)

    /** Schickt [bytes] in Paketen; Versanddrucker geben jedes Paket einzeln frei. */
    private suspend fun put(s: Session, bytes: ByteArray) {
        val flow = s.link.flow
        var i = 0
        while (i < bytes.size) {
            if (flow?.active == true && withTimeoutOrNull(10_000) { flow.take() } == null) throw IOException(ctx.getString(R.string.timed_out, ctx.getString(R.string.step_send)))
            val end = minOf(i + size(s), bytes.size)
            s.wire.write(bytes.copyOfRange(i, end), response = flow?.active != true)
            i = end
        }
    }

    private suspend fun send(s: Session, job: PrintEncoder.Job, copies: Int, onProgress: (Float) -> Unit, d: Found) {
        val total = job.size.toLong() * copies
        val lengthMm = job.rows / DOTS_PER_MM
        var sent = 0L
        // Sagt der Drucker ab: bei möglicher Chip-Sperre ein klarer Hinweis auf die Rolle, die Verbindung bleibt; sonst wie bisher.
        val cancelled = { if (d.rollLock) Reported(ctx.getString(R.string.print_rejected_roll)) else IOException(ctx.getString(R.string.print_aborted)) }
        repeat(copies) {
            while (s.link.done.tryReceive().isSuccess) { /* alte Meldungen verwerfen */ }
            for (p in job.setup) { put(s, p); delay(30) }
            put(s, job.header)
            var i = 0
            while (i < job.raster.size) {
                // Verweigert der Drucker die Rolle, bricht er schon beim Bild ab (1a 0b b8): sofort melden statt in die Flusskontrolle zu laufen.
                if (s.link.done.tryReceive().getOrNull() == false) throw cancelled()
                val end = minOf(i + size(s), job.raster.size)
                put(s, job.raster.copyOfRange(i, end))
                i = end
                onProgress((sent + job.header.size + i).toFloat() / total)
            }
            // Das Endkommando geht als eigenes Paket raus.
            delay(job.pause)
            put(s, job.end)
            sent += job.size
            onProgress(sent.toFloat() / total)
            if (s.status || s.link.flow?.active == true) {
                // Fehlt die Fertigmeldung, gilt der Druck nach großzügiger Wartezeit trotzdem als erledigt.
                if (withTimeoutOrNull(3000L + lengthMm * 100) { s.link.done.receive() } == false) throw cancelled()
                if (info.value.paper == false) throw Reported(ctx.getString(R.string.no_paper))
            } else {
                val wait = if (job.setup.isEmpty()) 1500 else maxOf(2500L, lengthMm * 55L + 1500)
                // Über klassisches Bluetooth ist offen, ob der Drucker das Ende meldet; wenn ja, geht es früher weiter.
                if (s.wire !is Serial) delay(wait) else if (withTimeoutOrNull(wait) { s.link.done.receive() } == false) throw cancelled()
            }
        }
        if (s.status) query(s, 0x08)
    }

    @Suppress("DEPRECATION")
    private suspend fun subscribe(g: BluetoothGatt, link: Link, ch: BluetoothGattCharacteristic, timeout: Long): Boolean {
        val d = ch.getDescriptor(CCCD) ?: return false
        if (!g.setCharacteristicNotification(ch, true)) return false
        val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val started = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, on) == BluetoothStatusCodes.SUCCESS
            else { d.value = on; g.writeDescriptor(d) }
        if (!started) return false
        val r = try { link.await<Event.Descriptor>(timeout, R.string.step_connect) } catch (_: IOException) { throw NoStatus() }
        return r.status == BluetoothGatt.GATT_SUCCESS
    }

    /** Der erste GATT-Verbindungsversuch scheitert unter Android gern mit Status 133. */
    private suspend fun connect(device: BluetoothDevice, link: Link, attempts: Int): BluetoothGatt {
        var last: IOException? = null
        repeat(attempts) {
            while (link.events.tryReceive().isSuccess) { /* alte Ereignisse verwerfen */ }
            val gatt = device.connectGatt(ctx, false, link, BluetoothDevice.TRANSPORT_LE)
                ?: throw IOException(ctx.getString(R.string.conn_failed, -1))
            var ok = false
            try {
                val s = link.await<Event.State>(12000, R.string.step_connect)
                if (s.state == BluetoothProfile.STATE_CONNECTED && s.status == BluetoothGatt.GATT_SUCCESS) {
                    ok = true
                    return gatt
                }
                last = IOException(ctx.getString(R.string.conn_failed, s.status))
            } catch (e: IOException) {
                last = e
            } finally {
                if (!ok) { gatt.disconnect(); gatt.close() }
            }
            delay(500)
        }
        throw last!!
    }

    @Suppress("DEPRECATION")
    private suspend fun write(g: BluetoothGatt, link: Link, ch: BluetoothGattCharacteristic, bytes: ByteArray, response: Boolean = true) {
        val type = if (response && ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val started = if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, bytes, type) == BluetoothStatusCodes.SUCCESS
        } else {
            ch.writeType = type
            ch.value = bytes
            g.writeCharacteristic(ch)
        }
        if (!started) throw IOException(ctx.getString(R.string.send_failed, -1))
        val r = link.await<Event.Written>(10000, R.string.step_send)
        trace { "> ${ch.uuid.toString().substring(4, 8)} type $type status ${r.status}: ${hex(bytes)}" }
        if (r.status != BluetoothGatt.GATT_SUCCESS) throw IOException(ctx.getString(R.string.send_failed, r.status))
    }

    private companion object {
        const val TAG = "LabelDroid"
        val ADVERTISED: UUID = UUID.fromString("0000af30-0000-1000-8000-00805f9b34fb")
        val NIIMBOT: UUID = UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2")
        /** Textabfragen der TSPL-Drucker. */
        const val VERSION = "SSSGETVERSION"
        const val SERIAL = "SSSGETSN"
        val SERVICE: UUID = UUID.fromString("0000ff00-0000-1000-8000-00805f9b34fb")
        /** Antworten des Nelko P21. */
        val ANSWER: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
        val WRITE: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")
        /** Schreibkanäle verwandter TSPL-Drucker, etwa des Nelko PL70e. */
        val OTHER_WRITE: List<UUID> = listOf("0000fff2-0000-1000-8000-00805f9b34fb", "0000fec7-0000-1000-8000-00805f9b34fb",
            "0000ae01-0000-1000-8000-00805f9b34fb", "49535343-8841-43f4-a8d4-ecbe34729bb3").map(UUID::fromString)
        val NOTIFY: UUID = UUID.fromString("0000ff03-0000-1000-8000-00805f9b34fb")
        /** Dienste der Detonger-Drucker, jeweils Schreiben und Antworten: DP30S, P2, dann Verwandte. */
        val DETONGER: List<Pair<UUID, UUID>> = listOf(WRITE to ANSWER) + listOf(
            "49535343-8841-43f4-a8d4-ecbe34729bb3" to "49535343-1e4d-4bd9-ba61-23c647249616",
            "0000ffe2-0000-1000-8000-00805f9b34fb" to "0000ffe1-0000-1000-8000-00805f9b34fb",
            "00002af1-0000-1000-8000-00805f9b34fb" to "00002af0-0000-1000-8000-00805f9b34fb",
        ).map { (a, b) -> UUID.fromString(a) to UUID.fromString(b) }
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
