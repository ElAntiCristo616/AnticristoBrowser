package com.elanticristo616.browser

import java.util.UUID

/**
 * Estado compartido entre la puerta, el portal y el navegador:
 * la tele conectada, el servidor HTTP local (uno solo por proceso)
 * y el canal receptor con el que se está transmitiendo.
 */
object CastSession {

    /** IP de la tele conectada, o null si no hay. */
    var rokuIp: String? = null

    /** Nombre de la tele conectada. */
    var rokuName: String? = null

    /** Tele vinculada ahora mismo, sea Roku, Chromecast o DLNA
     *  (v1.1.0: transmisión universal). */
    var activeTarget: CastTarget? = null

    /** Aviso visible en el portal cuando se entró aunque la tele no
     *  respondió al chequeo (v1.0.2: la puerta ya no bloquea la
     *  entrada). Null si la tele sí respondió. */
    var tvWarning: String? = null

    /** Servidor HTTP local compartido (sirve archivos y recibe los
     *  reportes de estado del canal receptor). */
    var server: MediaServer? = null

    /** Canal receptor con el que se está transmitiendo ahora mismo. */
    var receiver: WvcReceiver? = null

    /** Título de lo que se está transmitiendo (para la barra del
     *  navegador cuando se mandó desde el lobby, p. ej. Galería). */
    var receiverTitle: String? = null

    /** Sesión actual del receptor (cambia con cada transmisión). */
    var receiverSession: String = newSessionId()
        private set

    /** Último estado que reportó el canal (playing, paused, error...). */
    @Volatile
    var receiverState: String? = null

    /** Última posición (s) y duración (s) que reportó el canal con
     *  sus eventos «position» (v1.0.4: la barra de progreso y los
     *  saltos de ±10 s se calculan desde aquí). -1 = sin dato. */
    @Volatile
    var receiverPosition: Double = -1.0

    @Volatile
    var receiverDuration: Double = -1.0

    /** Último deviceInfo que reportó el canal (llega al saludarlo con
     *  deviceConnect). Sirve para saber que el canal reconoció al
     *  teléfono: sin este saludo el canal muestra su aviso de
     *  «aplicación falsa / actualiza Web Video Caster». */
    @Volatile
    var receiverDeviceInfo: String? = null

    /** Se avisa (en el hilo de red del servidor) cuando el canal
     *  receptor reporta algo: (evento, cuerpo JSON). La actividad en
     *  pantalla lo pone aquí en onResume y lo quita en onPause. */
    var onReceiverEvent: ((event: String, body: String) -> Unit)? = null

    /** v1.2.3: hay una película/audio de galería transmitiéndose a
     *  Roku con reproductor propio. Mientras sea true, salir de la
     *  app o cerrar pantallas NO apaga el servidor ni la tele: solo
     *  el botón «Quitar transmisión» lo termina. */
    @Volatile
    var galleryActive: Boolean = false

    /** Último reporte del canal (ms). Sirve para saber si al volver
     *  a la app la tele sigue viva y respondiendo. */
    @Volatile
    var receiverEventAtMs: Long = 0L

    /** Restaura la sesión guardada al reengancharse tras la muerte
     *  del proceso (v1.2.3). */
    fun restoreSession(session: String) {
        if (session.isNotBlank()) receiverSession = session
    }

    /** Genera una sesión nueva para la próxima transmisión. */
    fun newSessionId(): String {
        receiverSession = UUID.randomUUID().toString().replace("-", "").take(12)
        return receiverSession
    }

    /** Levanta el servidor local (puertos 8080-8090) si no está arriba,
     *  y le conecta el reporte de estado del canal receptor. */
    fun ensureServer(preferredPort: Int = 8080): MediaServer {
        server?.let { return it }
        // Al reengancharse se intenta primero el puerto guardado:
        // la tele ya conoce esa URL y puede seguir bajando el archivo.
        val ports = (listOf(preferredPort) + (8080..8090).toList()).distinct()
        var lastError: Exception? = null
        for (port in ports) {
            try {
                val srv = MediaServer(port)
                srv.onReceiverEvent = { session, event, body ->
                    // Solo valen los reportes de la sesión actual
                    if (session == receiverSession) {
                        receiverEventAtMs = System.currentTimeMillis()
                        if (event == "deviceInfo") receiverDeviceInfo = body
                        // El estado se actualiza siempre, esté o no
                        // una pantalla escuchando (v1.2.3: al volver
                        // a la app el reproductor ya sabe cómo va).
                        try { CastHelper.describeReceiverEvent(event, body) } catch (e: Exception) { }
                        onReceiverEvent?.invoke(event, body)
                    }
                }
                srv.start()
                server = srv
                return srv
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("No se pudo levantar el servidor local")
    }

    /** Apaga el servidor y olvida el receptor y la tele vinculada. */
    fun reset() {
        try { server?.stop() } catch (e: Exception) { }
        server = null
        receiver = null
        receiverState = null
        receiverDeviceInfo = null
        receiverPosition = -1.0
        receiverDuration = -1.0
        activeTarget = null
        galleryActive = false
        receiverTitle = null
    }
}
