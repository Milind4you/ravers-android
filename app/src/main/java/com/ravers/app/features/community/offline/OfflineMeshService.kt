package com.ravers.app.features.community.offline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ravers.app.MainActivity
import com.ravers.app.R
import com.ravers.mesh.RaversMesh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps offline group chat working with a visible notification, also with the chat closed, the app in the
 * background or the screen off. It runs while "Keep offline chat on" is on (12 hours at most) or a group chat is
 * open with no internet. The mesh itself runs only while there is no internet. The notification's Stop button
 * also turns the switch off.
 */
class OfflineMeshService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var control: OfflineChatControl
    private lateinit var groups: OfflineGroupRepository
    private lateinit var mesh: RaversMesh
    private var following = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        control = OfflineChatControl.get(this)
        groups = OfflineGroupRepository.get(this) // Listening before packets arrive.
        mesh = RaversMesh.get(this)
    }

    /** The intent is null when Android starts the service again after it needed the memory. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val shown = runCatching {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(plan, mesh.connectedPhones.value),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
            )
        }.onFailure { Log.w(TAG, "Android did not allow the service to start: ${it.message}") }.isSuccess
        if (intent?.action == ACTION_STOP) control.setKeepOn(false)
        if (!shown || intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        alive = true
        control.serviceRunning(true)
        if (!following) { following = true; follow() }
        latestStart = startId
        followPlan()
        return if (control.keepOn.value) START_STICKY else START_NOT_STICKY
    }

    private var latestStart = 0
    private var planJob: Job? = null

    /** Started again with every start, so a start that arrives while stopping is looked at afresh. */
    private fun followPlan() {
        planJob?.cancel()
        planJob = scope.launch {
            combine(control.keepOn, control.openChat, onlineFlow(this@OfflineMeshService), groups.ready) { keep, chat, online, ready ->
                meshPlan(keep, chat != null, online, ready, BluetoothAccess.granted(this@OfflineMeshService))
            }.combine(bluetoothFlow(this@OfflineMeshService)) { plan, radio -> plan to radio }.distinctUntilChanged().collect { (plan, radio) ->
                // Switched off and on again: a mesh started before has lost its links, so it starts afresh.
                if (!radio) mesh.stop()
                when (plan) {
                    MeshPlan.Off -> { mesh.stop(); stopSelf(latestStart) }
                    MeshPlan.Waiting -> { mesh.stop(); launch { groups.sync() } }
                    MeshPlan.On -> if (radio) mesh.start()
                }
                show(plan)
            }
        }
    }

    private fun follow() {
        scope.launch { mesh.connectedPhones.collect { if (mesh.running.value) show(MeshPlan.On) } }
        scope.launch { groups.arrived.collect { OfflineNotifier.show(this@OfflineMeshService, it) } }
        scope.launch {
            while (true) {
                delay(60_000)
                if (control.keepOn.value && System.currentTimeMillis() >= control.untilMs) control.timeUp()
                // A start that failed.
                if (!mesh.running.value) show(null)
            }
        }
    }

    private var plan = MeshPlan.Waiting

    /** Redraws the notification; null keeps the plan and retries a mesh that should be on. */
    private fun show(next: MeshPlan?) {
        if (next != null) plan = next
        if (plan == MeshPlan.Off) return
        if (plan == MeshPlan.On && !mesh.running.value) mesh.start()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(plan, mesh.connectedPhones.value))
    }

    override fun onDestroy() {
        scope.cancel()
        mesh.stop()
        alive = false
        control.serviceRunning(false)
        super.onDestroy()
    }

    private fun notification(plan: MeshPlan, phones: Int): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Offline group chat", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while RAVERS chats with friends nearby over Bluetooth"
            },
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OfflineMeshService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_brand_mark_mono)
            .setContentTitle("Offline chat is on")
            .setContentText(
                when {
                    plan != MeshPlan.On -> "You have internet. Bluetooth starts when it drops."
                    phones == 0 -> "Looking for phones nearby"
                    phones == 1 -> "1 phone nearby"
                    else -> "$phones phones nearby"
                },
            )
            .setContentIntent(OfflineNotifier.openApp(this, null))
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val TAG = "OfflineMeshService"
        private const val CHANNEL = "offline_mesh"
        private const val NOTIFICATION_ID = 4107
        private const val ACTION_STOP = "com.ravers.app.offline.STOP"
        /** True while the service runs in this process. */
        @Volatile var alive = false
            private set

        /** Only with the app in front (Android refuses otherwise). Starting twice is fine. */
        fun start(context: Context) {
            if (!BluetoothAccess.granted(context)) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, OfflineMeshService::class.java)) }
                .onFailure { Log.w(TAG, "start refused: ${it.message}") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OfflineMeshService::class.java))
        }
    }
}

/** Which group a tapped notification belongs to. */
const val EXTRA_OFFLINE_GROUP = "com.ravers.app.offline.GROUP"

/** "Asha: Meet at the bar", for messages that arrive over Bluetooth while their chat is not on screen. */
internal object OfflineNotifier {
    private const val CHANNEL = "offline_messages"

    fun openApp(context: Context, groupId: String?): PendingIntent = PendingIntent.getActivity(
        context, groupId?.hashCode() ?: 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).apply { groupId?.let { putExtra(EXTRA_OFFLINE_GROUP, it) } },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun show(context: Context, m: OfflineArrival) {
        val control = OfflineChatControl.get(context)
        if (control.openChat.value == m.groupId && control.inFront) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Offline messages", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Group messages that arrive over Bluetooth"
            },
        )
        // One per group: the newest message replaces the last. Quietly does nothing without the permission.
        nm.notify(
            m.groupId, 1,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_brand_mark_mono)
                .setContentTitle(m.groupName)
                .setContentText("${m.sender}: ${m.preview}")
                .setStyle(NotificationCompat.BigTextStyle().bigText("${m.sender}: ${m.preview}"))
                .setContentIntent(openApp(context, m.groupId))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build(),
        )
    }

    /** Signing out: no message may stay on the lock screen. */
    fun clearAll(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.id == 1 && it.tag != null }.forEach { nm.cancel(it.tag, it.id) }
    }

    fun clear(context: Context, groupId: String) = context.getSystemService(NotificationManager::class.java).cancel(groupId, 1)
}

/** The Bluetooth permissions the mesh needs on this Android version. */
object BluetoothAccess {
    val permissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_ADVERTISE,
                android.Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }

    /** What to ask for: Bluetooth, and on Android 13 and later the notifications offline chat shows. */
    val toAsk: Array<String>
        get() = permissions + if (Build.VERSION.SDK_INT >= 33) arrayOf(android.Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

    fun missing(context: Context): List<String> = toAsk.filter {
        ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun granted(context: Context): Boolean = permissions.all {
        ContextCompat.checkSelfPermission(context, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}
