package com.elanticristo616.browser

import java.net.URLEncoder

/**
 * Habla con el canal propio «CuteNovna Player» de la tele
 * (roku-channel/ en este repo, instalado en modo desarrollador;
 * su id ECP es "dev"). Desde v1.2.4 ya no se depende de ningún
 * canal de terceros: el anterior bloqueó la transmisión el
 * 2026-12-29 con aviso de aplicación falsa.
 *
 * Cómo funciona:
 *  - Se lanza por ECP con el video:
 *    POST :8060/launch/dev?url=...&title=...&format=hls|mp4&callback=...
 *  - Comandos en vivo por ECP: POST :8060/input?cmd=<cmd>&callback=<url>&...
 *    (pause, resume, stop, positionSet exacto, positionGet)
 *  - El canal reproduce el video directo y reporta su estado con
 *    POST JSON a <callback>/<evento> (state, position, deviceInfo).
 */
class RokuPlayerReceiver(
    private val client: RokuClient,
    callbackBase: String,
    sessionId: String
) {
    companion object {
        /** Id ECP del canal propio instalado en modo desarrollador. */
        const val CHANNEL_ID = "dev"
    }

    /** URL a la que el canal reporta su estado: http://<ip-wifi>:<puerto>/remote_playback/<sesion> */
    private val callback = "$callbackBase/remote_playback/$sessionId"

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** Abre el canal propio en la tele. Devuelve el código HTTP. */
    suspend fun launch(): Int = client.launchCode(CHANNEL_ID)

    /** Lanza el canal propio ya con el video:
     *  POST :8060/launch/dev?url=&title=&format=&callback=&ua=&ref=&ori=
     *  Si el canal ya estaba abierto, Roku le entrega los parámetros
     *  como evento de entrada (supports_input_launch). */
    suspend fun launchWithVideo(
        url: String,
        title: String,
        media: String = "video",
        fmt: String = "mp4",
        headers: Map<String, String>? = null
    ): Int {
        val q = StringBuilder()
        q.append("url=").append(enc(url))
        q.append("&title=").append(enc(title))
        q.append("&format=").append(enc(fmt))
        q.append("&media=").append(enc(media))
        q.append("&callback=").append(enc(callback))
        if (!headers.isNullOrEmpty()) {
            headers["User-Agent"]?.let { q.append("&ua=").append(enc(it)) }
            headers["Referer"]?.let { q.append("&ref=").append(enc(it)) }
            headers["Origin"]?.let { q.append("&ori=").append(enc(it)) }
        }
        return client.launchQueryCode(CHANNEL_ID, q.toString())
    }

    /** Saluda al canal y le dice dónde reportar su estado. */
    suspend fun deviceConnect(): Int =
        client.postInputCode(
            "cmd=deviceConnect" +
                "&welcomeMessage=${enc("CuteNovna Browser")}" +
                "&callback=${enc(callback)}"
        )

    /** Manda reproducir un video. fmt: mp4 | hls | dash | mp3. media: video | audio | image. */
    suspend fun play(
        url: String,
        title: String,
        media: String = "video",
        fmt: String = "mp4",
        pos: Int = 0,
        headers: Map<String, String>? = null
    ): Int {
        val q = StringBuilder("cmd=play&callback=${enc(callback)}")
        q.append("&url=").append(enc(url))
        q.append("&pos=").append(pos)
        q.append("&tit=").append(enc(title))
        q.append("&media=").append(enc(media))
        q.append("&fmt=").append(enc(fmt))
        if (!headers.isNullOrEmpty()) {
            // Parámetros sueltos del protocolo (ua/ref/ori) ADEMÁS del
            // JSON hdr: algunos receptores solo miran unos u otros, y
            // sin estos headers el video falla con error 0 en páginas
            // que los exigen (p. ej. HLS con Referer).
            headers["User-Agent"]?.let { q.append("&ua=").append(enc(it)) }
            headers["Referer"]?.let { q.append("&ref=").append(enc(it)) }
            headers["Origin"]?.let { q.append("&ori=").append(enc(it)) }
            val hdrJson = headers.entries.joinToString(",", "{", "}") { (k, v) ->
                "\"${k.replace("\"", "")}\":\"${v.replace("\"", "")}\""
            }
            q.append("&hdr=").append(enc(hdrJson))
        }
        return client.postInputCode(q.toString())
    }

    /** Pausa lo que está sonando en el canal. */
    suspend fun pause(): Int =
        client.postInputCode("cmd=pause&callback=${enc(callback)}")

    /** Reanuda lo que estaba en pausa. */
    suspend fun resume(): Int =
        client.postInputCode("cmd=resume&callback=${enc(callback)}")

    /** Para la reproducción y cierra el video. */
    suspend fun stop(): Int =
        client.postInputCode("cmd=stop&callback=${enc(callback)}")

    /** Pide al canal que reporte su posición (llega por el callback). */
    suspend fun positionGet(): Int =
        client.postInputCode("cmd=positionGet&callback=${enc(callback)}")

    /** Salta a una posición en segundos. */
    suspend fun positionSet(pos: Int): Int =
        client.postInputCode("cmd=positionSet&position=$pos&callback=${enc(callback)}")
}
