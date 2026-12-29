package com.elanticristo616.browser

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * El flujo completo de transmitir al canal receptor, usado por la
 * pantalla de transmitir (navegador):
 *  1) levanta el servidor local (para el callback de estado),
 *  2) lanza el canal propio CuteNovna Player ya con el video,
 *  3) lo saluda (deviceConnect) y le manda el video (play).
 * Los errores llevan el motivo real en español, nunca un genérico.
 *
 * Dos cosas SIEMPRE al transmitir:
 *  - se mandan los headers del video (User-Agent, Referer, Origin)
 *    para que el receptor no falle con error 0 en páginas que los exigen;
 *  - el navegador pausa su video local antes de mandar (lo hace la
 *    actividad que llama, antes de llamar aquí).
 */
object CastHelper {

    data class CastResult(val ok: Boolean, val message: String)

    /** Manda una URL directa de video al canal receptor.
     *  url: el video (mp4, m3u8 o mpd). fmt: mp4 | hls | dash | mp3.
     *  headers: User-Agent / Referer / Origin del video (se mandan
     *  siempre que se conozcan). */
    suspend fun castUrl(
        context: Context,
        client: RokuClient,
        url: String,
        title: String,
        media: String = "video",
        fmt: String = "mp4",
        headers: Map<String, String>? = null
    ): CastResult = withContext(Dispatchers.IO) {
        // v1.0.2: al transmitir se reintenta la conexión con la tele
        // en ese momento (checkReachable: 10 s, hasta 3 intentos,
        // cualquier HTTP vale). Si la tele ya responde, se sigue; si
        // sigue sin responder, se dice el motivo real en español.
        val check = try {
            client.checkReachable()
        } catch (e: Exception) {
            null
        }
        if (check != null && !check.reachable) {
            return@withContext CastResult(
                false,
                "La tele no respondió en esa IP (${check.detalle()}). " +
                    "Revisa que esté prendida y en el mismo Wi-Fi."
            )
        }
        val server = try {
            CastSession.ensureServer()
        } catch (e: Exception) {
            return@withContext CastResult(
                false,
                "No pude levantar el servidor local para hablar con la tele."
            )
        }
        val wifiIp = MediaServer.wifiIp(context) ?: MediaServer.localIp(context)
            ?: return@withContext CastResult(
                false,
                "No encontré la IP de tu Wi-Fi. Revisa que estés conectado al Wi-Fi."
            )
        val callbackBase = "http://$wifiIp:${server.listeningPort}"
        val session = CastSession.newSessionId()
        val receiver = RokuPlayerReceiver(client, callbackBase, session)

        // Las URLs de yt-dlp pueden ser larguísimas y el canal solo
        // acepta unas 3000 letras: si se pasa, la tele baja el video
        // por una redirección corta de nuestro servidor local.
        val sendUrl = if (url.length > 2800) {
            server.redirectUrl(context, session, url) ?: url
        } else {
            url
        }
        // Defensa: una URL .m3u8/.mpd manda sobre el fmt declarado.
        // Twitch reporta ext=mp4 con protocolo HLS; mandarlo como
        // mp4 da error -5 «malformed data» en Roku (2026-12-29).
        val realFmt = when {
            url.contains(".m3u8") -> "hls"
            url.contains(".mpd") -> "dash"
            else -> fmt
        }

        CastSession.receiverDeviceInfo = null
        CastSession.receiverState = null
        val launchCode = try {
            receiver.launchWithVideo(sendUrl, title, media, realFmt, headers)
        } catch (e: RokuException) {
            return@withContext CastResult(false, motivoDe(e))
        }
        if (launchCode !in 200..299) {
            return@withContext if (launchCode == 404) {
                CastResult(
                    false,
                    "El canal propio CuteNovna Player no está instalado en la tele. " +
                        "Instálalo una vez en modo desarrollador con el archivo " +
                        "CuteNovnaPlayer-Roku.zip y vuelve a intentar."
                )
            } else {
                CastResult(
                    false,
                    "No pude abrir CuteNovna Player en la tele (código $launchCode)."
                )
            }
        }

        // Esperar a que el canal propio esté activo y salude
        // (deviceInfo) o ya reporte estado: el video ya va en los
        // parámetros de lanzamiento, no se manda play otra vez
        // para no reiniciar la carga.
        var greeted = false
        var activeTries = 0
        while (activeTries < 20 && !greeted) {
            val active = try { client.queryActiveApp() } catch (e: Exception) { null }
            if (active?.id == RokuPlayerReceiver.CHANNEL_ID) {
                try { receiver.deviceConnect() } catch (e: Exception) { }
                var waited = 0
                while (waited < 6) {
                    if (CastSession.receiverDeviceInfo != null ||
                        CastSession.receiverState != null
                    ) {
                        greeted = true
                        break
                    }
                    kotlinx.coroutines.delay(500)
                    waited++
                }
                break
            }
            kotlinx.coroutines.delay(500)
            activeTries++
        }
        val yaReproduciendo = CastSession.receiverState == "buffering" ||
            CastSession.receiverState == "playing"
        if (!yaReproduciendo) {
            // El saludo deviceInfo NO prueba que el video del
            // lanzamiento haya llegado (2026-12-29: lobby mudo en
            // la tele y «Mandando…» en el teléfono). Si el canal
            // no reportó buffering/playing, se manda play por
            // /input sí o sí.
            val playCode = try {
                receiver.play(sendUrl, title, media, realFmt, headers = headers)
            } catch (e: RokuException) {
                return@withContext CastResult(false, motivoDe(e))
            }
            if (playCode !in 200..299) {
                return@withContext CastResult(
                    false,
                    "CuteNovna Player respondió $playCode y no quiso el video."
                )
            }
        }
        CastSession.receiver = receiver
        CastSession.receiverTitle = title
        CastSession.receiverState = "buffering"
        CastSession.receiverPosition = -1.0
        CastSession.receiverDuration = -1.0
        CastResult(true, "Mandando «${title.take(60)}» a la tele…")
    }

    /** Pega un enlace (YouTube, TikTok, X, Instagram, Facebook…),
     *  saca el video directo con yt-dlp en la calidad elegida
     *  (por defecto la más alta) y lo manda al canal receptor.
     *  onProgress avisa en qué paso va («Extrayendo video…»).
     *  v1.2.0: onIncompatible se llama si yt-dlp reporta un códec
     *  que la tele no reproduce (HEVC/VP9/AV1/Opus): si devuelve
     *  false, no se manda nada. Si es null, se manda como antes. */
    suspend fun castLink(
        context: Context,
        client: RokuClient,
        link: String,
        height: Int? = null,
        headers: Map<String, String>? = null,
        onProgress: (String) -> Unit = {},
        onIncompatible: (suspend (VideoCodec.CodecInfo) -> Boolean)? = null
    ): CastResult {
        val video = try {
            onProgress("Extrayendo video…")
            YtDlpExtractor.extract(context, link, height)
        } catch (e: YtDlpExtractor.YtDlpException) {
            return CastResult(false, e.message ?: "No pude sacar el video de ese enlace.")
        } catch (e: Exception) {
            return CastResult(
                false,
                "No pude sacar el video de ese enlace (${e.message?.take(100) ?: "error"})."
            )
        }
        if (onIncompatible != null) {
            val info = VideoCodec.fromYtDlp(video.vcodec, video.acodec)
            if (info != null && !info.compatible) {
                val seguir = try {
                    onIncompatible(info)
                } catch (e: Exception) {
                    true
                }
                if (!seguir) {
                    return CastResult(false, "Cancelado: el video no se mandó a la tele.")
                }
            }
        }
        onProgress("Mandando «${video.title.take(50)}» a la tele…")
        return castUrl(context, client, video.url, video.title, "video", video.fmt, headers)
    }

    /** Salta a una posición exacta (s) en lo que se transmite.
     *  1) protocolo del canal (positionSet): salto exacto, es lo que
     *  alimenta la barra de progreso. 2) si el canal no lo acepta,
     *  tecla ECP Fwd/Rew: el reproductor de Roku salta ~10 s.
     *  OJO: solo se puede comprobar en la tele real; si el canal
     *  El canal propio obedece positionSet (seek exacto). */
    suspend fun receiverSeekTo(posSeconds: Int): CastResult {
        val receiver = CastSession.receiver
            ?: return CastResult(false, "Nada transmitiendo ahora.")
        return try {
            val code = receiver.positionSet(posSeconds.coerceAtLeast(0))
            if (code in 200..299) {
                try { receiver.positionGet() } catch (e: Exception) { }
                CastResult(true, "Saltando a ${fmtTime(posSeconds.toDouble())}…")
            } else {
                CastResult(false, "El canal receptor respondió $code.")
            }
        } catch (e: RokuException) {
            CastResult(false, motivoDe(e))
        }
    }

    /** Salta ±segundos desde la última posición que reportó el canal
     *  (eventos «position» del callback). Si aún no hay posición, se
     *  salta desde 0. Con client se intenta el respaldo ECP Fwd/Rew. */
    suspend fun receiverSeek(client: RokuClient?, deltaSeconds: Int): CastResult {
        val receiver = CastSession.receiver
            ?: return CastResult(false, "Nada transmitiendo ahora.")
        val pos = CastSession.receiverPosition.takeIf { it >= 0 } ?: 0.0
        val dur = CastSession.receiverDuration
        var target = (pos + deltaSeconds).coerceAtLeast(0.0)
        if (dur > 0) target = target.coerceAtMost(dur)
        try {
            val code = receiver.positionSet(target.toInt())
            if (code in 200..299) {
                try { receiver.positionGet() } catch (e: Exception) { }
                return CastResult(
                    true,
                    if (deltaSeconds >= 0) "Adelantando 10 s…" else "Retrocediendo 10 s…"
                )
            }
        } catch (e: Exception) {
            // Se prueba el respaldo ECP
        }
        if (client != null) {
            val ok = try {
                client.keypress(if (deltaSeconds >= 0) "Fwd" else "Rew")
            } catch (e: Exception) {
                false
            }
            if (ok) {
                return CastResult(
                    true,
                    if (deltaSeconds >= 0) "Adelantando 10 s…" else "Retrocediendo 10 s…"
                )
            }
        }
        return CastResult(false, "La tele no respondió al salto.")
    }

    /** Pausa / reanuda / para lo que se está transmitiendo. */
    suspend fun receiverCommand(cmd: String): CastResult {
        val receiver = CastSession.receiver
            ?: return CastResult(false, "Nada transmitiendo ahora.")
        return try {
            val code = when (cmd) {
                "pause" -> receiver.pause()
                "resume" -> receiver.resume()
                "stop" -> receiver.stop()
                else -> return CastResult(false, "Comando desconocido.")
            }
            if (code in 200..299) {
                CastResult(
                    true,
                    when (cmd) {
                        "pause" -> "En pausa en la tele."
                        "resume" -> "Siguiendo en la tele."
                        else -> "Parado en la tele."
                    }
                )
            } else {
                CastResult(false, "El canal receptor respondió $code.")
            }
        } catch (e: RokuException) {
            CastResult(false, motivoDe(e))
        }
    }

    /** Traduce un reporte del canal receptor a texto en español.
     *  Devuelve null si el evento no trae nada que mostrar. */
    fun describeReceiverEvent(event: String, body: String): String? {
        return try {
            val json = JSONObject(body)
            when (event) {
                "state" -> {
                    val state = json.optString("state", "")
                    val err = json.optString("errorcode", "")
                    val httpErr = json.optString("httperror", "")
                    CastSession.receiverState = state.ifBlank { null }
                    when {
                        err.isNotBlank() ->
                            "La tele marcó error $err" +
                                (if (httpErr.isNotBlank()) " (HTTP $httpErr)" else "") +
                                ". Ese video no lo pudo reproducir."
                        state == "buffering" -> "Cargando video en la tele…"
                        state == "playing" -> "Reproduciendo en la tele."
                        state == "paused" -> "En pausa en la tele."
                        state == "stopped" -> "Se detuvo en la tele."
                        state == "finished" -> "Terminó el video en la tele."
                        else -> null
                    }
                }
                "position" -> {
                    val pos = json.optDouble("position", -1.0)
                    val dur = json.optDouble("duration", -1.0)
                    if (pos >= 0) CastSession.receiverPosition = pos
                    if (dur > 0) CastSession.receiverDuration = dur
                    if (pos >= 0 && dur > 0) {
                        "Reproduciendo en la tele — ${fmtTime(pos)} / ${fmtTime(dur)}"
                    } else {
                        null
                    }
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** m:ss para mostrar duraciones y posiciones. */
    fun fmtTime(seconds: Double): String {
        val total = seconds.toInt().coerceAtLeast(0)
        val m = total / 60
        val s = total % 60
        return "%d:%02d".format(m, s)
    }

    /** Motivo en español de un error hablando con la tele. */
    fun motivoDe(e: RokuException): String = when {
        e.timedOut -> "No se pudo conectar: tiempo agotado."
        e.code == 404 -> "La tele respondió 404: eso no está instalado en la tele."
        e.code == 403 -> "La tele respondió 403: revisa Control por apps móviles en Activado."
        e.code > 0 -> "La tele respondió ${e.code}."
        else -> "No se pudo conectar con la tele. Revisa que esté prendida y en el mismo Wi-Fi."
    }
}
