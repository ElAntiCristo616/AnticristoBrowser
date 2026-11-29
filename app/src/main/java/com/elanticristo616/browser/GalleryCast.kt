package com.elanticristo616.browser

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * CuteNovna Browser v1.1.8 — GALERÍA: mandar un video o una
 * foto de la galería del teléfono a la tele vinculada.
 *
 * El camino es el servidor HTTP local que ya existía
 * (MediaServer): el archivo se copia al caché de la app (las
 * URIs de la Galería se pueden revocar), se sirve en
 * /media/<nombre> con Range (la tele puede buscar/adelantar) y
 * se manda la URL local al destino elegido:
 *  - Roku: ECP /launch/2213 (Reproductor de Roku) con
 *    contentID=<url-local> y mediaType=movie/song/photo.
 *  - Chromecast / DLNA: la misma URL local como URL de medio
 *    (UniversalCast, como cualquier video directo).
 * La URL local solo existe en la misma Wi-Fi, igual que el
 * servidor actual. Sin permiso de almacenamiento: se usa el
 * selector del sistema (ACTION_OPEN_DOCUMENT) y el intent
 * ACTION_SEND de la Galería.
 */
object GalleryCast {

    /** URI compartida desde la Galería (ACTION_SEND) esperando
     *  tele vinculada. Se consume en el lobby; si pasan 10 min
     *  sin usarse se descarta para no mandar un video viejo por
     *  sorpresa. */
    @Volatile
    private var pendingUri: Uri? = null

    @Volatile
    private var pendingAtMs: Long = 0

    private const val PENDING_TTL_MS = 10 * 60 * 1000L

    fun offerSharedUri(uri: Uri) {
        pendingUri = uri
        pendingAtMs = System.currentTimeMillis()
    }

    fun takePendingUri(): Uri? {
        val uri = pendingUri ?: return null
        pendingUri = null
        if (System.currentTimeMillis() - pendingAtMs > PENDING_TTL_MS) return null
        return uri
    }

    data class LocalMedia(
        val file: File,
        val displayName: String,
        val mime: String,
        val isPhoto: Boolean
    )

    /**
     * Copia la URI de la Galería al caché de la app
     * (cacheDir/galeria, solo queda el último elegido) y
     * devuelve el archivo con su nombre y su MIME. Null si no
     * se pudo leer o no es video/foto/audio.
     */
    suspend fun copyToCache(context: Context, uri: Uri): LocalMedia? =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val rawName = displayName(resolver, uri)
            var mime = resolver.getType(uri) ?: ""
            if (mime.isBlank()) mime = MediaServer.mimeFor(rawName)
            val isPhoto = mime.startsWith("image/")
            val isVideo = mime.startsWith("video/")
            val isAudio = mime.startsWith("audio/")
            if (!isPhoto && !isVideo && !isAudio) return@withContext null
            val name = safeFileName(rawName, mime, isPhoto)
            val dir = File(context.cacheDir, "galeria").apply {
                if (!exists()) mkdirs()
            }
            // Solo queda el último: los anteriores se borran para
            // no llenar el teléfono de copias.
            dir.listFiles()?.forEach {
                try { it.delete() } catch (e: Exception) { }
            }
            val file = File(dir, name)
            try {
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(file).use { out -> input.copyTo(out) }
                } ?: return@withContext null
            } catch (e: Exception) {
                return@withContext null
            }
            if (!file.exists() || file.length() == 0L) return@withContext null
            LocalMedia(file, name, mime, isPhoto)
        }

    /** Nombre de la URI (OpenableColumns) o uno inventado. */
    private fun displayName(
        resolver: android.content.ContentResolver,
        uri: Uri
    ): String {
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        } catch (e: Exception) {
            // Se sigue al nombre inventado
        }
        return ""
    }

    /** Nombre seguro para el caché, con extensión según el MIME
     *  si el nombre no trae una. */
    private fun safeFileName(rawName: String, mime: String, isPhoto: Boolean): String {
        val ext = when (mime) {
            "video/mp4", "video/mpeg" -> "mp4"
            "video/quicktime" -> "mov"
            "video/x-matroska" -> "mkv"
            "video/webm" -> "webm"
            "video/x-msvideo" -> "avi"
            "audio/mpeg" -> "mp3"
            "audio/mp4" -> "m4a"
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> if (isPhoto) "jpg" else "mp4"
        }
        val base = rawName.ifBlank {
            (if (isPhoto) "foto" else "video") + "_" + System.currentTimeMillis()
        }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if ('.' in base.substringAfterLast('/')) base else "$base.$ext"
    }

    /**
     * Sirve el archivo en el servidor local y lo manda al
     * destino elegido con la URL local. El destino ya debe estar
     * como tele activa (lo pone quien llama, como en el lobby).
     */
    suspend fun castLocal(
        context: Context,
        target: CastTarget,
        media: LocalMedia
    ): CastHelper.CastResult {
        val server = try {
            CastSession.ensureServer()
        } catch (e: Exception) {
            return CastHelper.CastResult(
                false,
                "No pude levantar el servidor local para hablar con la tele."
            )
        }
        server.file = media.file
        server.displayName = media.displayName
        val url = server.mediaUrl(context)
            ?: return CastHelper.CastResult(
                false,
                "No encontré la IP de tu Wi-Fi. Revisa que estés conectado al Wi-Fi."
            )
        if (target is RokuCastTarget) {
            return castLocalToRoku(target, url, media)
        }
        val fmt = if (media.mime == "audio/mpeg") "mp3" else "mp4"
        return try {
            target.castVideo(context, url, media.displayName, fmt, null)
        } catch (e: Exception) {
            CastHelper.CastResult(
                false,
                "No se pudo mandar el video: ${e.message}"
            )
        }
    }

    /** Roku: Reproductor de Roku (canal 2213) por ECP con la URL
     *  local y su mediaType (movie/song/photo). */
    private suspend fun castLocalToRoku(
        target: RokuCastTarget,
        url: String,
        media: LocalMedia
    ): CastHelper.CastResult {
        val client = RokuClient(target.ip)
        val check = try {
            client.checkReachable()
        } catch (e: Exception) {
            null
        }
        if (check != null && !check.reachable) {
            return CastHelper.CastResult(
                false,
                "La tele no respondió en esa IP (${check.detalle()}). " +
                    "Revisa que esté prendida y en el mismo Wi-Fi."
            )
        }
        val mediaType = MediaServer.mediaTypeFor(media.file.name)
        val code = try {
            client.launchCode("2213", url, mediaType)
        } catch (e: RokuException) {
            return CastHelper.CastResult(false, CastHelper.motivoDe(e))
        }
        if (code !in 200..299) {
            return CastHelper.CastResult(
                false,
                if (code == 404) {
                    "El Reproductor de Roku no está instalado en la tele. " +
                        "Búscalo gratis en la tienda de Roku (Streaming Channels)."
                } else {
                    "No pude abrir el Reproductor de Roku en la tele (código $code)."
                }
            )
        }
        // En este camino no hay canal receptor: se olvida el
        // anterior para que el reproductor no mande comandos a
        // una sesión vieja.
        CastSession.receiver = null
        CastSession.receiverState = null
        CastSession.receiverPosition = -1.0
        CastSession.receiverDuration = -1.0
        return CastHelper.CastResult(
            true,
            "Mandando «${media.displayName.take(60)}» a la tele…"
        )
    }
}
