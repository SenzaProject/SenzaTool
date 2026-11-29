package com.senzaproject.senzatools.platform.root

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.senzaproject.senzatools.MainActivity
import com.senzaproject.senzatools.SenzaApp
import com.senzaproject.senzatools.di.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Layanan latar depan untuk dua fitur Toolkit yang bergantung pada keadaan layar:
 *  - Hibernation: saat layar mati (setelah jeda), hentikan aplikasi di luar Whitelist ([HibernationEngine.sweep]).
 *  - Brightness Fix: sensor cahaya hanya dibaca saat layar menyala ([BrightnessFixEngine]).
 * Berjalan hanya bila salah satu fitur aktif; berhenti sendiri bila keduanya dimatikan. Tanpa polling: memakai siaran SCREEN_OFF/ON.
 */
class ToolkitService : Service() {

    companion object {
        private const val CH = "senza_toolkit"
        private const val NID = 4107
        private const val FGS_SPECIAL_USE = 1 shl 30

        /** Sesuaikan layanan dengan pengaturan terkini: jalan bila ada fitur aktif, berhenti bila tidak. */
        fun refresh(ctx: Context, s: ServiceLocator) {
            val on = s.hibernation.enabled || s.brightness.enabled
            val i = Intent(ctx, ToolkitService::class.java)
            try {
                if (on) ContextCompat.startForegroundService(ctx, i) else ctx.stopService(i)
            } catch (_: Throwable) {
            }
            // Pasang atau bersihkan watchdog root supaya fitur tetap jalan walau app dipaksa berhenti.
            Thread { try { s.daemon.sync() } catch (_: Throwable) {} }.start()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sweepJob: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var registered = false
    private lateinit var sl: ServiceLocator

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> onScreenOff()
                Intent.ACTION_SCREEN_ON -> onScreenOn()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sl = (application as SenzaApp).services
        ensureChannel()
        startFg()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(this, screenReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
    }

    /** App dibuang dari recents: layanan tetap berjalan. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startFg()
        if (!sl.hibernation.enabled && !sl.brightness.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (sl.brightness.enabled) sl.brightness.start() else sl.brightness.stop()
        return START_STICKY
    }

    private fun onScreenOff() {
        sl.brightness.onScreenOff()
        if (!sl.hibernation.enabled) return
        val grace = sl.hibernation.delaySec
        acquireWake(grace * 1000L + 150_000L)
        sweepJob?.cancel()
        sweepJob = scope.launch {
            delay(grace * 1000L)
            try { sl.hibernation.sweep() } catch (_: Throwable) {}
            releaseWake()
        }
    }

    private fun onScreenOn() {
        sl.brightness.onScreenOn()
        sweepJob?.cancel()
        releaseWake()
    }

    private fun acquireWake(ms: Long) {
        releaseWake()
        val pm = getSystemService(PowerManager::class.java) ?: return
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "senzatool:hibernation").apply {
            setReferenceCounted(false)
            acquire(ms)
        }
    }

    private fun releaseWake() {
        try { wake?.takeIf { it.isHeld }?.release() } catch (_: Throwable) {}
        wake = null
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CH, "Senza Toolkit", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Hibernation dan Brightness Fix berjalan di latar belakang"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun startFg() {
        val parts = buildList {
            if (sl.hibernation.enabled) add("Hibernation")
            if (sl.brightness.enabled) add("Brightness Fix")
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("Senza Toolkit aktif")
            .setContentText(if (parts.isEmpty()) "Siap" else parts.joinToString(" · "))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(pi)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) ServiceCompat.startForeground(this, NID, n, FGS_SPECIAL_USE)
            else startForeground(NID, n)
        } catch (_: Throwable) {
            // Dinyalakan dari latar tanpa izin foreground: tetap berjalan sebagai layanan biasa.
        }
    }

    override fun onDestroy() {
        if (registered) {
            try { unregisterReceiver(screenReceiver) } catch (_: Throwable) {}
            registered = false
        }
        if (::sl.isInitialized) sl.brightness.stop()
        sweepJob?.cancel()
        scope.cancel()
        releaseWake()
        super.onDestroy()
    }
}
