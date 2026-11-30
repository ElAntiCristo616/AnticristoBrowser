package com.elanticristo616.browser

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File

/**
 * CuteNovna Browser v1.2.0 — DETECCIÓN DE CÓDEC.
 *
 * El problema: un MP4 es solo el contenedor. El video de adentro
 * puede ser HEVC (H.265), VP9 o AV1 y el audio Opus, y la tele
 * (canal receptor WVC 259656 en Roku) solo reproduce video H.264
 * con audio AAC/MP3. Antes la app mandaba el video sin revisar y
 * la tele lo rechazaba sin decir por qué (caso real de Remy:
 * MP4 de Vimeo, 20 min, 241 MB, ~480p, que sí se ve en la galería
 * del teléfono pero no en la tele).
 *
 * Esto NO transcodifica nada: solo detecta el códec y avisa.
 * La lógica pura (MIME/códec → compatible) no usa el framework
 * de Android y se prueba con unit tests; solo `detectFile` usa
 * MediaExtractor y corre en Dispatchers.IO.
 */
object VideoCodec {

    /** Posición del átomo `moov` (el índice del MP4) respecto a
     *  `mdat` (los datos de video): si va al FINAL, el reproductor
     *  tiene que pedir el final del archivo antes de empezar (por
     *  eso importan los rangos de sufijo del servidor local). */
    enum class MoovPosition { INICIO, FINAL }

    /** Códecs de un video: MIMEs reales y nombres para mostrar. */
    data class CodecInfo(
        val videoMime: String?,
        val audioMime: String?,
        val videoName: String,
        val audioName: String,
        val compatible: Boolean,
        /** Dónde va el índice `moov` (solo archivos locales). */
        val moovPosition: MoovPosition? = null
    ) {
        /** «Video: H.264 • Audio: AAC» (sin audio: «Video: H.264»).
         *  Con índice conocido: «… • Índice: final/inicio». */
        fun describe(): String {
            val base = if (audioMime == null) "Video: $videoName"
            else "Video: $videoName • Audio: $audioName"
            return when (moovPosition) {
                MoovPosition.INICIO -> "$base • Índice: inicio"
                MoovPosition.FINAL -> "$base • Índice: final"
                null -> base
            }
        }

        /** El códec que la tele no soporta («HEVC», «VP9», «Opus»…),
         *  o null si es compatible. */
        fun incompatibleName(): String? = when {
            !isVideoCompatible(videoMime) -> videoName
            !isAudioCompatible(audioMime) -> audioName
            else -> null
        }
    }

    /** Nombre legible de un MIME de video de MediaExtractor/yt-dlp. */
    fun videoName(mime: String?): String = when (mime?.lowercase()) {
        "video/avc" -> "H.264"
        "video/hevc" -> "HEVC (H.265)"
        "video/x-vnd-on2-vp9" -> "VP9"
        "video/av01" -> "AV1"
        "video/mp4v-es" -> "MPEG-4"
        "video/x-vnd-on2-vp8" -> "VP8"
        "video/3gpp", "video/3gpp2" -> "H.263"
        null -> "sin video"
        else -> mime.removePrefix("video/")
            .removePrefix("x-vnd-on2-").uppercase()
    }

    /** Nombre legible de un MIME de audio de MediaExtractor/yt-dlp. */
    fun audioName(mime: String?): String = when (mime?.lowercase()) {
        "audio/mp4a-latm" -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/ac3" -> "Dolby (AC3)"
        "audio/eac3" -> "Dolby (E-AC3)"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/raw", "audio/x-wav", "audio/wav" -> "WAV"
        null -> "sin audio"
        else -> mime.removePrefix("audio/").uppercase()
    }

    /** MIMEs de video que MediaExtractor/yt-dlp pueden devolver. */
    private val KNOWN_VIDEO = setOf(
        "video/avc", "video/hevc", "video/x-vnd-on2-vp9", "video/av01",
        "video/mp4v-es", "video/x-vnd-on2-vp8", "video/3gpp", "video/3gpp2"
    )

    /** MIMEs de audio que MediaExtractor/yt-dlp pueden devolver. */
    private val KNOWN_AUDIO = setOf(
        "audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3",
        "audio/opus", "audio/vorbis", "audio/flac",
        "audio/raw", "audio/x-wav", "audio/wav"
    )

    /** La tele (Roku/WVC) solo reproduce H.264. Sin track de video
     *  (solo audio) no hay nada que objetar. Un códec desconocido
     *  NO se bloquea: se manda como antes. */
    fun isVideoCompatible(mime: String?): Boolean {
        val m = mime?.lowercase() ?: return true
        if (m !in KNOWN_VIDEO) return true
        return m == "video/avc"
    }

    /** Audio compatible: AAC, MP3 y Dolby (AC3/E-AC3). Sin track de
     *  audio (video mudo) no hay nada que objetar. Un códec
     *  desconocido NO se bloquea. */
    fun isAudioCompatible(mime: String?): Boolean {
        val m = mime?.lowercase() ?: return true
        if (m !in KNOWN_AUDIO) return true
        return m in setOf("audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3")
    }

    /** Evalúa un par video/audio (MIMEs de MediaExtractor o null si
     *  no hay ese track). */
    fun assess(videoMime: String?, audioMime: String?): CodecInfo {
        val compatible = isVideoCompatible(videoMime) && isAudioCompatible(audioMime)
        return CodecInfo(videoMime, audioMime, videoName(videoMime), audioName(audioMime), compatible)
    }

    /** Evalúa la lista de MIMEs de los tracks de un archivo (la que
     *  saca MediaExtractor): el primer video y el primer audio. */
    fun assessTracks(mimes: List<String>): CodecInfo {
        val video = mimes.firstOrNull { it.lowercase().startsWith("video/") }
        val audio = mimes.firstOrNull { it.lowercase().startsWith("audio/") }
        return assess(video, audio)
    }

    /** Normaliza un códec de yt-dlp («avc1.640028», «hev1», «vp09»,
     *  «mp4a.40.2», «opus», «none») a MIME de MediaExtractor. */
    fun ytDlpVideoToMime(vcodec: String?): String? = when {
        vcodec.isNullOrBlank() || vcodec == "none" -> null
        vcodec.startsWith("avc1") -> "video/avc"
        vcodec.startsWith("hev1") || vcodec.startsWith("hvc1") -> "video/hevc"
        vcodec.startsWith("vp09") || vcodec == "vp9" -> "video/x-vnd-on2-vp9"
        vcodec.startsWith("av01") -> "video/av01"
        vcodec.startsWith("mp4v") -> "video/mp4v-es"
        vcodec.startsWith("vp08") || vcodec == "vp8" -> "video/x-vnd-on2-vp8"
        else -> vcodec
    }

    fun ytDlpAudioToMime(acodec: String?): String? = when {
        acodec.isNullOrBlank() || acodec == "none" -> null
        acodec.startsWith("mp4a") -> "audio/mp4a-latm"
        acodec == "mp3" -> "audio/mpeg"
        acodec.startsWith("opus") -> "audio/opus"
        acodec == "ac-3" -> "audio/ac3"
        acodec == "ec-3" -> "audio/eac3"
        acodec.startsWith("vorbis") -> "audio/vorbis"
        acodec.startsWith("flac") -> "audio/flac"
        else -> acodec
    }

    /** Evalúa los códecs que reporta yt-dlp. Null si no se sabe
     *  ningún códec (no se puede avisar con seguridad). */
    fun fromYtDlp(vcodec: String?, acodec: String?): CodecInfo? {
        val video = ytDlpVideoToMime(vcodec)
        val audio = ytDlpAudioToMime(acodec)
        if (video == null && audio == null) return null
        return assess(video, audio)
    }

    /** Separa el atributo CODECS de un manifiesto HLS
     *  («avc1.640028,mp4a.40.2») en (video, audio). */
    fun splitCodecs(codecs: String?): Pair<String?, String?> {
        if (codecs.isNullOrBlank()) return null to null
        var video: String? = null
        var audio: String? = null
        for (part in codecs.split(",")) {
            val c = part.trim().lowercase()
            when {
                c.startsWith("avc1") || c.startsWith("hev1") || c.startsWith("hvc1") ||
                    c.startsWith("vp09") || c == "vp9" || c.startsWith("av01") ||
                    c.startsWith("mp4v") || c.startsWith("vp08") || c == "vp8" ->
                    if (video == null) video = c
                c.startsWith("mp4a") || c == "mp3" || c.startsWith("opus") ||
                    c == "ac-3" || c == "ec-3" || c.startsWith("vorbis") ||
                    c.startsWith("flac") ->
                    if (audio == null) audio = c
            }
        }
        return video to audio
    }

    /** Solo cuando la extensión delata el códec con seguridad:
     *  .webm es VP9/VP8 + Opus/Vorbis (la tele no lo reproduce) y
     *  .avi suele ser MPEG-4/DivX (tampoco). .mp4, .mkv y .mov
     *  pueden traer H.264 o no: NO se avisa, se manda como antes. */
    fun fromUrl(url: String): CodecInfo? {
        val clean = url.lowercase().substringBefore('?').substringBefore('#')
        return when {
            clean.endsWith(".webm") -> CodecInfo(
                "video/x-vnd-on2-vp9", "audio/opus", "WebM (VP9)", "Opus", false
            )
            clean.endsWith(".avi") -> CodecInfo(
                "video/mp4v-es", null, "AVI (MPEG-4)", "sin audio", false
            )
            else -> null
        }
    }

    /** Texto del aviso: «Este video es HEVC (H.265), tu tele no lo
     *  reproduce. La tele solo reproduce H.264 con audio AAC.» */
    fun warningText(info: CodecInfo): String {
        val badVideo = !isVideoCompatible(info.videoMime)
        val badAudio = !isAudioCompatible(info.audioMime)
        val what = when {
            badVideo && badAudio -> "Este video es ${info.videoName} con audio ${info.audioName}"
            badVideo -> "Este video es ${info.videoName}"
            badAudio -> "El audio de este video es ${info.audioName}"
            else -> "Este video trae ese códec"
        }
        return "$what, tu tele no lo reproduce. " +
            "La tele solo reproduce H.264 con audio AAC."
    }

    /** Lee los códecs reales de un archivo local con MediaExtractor.
     *  Null si no se pudo leer (se manda como antes, sin avisar). */
    fun detectFile(file: File): CodecInfo? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val mimes = mutableListOf<String>()
            for (i in 0 until extractor.trackCount) {
                try {
                    val mime = extractor.getTrackFormat(i)
                        .getString(MediaFormat.KEY_MIME)
                    if (!mime.isNullOrBlank()) mimes += mime
                } catch (e: Exception) {
                    // Un track ilegible no tumba la detección
                }
            }
            if (mimes.isEmpty()) null else assessTracks(mimes)
        } catch (e: Exception) {
            null
        } finally {
            try {
                extractor.release()
            } catch (e: Exception) {
            }
        }
    }

    /** Posición del átomo `moov` (el índice) en un MP4 local, o
     *  null si no es MP4, no trae `moov` o no se puede saber. Solo
     *  lee las cabeceras de las cajas de nivel superior (barato:
     *  no lee los datos de video). */
    fun moovPosition(file: File): MoovPosition? {
        return try {
            java.io.FileInputStream(file).buffered().use { input ->
                moovPosition(input, file.length())
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Igual, pero sobre un flujo ya abierto (para probarlo con
     *  MP4s sintéticos en unit tests). `total` es el tamaño del
     *  archivo en bytes. */
    fun moovPosition(input: java.io.InputStream, total: Long): MoovPosition? {
        var offset = 0L
        var sawMoov = false
        var sawMdat = false
        val header = ByteArray(16)
        while (offset + 8 <= total) {
            if (readFully(input, header, 0, 8) < 8) return null
            var size = ((header[0].toLong() and 0xFF) shl 24) or
                ((header[1].toLong() and 0xFF) shl 16) or
                ((header[2].toLong() and 0xFF) shl 8) or
                (header[3].toLong() and 0xFF)
            val type = String(header, 4, 4, Charsets.US_ASCII)
            var headerLen = 8L
            if (size == 1L) {
                // Tamaño de 64 bits (largesize).
                if (readFully(input, header, 8, 8) < 8) return null
                var large = 0L
                for (i in 8 until 16) {
                    large = (large shl 8) or (header[i].toLong() and 0xFF)
                }
                size = large
                headerLen = 16L
            } else if (size == 0L) {
                // La caja llega hasta el final del archivo.
                size = total - offset
            }
            if (size < headerLen || offset + size > total) return null
            when (type) {
                "moov" -> {
                    if (sawMdat) return MoovPosition.FINAL
                    sawMoov = true
                }
                "mdat" -> {
                    if (sawMoov) return MoovPosition.INICIO
                    sawMdat = true
                }
            }
            offset += size
            if (!skipFully(input, size - headerLen)) return null
        }
        return null
    }

    /** Lee exactamente `len` bytes o menos si se acaba el flujo. */
    private fun readFully(
        input: java.io.InputStream,
        buf: ByteArray,
        off: Int,
        len: Int
    ): Int {
        var read = 0
        while (read < len) {
            val n = input.read(buf, off + read, len - read)
            if (n <= 0) break
            read += n
        }
        return read
    }

    /** Salta exactamente `n` bytes; false si se acaba el flujo antes. */
    private fun skipFully(input: java.io.InputStream, n: Long): Boolean {
        var remaining = n
        val scratch = ByteArray(8192)
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                // skip() puede devolver 0: se avanza leyendo.
                val read = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (read <= 0) return false
                remaining -= read
            }
        }
        return true
    }
}
