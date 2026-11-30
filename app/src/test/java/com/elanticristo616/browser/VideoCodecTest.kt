package com.elanticristo616.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Detección de códec antes de mandar a la tele (v1.2.0). */
class VideoCodecTest {

    // ---------- Compatibilidad básica ----------

    @Test
    fun h264ConAacEsCompatible() {
        val info = VideoCodec.assess("video/avc", "audio/mp4a-latm")
        assertTrue(info.compatible)
        assertEquals("H.264", info.videoName)
        assertEquals("AAC", info.audioName)
        assertEquals("Video: H.264 • Audio: AAC", info.describe())
    }

    @Test
    fun h264ConMp3EsCompatible() {
        assertTrue(VideoCodec.assess("video/avc", "audio/mpeg").compatible)
    }

    @Test
    fun h264ConAc3EsCompatible() {
        assertTrue(VideoCodec.assess("video/avc", "audio/ac3").compatible)
    }

    @Test
    fun hevcNoEsCompatible() {
        val info = VideoCodec.assess("video/hevc", "audio/mp4a-latm")
        assertFalse(info.compatible)
        assertEquals("HEVC (H.265)", info.videoName)
        assertEquals("HEVC (H.265)", info.incompatibleName())
    }

    @Test
    fun vp9ConOpusNoEsCompatible() {
        val info = VideoCodec.assess("video/x-vnd-on2-vp9", "audio/opus")
        assertFalse(info.compatible)
        assertEquals("VP9", info.videoName)
        assertEquals("Opus", info.audioName)
    }

    @Test
    fun av1NoEsCompatible() {
        assertFalse(VideoCodec.assess("video/av01", "audio/mp4a-latm").compatible)
    }

    @Test
    fun mpeg4NoEsCompatible() {
        assertFalse(VideoCodec.assess("video/mp4v-es", "audio/mpeg").compatible)
    }

    @Test
    fun audioOpusNoEsCompatibleAunqueElVideoSi() {
        val info = VideoCodec.assess("video/avc", "audio/opus")
        assertFalse(info.compatible)
        assertEquals("Opus", info.incompatibleName())
    }

    @Test
    fun videoMudoSinAudioEsCompatible() {
        val info = VideoCodec.assess("video/avc", null)
        assertTrue(info.compatible)
        assertEquals("Video: H.264", info.describe())
    }

    @Test
    fun codecDesconocidoNoSeBloquea() {
        // No se puede saber con seguridad: se manda como antes.
        assertTrue(VideoCodec.assess("video/x-raro", "audio/x-raro").compatible)
        assertTrue(VideoCodec.assess(null, null).compatible)
    }

    // ---------- Tracks de MediaExtractor ----------

    @Test
    fun assessTracksTomaPrimerVideoYPrimerAudio() {
        val info = VideoCodec.assessTracks(
            listOf("video/hevc", "audio/mp4a-latm", "video/avc")
        )
        assertFalse(info.compatible)
        assertEquals("HEVC (H.265)", info.videoName)
    }

    @Test
    fun assessTracksSoloAudioEsCompatible() {
        assertTrue(VideoCodec.assessTracks(listOf("audio/mpeg")).compatible)
    }

    // ---------- Códecs de yt-dlp ----------

    @Test
    fun ytDlpAvc1ConMp4aEsCompatible() {
        val info = VideoCodec.fromYtDlp("avc1.640028", "mp4a.40.2")
        assertTrue(info!!.compatible)
    }

    @Test
    fun ytDlpHev1NoEsCompatible() {
        val info = VideoCodec.fromYtDlp("hev1.1.6.L120.90", "mp4a.40.2")
        assertFalse(info!!.compatible)
        assertEquals("HEVC (H.265)", info.videoName)
    }

    @Test
    fun ytDlpVp09ConOpusNoEsCompatible() {
        val info = VideoCodec.fromYtDlp("vp09.00.10.08", "opus")
        assertFalse(info!!.compatible)
    }

    @Test
    fun ytDlpAv01NoEsCompatible() {
        assertFalse(VideoCodec.fromYtDlp("av01.0.05M.08", "mp4a.40.2")!!.compatible)
    }

    @Test
    fun ytDlpSoloAudioEsCompatible() {
        val info = VideoCodec.fromYtDlp("none", "mp4a.40.2")
        assertTrue(info!!.compatible)
    }

    @Test
    fun ytDlpSinCodecNoAvisa() {
        assertNull(VideoCodec.fromYtDlp(null, null))
        assertNull(VideoCodec.fromYtDlp("none", "none"))
    }

    // ---------- CODECS de HLS ----------

    @Test
    fun splitCodecsAvcYAac() {
        val (v, a) = VideoCodec.splitCodecs("avc1.640028,mp4a.40.2")
        assertEquals("avc1.640028", v)
        assertEquals("mp4a.40.2", a)
    }

    @Test
    fun splitCodecsHevc() {
        val (v, a) = VideoCodec.splitCodecs("hvc1.1.6.L120.90,mp4a.40.2")
        assertEquals("hvc1.1.6.l120.90", v)
        assertEquals("mp4a.40.2", a)
    }

    @Test
    fun splitCodecsNulo() {
        val (v, a) = VideoCodec.splitCodecs(null)
        assertNull(v)
        assertNull(a)
    }

    @Test
    fun parseCodecsDelManifiesto() {
        val line = "#EXT-X-STREAM-INF:BANDWIDTH=1400000,RESOLUTION=1280x720," +
            "CODECS=\"avc1.64001f,mp4a.40.2\""
        assertEquals("avc1.64001f,mp4a.40.2", HlsParser.parseCodecs(line))
        assertNull(HlsParser.parseCodecs("#EXT-X-STREAM-INF:BANDWIDTH=800000"))
    }

    // ---------- Detección por URL ----------

    @Test
    fun urlWebmNoEsCompatible() {
        val info = VideoCodec.fromUrl("https://cdn.ejemplo.com/video.webm?token=abc")
        assertFalse(info!!.compatible)
    }

    @Test
    fun urlAviNoEsCompatible() {
        assertFalse(VideoCodec.fromUrl("https://cdn.ejemplo.com/video.AVI")!!.compatible)
    }

    @Test
    fun urlMp4MkvMovYHlsNoAvisan() {
        // El contenedor no dice el códec: se manda como antes.
        assertNull(VideoCodec.fromUrl("https://cdn.ejemplo.com/video.mp4"))
        assertNull(VideoCodec.fromUrl("https://cdn.ejemplo.com/video.mkv"))
        assertNull(VideoCodec.fromUrl("https://cdn.ejemplo.com/video.mov"))
        assertNull(VideoCodec.fromUrl("https://cdn.ejemplo.com/play/MASTER/abc"))
        assertNull(VideoCodec.fromUrl("https://cdn.ejemplo.com/lista.m3u8"))
    }

    // ---------- Texto del aviso ----------

    @Test
    fun avisoHevcDiceQueLaTeleSoloReproduceH264() {
        val info = VideoCodec.assess("video/hevc", "audio/mp4a-latm")
        val text = VideoCodec.warningText(info)
        assertTrue(text.contains("HEVC (H.265)"))
        assertTrue(text.contains("tu tele no lo reproduce"))
        assertTrue(text.contains("H.264 con audio AAC"))
    }

    @Test
    fun avisoAudioOpus() {
        val info = VideoCodec.assess("video/avc", "audio/opus")
        assertTrue(VideoCodec.warningText(info).contains("Opus"))
    }
}
