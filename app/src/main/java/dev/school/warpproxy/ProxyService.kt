package dev.school.warpproxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Foreground Service (dataSync). Это НЕ VpnService — просто держит процесс живым. */
class ProxyService : Service() {
    companion object {
        const val ACTION_STOP = "dev.school.warpproxy.STOP"
        private const val CHANNEL = "proxy"
        private const val NOTIF_ID = 1
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private lateinit var store: SecureStore
    private lateinit var engine: UsqueEngine

    override fun onCreate() {
        super.onCreate()
        store = SecureStore(this)
        engine = UsqueEngine(this, store)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "WARP прокси", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { shutdown(); return START_NOT_STICKY }
        ServiceCompat.startForeground(
            this, NOTIF_ID, notification("Запуск…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        job?.cancel()
        job = scope.launch { runProxy() }
        return START_STICKY
    }

    private suspend fun runProxy() {
        val s = store.settings()
        ProxyState.status.value = Status.Starting
        try {
            if (!engine.registered()) engine.register()
            engine.start(s)
            delay(1500)
            while (scope.isActive) {
                if (!engine.alive()) {
                    error("ядро остановилось: " + (ProxyState.log.value.lastOrNull() ?: "нет вывода"))
                }
                val ms = Probe.socks5(s)
                ProxyState.status.value = Status.Running(ms)
                notify(
                    if (ms != null) "127.0.0.1:${s.socksPort} · ${ms} мс"
                    else "127.0.0.1:${s.socksPort} · туннель поднимается…"
                )
                delay(10_000)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProxyState.status.value = Status.Error(e.message ?: e.toString())
            engine.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun shutdown() {
        job?.cancel()
        engine.stop()
        ProxyState.status.value = Status.Stopped
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 0, Intent(this, ProxyService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("WARP прокси")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "Стоп", stop)
            .setOngoing(true)
            .build()
    }

    private fun notify(text: String) =
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text))

    override fun onDestroy() {
        scope.cancel()
        engine.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
