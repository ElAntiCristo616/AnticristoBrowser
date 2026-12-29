package com.elanticristo616.browser

import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * v1.2.3 — Estado durable de la transmisión de galería a Roku.
 *
 * La película vive en el servidor HTTP local del teléfono, así que
 * la transmisión NO depende de la pantalla abierta: un servicio en
 * primer plano mantiene vivo el proceso y el servidor aunque Remy
 * se salga de la app. Aquí se guarda lo necesario (tele, sesión,
 * puerto, archivo, título) para reengancharse si Android mata el
 * proceso: se vuelve a levantar el servidor en el mismo puerto con
 * el mismo archivo y se le pregunta al canal receptor cómo va, sin
 * reiniciar la película. Solo «Quitar transmisión» lo termina.
 */
object GalleryPlayback {

    private const val PREFS = "galeria_reproductor"

    data class Saved(
        val ip: String,
        val tvName: String,
        val title: String,
        val session: String,
        val port: Int,
        val filePath: String,
        val displayName: String,
        val mediaKind: String
    )

    /** Marca activa una transmisión de galería recién mandada y
     *  arranca el servicio que la mantiene viva fuera de la app. */
    fun markActive(
        context: Context,
        target: RokuCastTarget,
        media: GalleryCast.LocalMedia
    ) {
        val port = CastSession.server?.listeningPort ?: 8080
        val kind = when {
            media.isPhoto -> "image"
            media.mime.startsWith("audio/") -> "audio"
            else -> "video"
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("ip", target.ip)
            .putString("tv", target.name)
            .putString("title", media.displayName)
            .putString("session", CastSession.receiverSession)
            .putInt("port", port)
            .putString("file", media.file.absolutePath)
            .putString("name", media.displayName)
            .putString("kind", kind)
            .apply()
        CastSession.galleryActive = true
        startService(context)
    }

    fun saved(context: Context): Saved? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ip = p.getString("ip", null) ?: return null
        val session = p.getString("session", null) ?: return null
        val file = p.getString("file", null) ?: return null
        return Saved(
            ip = ip,
            tvName = p.getString("tv", "Roku TV") ?: "Roku TV",
            title = p.getString("title", "Galería") ?: "Galería",
            session = session,
            port = p.getInt("port", 8080),
            filePath = file,
            displayName = p.getString("name", "video") ?: "video",
            mediaKind = p.getString("kind", "video") ?: "video"
        )
    }

    fun hasSaved(context: Context): Boolean = saved(context) != null

    fun clearSaved(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    fun startService(context: Context) {
        val intent = Intent(context, CastForegroundService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            // Si Android no deja arrancar el servicio (p. ej. desde
            // segundo plano), la transmisión sigue igual mientras el
            // proceso viva; al volver se reengancha con tryReattach.
        }
    }

    fun stopService(context: Context) {
        try {
            context.stopService(Intent(context, CastForegroundService::class.java))
        } catch (e: Exception) { }
    }

    /**
     * Reenganche al volver a la app o tras la muerte del proceso.
     * Devuelve true si la tele sigue con el canal receptor y
     * respondió su estado/posición (la película NO se reinicia).
     * False si ya no hay transmisión (y limpia lo guardado).
     */
    suspend fun tryReattach(context: Context): Boolean =
        withContext(Dispatchers.IO) {
            if (CastSession.galleryActive && CastSession.receiver != null) {
                // Proceso vivo: solo refrescar posición/estado.
                try { CastSession.receiver?.positionGet() } catch (e: Exception) { }
                return@withContext true
            }
            val s = saved(context) ?: return@withContext false
            val file = File(s.filePath)
            if (!file.exists()) {
                clearSaved(context)
                return@withContext false
            }
            val client = RokuClient(s.ip)
            // ¿Sigue el canal receptor abierto en la tele?
            val active = try { client.queryActiveApp() } catch (e: Exception) { null }
            if (active?.id != RokuPlayerReceiver.CHANNEL_ID) {
                clearSaved(context)
                return@withContext false
            }
            // Servidor otra vez, mismo puerto y mismo archivo: la
            // URL que la tele ya conoce vuelve a responder.
            val server = try {
                CastSession.ensureServer(s.port)
            } catch (e: Exception) {
                return@withContext false
            }
            server.file = file
            server.displayName = s.displayName
            val wifiIp = MediaServer.wifiIp(context) ?: MediaServer.localIp(context)
                ?: return@withContext false
            CastSession.restoreSession(s.session)
            val receiver = RokuPlayerReceiver(
                client, "http://$wifiIp:${server.listeningPort}", s.session
            )
            CastSession.receiver = receiver
            CastSession.receiverTitle = s.title
            CastSession.rokuIp = s.ip
            CastSession.rokuName = s.tvName
            CastSession.activeTarget = RokuCastTarget(s.ip, s.tvName)
            val before = System.currentTimeMillis()
            try { receiver.deviceConnect() } catch (e: Exception) { }
            try { receiver.positionGet() } catch (e: Exception) { }
            // Esperar el reporte real del canal (estado/posición).
            var waited = 0
            while (waited < 10) {
                if (CastSession.receiverEventAtMs >= before) break
                delay(400)
                waited++
                if (waited == 5) {
                    try { receiver.positionGet() } catch (e: Exception) { }
                }
            }
            val state = CastSession.receiverState
            val alive = CastSession.receiverEventAtMs >= before &&
                state != "stopped" && state != "finished"
            if (!alive) {
                CastSession.receiver = null
                CastSession.galleryActive = false
                clearSaved(context)
                return@withContext false
            }
            CastSession.galleryActive = true
            startService(context)
            true
        }

    /**
     * «Quitar transmisión»: para el canal, manda Home a la Roku,
     * apaga el servidor local y el servicio, y olvida lo guardado.
     * La tele queda vinculada (no se desvincula).
     */
    suspend fun quit(context: Context): CastHelper.CastResult =
        withContext(Dispatchers.IO) {
            val ip = CastSession.rokuIp ?: saved(context)?.ip
            try { CastSession.receiver?.stop() } catch (e: Exception) { }
            if (ip != null) {
                try { RokuClient(ip).keypress("Home") } catch (e: Exception) { }
            }
            clearSaved(context)
            val target = CastSession.activeTarget
            val name = CastSession.rokuName
            CastSession.reset()
            // La tele sigue vinculada para la próxima transmisión.
            CastSession.activeTarget = target
            CastSession.rokuIp = ip
            CastSession.rokuName = name
            stopService(context)
            CastHelper.CastResult(true, "Transmisión quitada.")
        }
}
