package com.ravers.mesh.bitchat.services

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** RAVERS stand-in for BitChat's app state store: only the set of directly connected peers is kept. */
object AppStateStore {
    private val _directPeers = MutableStateFlow<Set<String>>(emptySet())
    val directPeers: StateFlow<Set<String>> = _directPeers
    fun setDirectPeers(peers: Set<String>) { _directPeers.value = peers }
}
