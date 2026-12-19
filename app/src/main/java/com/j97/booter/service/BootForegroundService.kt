package com.j97.booter.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.j97.booter.J97BooterApp
import com.j97.booter.MainActivity
import com.j97.booter.R
import com.j97.booter.model.UiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the process alive with a PARTIAL_WAKE_LOCK and a dataSync foreground
 * notification during a boot attempt. Stops itself when the state machine
 * reaches a terminal state.
 */
class BootForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as J97BooterApp
        val initial = app.orchestrator.ui.value
        startForegroundCompat(initial)

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "J97Booter:boot").apply {
            setReferenceCounted(false)
            acquire(60 * 60 * 1000L)
        }

        scope.launch {
            app.orchestrator.ui.collect { state ->
                if (state.bootState.isTerminal) {
                    ServiceCompat.stopForeground(
                        this@BootForegroundService,
                        ServiceCompat.STOP_FOREGROUND_REMOVE
                    )
                    stopSelf()
                } else {
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.notify(NOTIF_ID, buildNotification(state))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.release()
        wakeLock = null
        super.onDestroy()
    }

    private fun startForegroundCompat(state: UiState) {
        val notification = buildNotification(state)
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private fun buildNotification(state: UiState): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = "J97 Booter • ${state.bootState.title}"
        val text = buildString {
            append(state.stageMessage.ifBlank { "Postęp ${state.progress}%" })
            if (state.bootState.isRunning) append(" • ${state.progress}%")
        }
        return NotificationCompat.Builder(this, J97BooterApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_j97)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(state.bootState.isRunning)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, state.progress.coerceIn(0, 100), false)
            .build()
    }

    companion object {
        const val NOTIF_ID = 1001

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, BootForegroundService::class.java)
            )
        }
    }
}
