package de.ashberg.labeldroid

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Flusskontrolle der Versanddrucker auf ff03: „01 n“ gibt n weitere Pakete frei, „02 lo hi“ nennt die größte Paketlänge.
 * Meldet sich der Drucker nicht damit, wird ohne sie gesendet.
 */
class Flow {
    private val credits = AtomicInteger()
    private val news = Channel<Unit>(Channel.CONFLATED)
    @Volatile var active = false
        private set
    @Volatile var packet = PACKET
        private set
    private val text = StringBuilder()

    /** Ob [v] zur Flusskontrolle gehörte. */
    fun receive(v: ByteArray): Boolean {
        when {
            v.size == 2 && v[0].toInt() == 1 -> { credits.addAndGet(v[1].toInt() and 0xFF); active = true; news.trySend(Unit) }
            v.size == 3 && v[0].toInt() == 2 -> ((v[1].toInt() and 0xFF) or ((v[2].toInt() and 0xFF) shl 8)).let { if (it > 0) packet = minOf(it, PACKET) }
            else -> return false
        }
        return true
    }

    /** Fertigmeldung in Textform; sie kann auf mehrere Pakete verteilt sein. */
    fun finished(v: ByteArray): Boolean = synchronized(text) {
        text.append(String(v, Charsets.US_ASCII))
        if (text.length > 200) text.delete(0, text.length - 200)
        ("GETPRINTING:DONE" in text).also { if (it) text.clear() }
    }

    /** Antwort auf eine Textabfrage wie „SSSGETVERSION“, sobald ihre Zeile vollständig ist. */
    fun answer(key: String): String? = synchronized(text) {
        Regex("$key:([^\\r\\n]*)[\\r\\n]").find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it != "ERR" }
    }

    /** Wartet nach dem Anmelden kurz auf die ersten Freigaben. */
    suspend fun ready() = withTimeoutOrNull(1500) { while (credits.get() == 0) news.receive() }

    /** Verbraucht eine Freigabe und wartet dafür, wenn nötig. */
    suspend fun take() {
        while (true) {
            val n = credits.get()
            if (n > 0) { if (credits.compareAndSet(n, n - 1)) return } else news.receive()
        }
    }

    companion object { const val PACKET = 244 }
}
