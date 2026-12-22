package com.ravers.app.features.community.offline

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the Bluetooth mesh should be doing. */
internal enum class MeshPlan {
    /** Nothing to do: the service stops. */
    Off,
    /** "Keep offline chat on" with internet: the service stays, Bluetooth rests. */
    Waiting,
    /** No internet: Bluetooth carries the chat. */
    On,
}

/**
 * The whole decision in one place. [keepOn] is the user's switch, [chatOpen] a group chat on screen, [ready] a
 * group key on this phone.
 */
internal fun meshPlan(keepOn: Boolean, chatOpen: Boolean, online: Boolean, ready: Boolean, bluetoothAllowed: Boolean): MeshPlan = when {
    !ready || !bluetoothAllowed || !(keepOn || chatOpen) -> MeshPlan.Off
    !online -> MeshPlan.On
    keepOn -> MeshPlan.Waiting
    else -> MeshPlan.Off
}

/** Why offline chat stopped, shown once when the app opens again. */
internal enum class StopReason { None, TimeUp, Closed }

/** Pure rules for the switch, so they can be tested: it lasts 12 hours and remembers an unexpected stop. */
internal data class KeepOn(val untilMs: Long = 0, val running: Boolean = false) {
    fun active(now: Long) = untilMs > now

    /** What the app finds when it comes back to the front. [alive] is the service in this process. */
    fun reopened(now: Long, alive: Boolean): StopReason = when {
        untilMs == 0L -> StopReason.None
        !active(now) -> StopReason.TimeUp
        running && !alive -> StopReason.Closed
        else -> StopReason.None
    }

    companion object { const val LASTS_MS = 12L * 60 * 60 * 1000 }
}

/**
 * The "Keep offline chat on" switch and which chat is on screen. The switch is saved, so the app can turn the
 * service on again after the phone closed it. [OfflineMeshService] follows these.
 */
class OfflineChatControl private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("offline_chat", Context.MODE_PRIVATE)
    private var saved = KeepOn(prefs.getLong(UNTIL, 0), prefs.getBoolean(RUNNING, false))

    private val _keepOn = MutableStateFlow(saved.active(System.currentTimeMillis()))
    val keepOn: StateFlow<Boolean> = _keepOn
    private val _openChat = MutableStateFlow<String?>(null)
    /** The group chat on screen: it keeps the mesh on without the switch, and gets no notification. */
    val openChat: StateFlow<String?> = _openChat
    private val _notice = MutableStateFlow<String?>(null)
    /** One line for the user after offline chat stopped by itself. */
    val notice: StateFlow<String?> = _notice

    /** The app is on screen. */
    @Volatile var inFront = false

    val untilMs: Long get() = saved.untilMs

    /** Call with the app in front: Android does not let a closed app start the service. */
    fun setKeepOn(on: Boolean) {
        save(if (on) KeepOn(System.currentTimeMillis() + KeepOn.LASTS_MS) else KeepOn())
        _keepOn.value = on
        _notice.value = null
        if (on) OfflineMeshService.start(app)
    }

    fun chatOpened(groupId: String) { _openChat.value = groupId }
    fun chatClosed(groupId: String) { if (_openChat.value == groupId) _openChat.value = null }

    /** The app is in front again: says what happened meanwhile and starts the service if it should be on. */
    fun appOpened() {
        inFront = true
        when (saved.reopened(System.currentTimeMillis(), OfflineMeshService.alive)) {
            StopReason.TimeUp -> timeUp()
            StopReason.Closed -> _notice.value = OfflineCopy.STOPPED_WHILE_CLOSED
            StopReason.None -> Unit
        }
        if (_keepOn.value) OfflineMeshService.start(app)
    }

    fun appClosed() { inFront = false }

    /** Twelve hours are up. */
    internal fun timeUp() { setKeepOn(false); _notice.value = OfflineCopy.TIME_UP }

    fun dismissNotice() { _notice.value = null }

    internal fun serviceRunning(on: Boolean) = save(saved.copy(running = on))

    /** Phone makers and Android save battery by stopping apps; an app the user allowed is left alone. */
    fun batteryUnrestricted(): Boolean =
        app.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(app.packageName) == true

    /** RAVERS' own battery page. A phone without one shows the app's settings, which lead to it. */
    fun openBatterySettings(from: Context) {
        val battery = Intent(APP_BATTERY_PAGE, Uri.fromParts("package", app.packageName, null))
        runCatching { from.startActivity(battery) }.onFailure { openAppSettings(from) }
    }

    fun openAppSettings(from: Context) {
        runCatching { from.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))) }
    }

    private fun save(k: KeepOn) {
        saved = k
        prefs.edit().putLong(UNTIL, k.untilMs).putBoolean(RUNNING, k.running).apply()
    }

    companion object {
        /** Android has this page but no public name for it in [Settings]. */
        private const val APP_BATTERY_PAGE = "android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL"
        private const val UNTIL = "until"
        private const val RUNNING = "running"
        @Volatile private var instance: OfflineChatControl? = null
        fun get(context: Context): OfflineChatControl =
            instance ?: synchronized(this) { instance ?: OfflineChatControl(context).also { instance = it } }
    }
}

/** Words shared with the iPhone app (OfflineCopy in OfflineChatView.swift). Change both together. */
object OfflineCopy {
    const val STOPPED_WHILE_CLOSED = "Offline chat stopped while RAVERS was closed. It's on again."
    const val TIME_UP = "Offline chat turned off after 12 hours to save battery."
    const val SWITCH = "Keep offline chat on"
    const val NO_KEY = "Open this chat once with internet to use it over Bluetooth."
    const val ALLOW = "Allow Bluetooth to keep chatting with friends nearby."
    const val TURN_ON = "Turn on Bluetooth to keep chatting with friends nearby."
    const val REMOVED = "This phone was removed from offline chat. Sign out and in again to use it."
    const val ALONE = "Messages send when a member is in range or internet is back"
    const val LIMITS = "Messages up to 2,000 characters. Offline photos are shrunk to 150 KB. Voice notes up to 60 seconds."
    const val REMOVE_TITLE = "Remove this phone?"
    const val REMOVE_BODY = "It stops using offline chat until you sign in on it again. Your groups get a new key."
}

/** How the group chat is reaching people right now, shown at the top of the chat. Twin of iOS SquadLink. */
internal sealed interface GroupLink {
    data object Online : GroupLink
    data class Nearby(val phones: Int) : GroupLink
    data object Alone : GroupLink
    data object NoKey : GroupLink
    data object NotAllowed : GroupLink
    data object BluetoothOff : GroupLink
    data object Removed : GroupLink

    val title: String get() = if (this == Online) "Online" else "Offline mode"
    val detail: String
        get() = when (this) {
            Online -> "Messages go through the internet"
            is Nearby -> "$phones ${if (phones == 1) "phone" else "phones"} nearby · Bluetooth"
            Alone -> OfflineCopy.ALONE
            NoKey -> OfflineCopy.NO_KEY
            NotAllowed -> OfflineCopy.ALLOW
            BluetoothOff -> OfflineCopy.TURN_ON
            Removed -> OfflineCopy.REMOVED
        }
}

internal fun groupLink(online: Boolean, removed: Boolean, hasKey: Boolean, allowed: Boolean, bluetoothOn: Boolean, phones: Int): GroupLink = when {
    online -> GroupLink.Online
    removed -> GroupLink.Removed
    !hasKey -> GroupLink.NoKey
    !allowed -> GroupLink.NotAllowed
    !bluetoothOn -> GroupLink.BluetoothOff
    phones > 0 -> GroupLink.Nearby(phones)
    else -> GroupLink.Alone
}
