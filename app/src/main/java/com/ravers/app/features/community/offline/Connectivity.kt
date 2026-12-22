package com.ravers.app.features.community.offline

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** True while the phone has a validated internet connection. Updates as networks come and go. */
@Composable
fun rememberOnline(): State<Boolean> {
    val context = LocalContext.current
    val cm = remember { context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    return remember { onlineFlow(context) }.collectAsState(remember { isOnline(cm) })
}

/** The same for code with no screen. */
fun onlineFlow(context: Context): Flow<Boolean> = callbackFlow {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(isOnline(cm)) }
        override fun onLost(network: Network) { trySend(isOnline(cm)) }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(isOnline(cm)) }
    }
    trySend(isOnline(cm))
    val listening = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
    awaitClose { if (listening) runCatching { cm.unregisterNetworkCallback(callback) } }
}.distinctUntilChanged()

private fun isOnline(cm: ConnectivityManager): Boolean {
    val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

/** True while Bluetooth is switched on. */
@Composable
fun rememberBluetoothOn(): State<Boolean> {
    val context = LocalContext.current
    return remember { bluetoothFlow(context) }.collectAsState(remember { isBluetoothOn(context) })
}

fun bluetoothFlow(context: Context): Flow<Boolean> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { trySend(isBluetoothOn(context)) }
    }
    trySend(isBluetoothOn(context))
    ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
    awaitClose { context.unregisterReceiver(receiver) }
}.distinctUntilChanged()

private fun isBluetoothOn(context: Context): Boolean =
    context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
