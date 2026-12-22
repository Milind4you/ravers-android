package com.ravers.mesh

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.util.Log
import com.ravers.mesh.bitchat.mesh.BluetoothConnectionManager
import com.ravers.mesh.bitchat.mesh.BluetoothConnectionManagerDelegate
import com.ravers.mesh.bitchat.mesh.FragmentManager
import com.ravers.mesh.bitchat.protocol.BitchatPacket
import com.ravers.mesh.bitchat.util.toHexString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * The RAVERS Bluetooth mesh: BitChat's BLE GATT transport on the RAVERS service UUID, carrying only
 * GROUP_MESSAGE packets. Relays every fresh group packet (TTL 7, minus one per hop), drops duplicates, and keeps
 * packets 12 hours to hand to phones that connect later. BitChat's public channels, nicknames and announce
 * traffic are not used. One instance per process; call [start] and [stop] from the foreground service.
 */
class RaversMesh private constructor(context: Context) {
    /** A group packet that reached this phone, before any decryption. */
    class Incoming(val payload: ByteArray, val timestampMs: Long, val ttl: Int)

    private val appContext = context.applicationContext
    /** A fresh random 8-byte mesh id per process, so the mesh never carries the account id. */
    val peerId: String = ByteArray(8).also { SecureRandom().nextBytes(it) }.toHexString()
    private var transport: BluetoothConnectionManager? = null

    private val _incoming = MutableSharedFlow<Incoming>(extraBufferCapacity = 256)
    val incoming: SharedFlow<Incoming> = _incoming
    private val _connectedPhones = MutableStateFlow(0)
    val connectedPhones: StateFlow<Int> = _connectedPhones
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    private val served: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val links = object : MeshLinks {
        fun usable(address: String) = transport?.readyLinks()?.firstOrNull { it.first == address }?.second
        override fun current() = transport?.readyLinks()?.map { it.first }.orEmpty()
        override fun send(packet: BitchatPacket, link: String): Boolean {
            val t = transport ?: return false
            val id = usable(link) ?: return false
            return runCatching { t.queueForLink(link, id, packet) }.getOrElse { Log.e(TAG, "send failed", it); false }
        }
    }

    /** Photos and voice notes; set once by the app, which knows the groups and has the files. */
    @Volatile var media: MeshMedia? = null
    private val ticks = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ticking: Job? = null

    private val core = MeshCore(hexToBytes(peerId), links, onMedia = { type, payload, ttl, link -> media?.received(type, payload, ttl, link) }) { payload, ts, ttl ->
        _incoming.tryEmit(Incoming(payload, ts, ttl))
    }

    /** The phones connected now, and one packet for one of them: what [MeshMedia] needs. */
    fun connectedLinks(): Collection<String> = links.current()
    fun sendTo(link: String, type: Int, ttl: Int, payload: ByteArray) { core.sendTo(link, type, ttl, payload) }

    private val delegate = object : BluetoothConnectionManagerDelegate {
        override fun onPacketReceived(packet: BitchatPacket, peerID: String, device: BluetoothDevice?, ingressLinkID: String) {
            core.received(packet, device?.address)
        }
        override fun onDeviceConnected(device: BluetoothDevice, linkID: String?, isClient: Boolean) {
            refreshCount()
            // Reported again when a phone subscribes, so each usable link gets the stored packets once.
            val id = linkID ?: return
            if (links.usable(device.address) == id && served.add(id)) { core.connected(device.address); media?.connected() }
        }
        override fun onDeviceDisconnected(device: BluetoothDevice, linkID: String?, peerID: String?) {
            linkID?.let(served::remove)
            if (device.address !in links.current()) media?.disconnected(device.address)
            refreshCount()
        }
        override fun onRSSIUpdated(deviceAddress: String, rssi: Int) = Unit
    }

    @Synchronized
    fun start(): Boolean {
        if (transport != null) return true
        val t = BluetoothConnectionManager(appContext, peerId, FragmentManager(), requireLocationPermission = android.os.Build.VERSION.SDK_INT < 31)
        t.delegate = delegate
        val ok = runCatching { t.startServices() }.getOrElse { Log.e(TAG, "start failed", it); false }
        if (ok) {
            transport = t
            _running.value = true
            ticking = ticks.launch { while (true) { delay(1_000); media?.tick() } }
        }
        return ok
    }

    @Synchronized
    fun stop() {
        runCatching { transport?.stopServices() }
        transport = null
        ticking?.cancel()
        served.clear()
        _running.value = false
        _connectedPhones.value = 0
    }

    /** Broadcasts a sealed envelope (from [OfflineGroupProtocol.seal]). Returns false when the mesh is off. */
    fun sendGroupEnvelope(envelope: ByteArray): Boolean {
        val reached = core.send(envelope)
        return transport != null && reached
    }

    private fun refreshCount() {
        _connectedPhones.value = runCatching { transport?.readyLinks()?.size ?: 0 }.getOrDefault(0)
    }

    private fun hexToBytes(hex: String) = ByteArray(8) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }

    companion object {
        private const val TAG = "RaversMesh"
        @Volatile private var instance: RaversMesh? = null
        fun get(context: Context): RaversMesh =
            instance ?: synchronized(this) { instance ?: RaversMesh(context).also { instance = it } }
    }
}
