package com.elanticristo616.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * v1.2.3 — Mantiene viva la transmisión de galería aunque Remy se
 * salga de la app: el teléfono es el servidor de la película, así
 * que este servicio en primer plano evita que Android mate el
 * proceso (y con él el servidor local). La notificación abre el
 * reproductor y trae Pausar/Reanudar y Quitar transmisión.
 * START_STICKY: si Android lo mata igual, al renacer intenta
 * reengancharse a lo que siga sonando en la tele.
 */
class CastForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID, notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }
        when (intent?.action) {
            ACTION_TOGGLE -> scope.launch {
                val paused = CastSession.receiverState == "paused"
                CastHelper.receiverCommand(if (paused) "resume" else "pause")
                refreshNotification()
            }
            ACTION_QUIT -> scope.launch {
                GalleryPlayback.quit(this@CastForegroundService)
                stopSelf()
            }
            else -> {
                // Arranque normal o renacimiento tras muerte del
                // proceso: si no hay receptor en memoria, reenganchar.
                if (CastSession.receiver == null) {
                    scope.launch {
                        val ok = GalleryPlayback.tryReattach(this@CastForegroundService)
                        if (!ok) stopSelf() else refreshNotification()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun refreshNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        try { nm?.notify(NOTIF_ID, buildNotification()) } catch (e: Exception) { }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Transmisión a la tele",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Mantiene la película de tu galería sonando en la tele"
                }
            )
        }
    }

    private fun buildNotification(): Notification {
        val title = CastSession.receiverTitle
            ?: GalleryPlayback.saved(this)?.title
            ?: "Transmitiendo a la tele"
        val tv = CastSession.rokuName ?: GalleryPlayback.saved(this)?.tvName ?: "Roku TV"
        val paused = CastSession.receiverState == "paused"
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, GalleryPlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun actionPending(action: String, code: Int): PendingIntent =
            PendingIntent.getService(
                this, code,
                Intent(this, CastForegroundService::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tv)
            .setContentTitle(title)
            .setContentText(
                if (paused) "En pausa en $tv" else "Reproduciendo en $tv"
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(
                if (paused) R.drawable.ic_play else R.drawable.ic_pause,
                if (paused) "Reanudar" else "Pausar",
                actionPending(ACTION_TOGGLE, 1)
            )
            .addAction(
                R.drawable.ic_cast,
                "Quitar transmisión",
                actionPending(ACTION_QUIT, 2)
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "transmision_galeria"
        private const val NOTIF_ID = 1203
        const val ACTION_TOGGLE = "com.elanticristo616.browser.TOGGLE_GALLERY"
        const val ACTION_QUIT = "com.elanticristo616.browser.QUIT_GALLERY"
    }
}
