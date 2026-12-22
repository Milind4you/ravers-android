package com.ravers.mesh.bitchat.diagnostics

/** RAVERS stand-in for BitChat's stored debug preferences: Bluetooth is always allowed while the mesh runs. */
object DebugPreferenceManager {
    @Suppress("UNUSED_PARAMETER")
    fun getBleEnabled(default: Boolean = true): Boolean = true
}
