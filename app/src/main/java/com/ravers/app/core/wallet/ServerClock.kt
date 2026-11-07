package com.ravers.app.core.wallet

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/** Where [ServerClock] reads the monotonic clock and the boot count. */
interface ClockSources {
    /** Milliseconds since boot, including deep sleep (SystemClock.elapsedRealtime()). */
    fun elapsedRealtimeMs(): Long

    /** Settings.Global.BOOT_COUNT, or null when the device doesn't expose it. */
    fun bootCount(): Int?

    /** Wall-clock epoch ms, used only to detect a frozen monotonic clock (emulator snapshot restore). */
    fun wallClockMs(): Long? = null
}

/** Android adapter for [ClockSources]. */
class AndroidClockSources(context: Context) : ClockSources {
    private val resolver = context.applicationContext.contentResolver

    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()

    override fun bootCount(): Int? =
        runCatching { Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT) }.getOrNull()

    override fun wallClockMs(): Long = System.currentTimeMillis()
}

/**
 * Server-corrected time that ignores the phone's wall clock (CONTRACT section 4, plan C7).
 *
 * A sync stores `(serverMs, elapsedRealtimeMs, bootCount)`; afterwards
 * `now = serverMs + (elapsedRealtime - storedElapsed)`. elapsedRealtime restarts at boot, so a
 * changed boot count (or, when the boot count is unavailable, elapsedRealtime going backwards)
 * invalidates the anchor and [nowSeconds] returns null until the next sync ("Connect once to get
 * ready"). Changing the wall clock has no effect at all.
 *
 * Persisted per user under keys prefixed with [prefix] in [kv].
 */
class ServerClock(
    private val kv: WalletKv,
    private val sources: ClockSources,
    private val prefix: String = "clock",
) {
    data class Anchor(val serverMs: Long, val elapsedMs: Long, val bootCount: Int?)

    val anchor: Anchor?
        get() {
            val server = kv.getLong("$prefix.server_ms") ?: return null
            val elapsed = kv.getLong("$prefix.elapsed_ms") ?: return null
            val boot = kv.getLong("$prefix.boot_count")?.toInt()
            return Anchor(server, elapsed, boot)
        }

    /** Records the server's time, as reported in a response's `server_time_ms`. */
    fun sync(serverMs: Long) {
        if (serverMs <= 0) return
        val elapsed = sources.elapsedRealtimeMs()
        val boot = sources.bootCount()
        kv.edit(sync = false) {
            putLong("$prefix.server_ms", serverMs)
            putLong("$prefix.elapsed_ms", elapsed)
            putLong("$prefix.boot_count", boot?.toLong())
            putLong("$prefix.wall_ms", sources.wallClockMs())
        }
    }

    fun clear() {
        kv.edit(sync = false) {
            putLong("$prefix.server_ms", null)
            putLong("$prefix.elapsed_ms", null)
            putLong("$prefix.boot_count", null)
            putLong("$prefix.wall_ms", null)
        }
    }

    /** Server-corrected epoch milliseconds, or null when never synced or the device rebooted since. */
    fun nowMs(): Long? {
        val a = anchor ?: return null
        val boot = sources.bootCount()
        if (a.bootCount != boot) return null
        val elapsed = sources.elapsedRealtimeMs()
        val delta = elapsed - a.elapsedMs
        if (delta < 0) return null // elapsedRealtime went backwards: a reboot without a boot count
        // elapsedRealtime normally keeps counting through sleep. If the wall clock moved on far more
        // than it did (an emulator snapshot restore freezes it), the anchor is stale: resync first.
        // The wall clock is only compared as a delta, so a phone set to a wrong time still works.
        val wallAtSync = kv.getLong("$prefix.wall_ms")
        val wallNow = sources.wallClockMs()
        if (wallAtSync != null && wallNow != null && (wallNow - wallAtSync) - delta > STALE_ANCHOR_MS) return null
        return a.serverMs + delta
    }

    /** Server-corrected unix seconds, or null when unsynced or rebooted. */
    fun nowSeconds(): Long? = nowMs()?.let { Math.floorDiv(it, 1000L) }

    val isSynced: Boolean get() = nowMs() != null

    companion object {
        /** Wall-clock time passing this much faster than the monotonic clock means a frozen anchor. */
        const val STALE_ANCHOR_MS = 10 * 60 * 1000L
    }
}
