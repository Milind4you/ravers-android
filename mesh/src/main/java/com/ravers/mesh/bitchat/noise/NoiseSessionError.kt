package com.ravers.mesh.bitchat.noise

/** Noise session errors used by [NoiseSession]. BitChat keeps these in NoiseSessionManager, not vendored. */
sealed class NoiseSessionError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    object SessionNotFound : NoiseSessionError("Session not found")
    object SessionNotEstablished : NoiseSessionError("Session not established")
    object InvalidState : NoiseSessionError("Session in invalid state")
    object HandshakeFailed : NoiseSessionError("Handshake failed")
    object HandshakeTimeout : NoiseSessionError("Handshake timed out")
    object AlreadyEstablished : NoiseSessionError("Session already established")
    class PeerIdentityMismatch(claimedPeerID: String, derivedPeerID: String?) :
        NoiseSessionError("Noise key derives to ${derivedPeerID ?: "invalid"}, not claimed peer $claimedPeerID")
}
