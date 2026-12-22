package com.ravers.mesh.bitchat.diagnostics

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * RAVERS stand-in for BitChat's debug settings screen. RAVERS has no mesh debug UI, so every switch is fixed
 * on and the connection limits are fixed. Logging calls are dropped.
 */
class DebugSettingsManager private constructor() {
    val bleEnabled: StateFlow<Boolean> = MutableStateFlow(true)
    val gattServerEnabled: StateFlow<Boolean> = MutableStateFlow(true)
    val gattClientEnabled: StateFlow<Boolean> = MutableStateFlow(true)
    val verboseLoggingEnabled: StateFlow<Boolean> = MutableStateFlow(false)
    val debugSheetVisible: StateFlow<Boolean> = MutableStateFlow(false)
    val maxConnectionsOverall: StateFlow<Int> = MutableStateFlow(8)
    val maxServerConnections: StateFlow<Int> = MutableStateFlow(4)
    val maxClientConnections: StateFlow<Int> = MutableStateFlow(4)

    fun addScanResult(result: DebugScanResult) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun logOutgoing(
        packetType: String, toPeerID: String?, toNickname: String?, toDeviceAddress: String?,
        previousHopPeerID: String?, packetVersion: UByte, routeInfo: String?,
    ) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun logPacketRelayDetailed(
        packetType: String, senderPeerID: String?, senderNickname: String?, fromPeerID: String?,
        fromNickname: String?, fromDeviceAddress: String?, toPeerID: String?, toNickname: String?,
        toDeviceAddress: String?, ttl: UByte, isRelay: Boolean, packetVersion: UByte, routeInfo: String?,
    ) = Unit

    companion object {
        private val shared by lazy { DebugSettingsManager() }
        fun getInstance(): DebugSettingsManager = shared
    }
}

data class DebugScanResult(val deviceName: String?, val deviceAddress: String, val rssi: Int, val peerID: String?)
