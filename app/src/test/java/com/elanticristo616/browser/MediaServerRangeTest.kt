package com.elanticristo616.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rangos HTTP (RFC 7233) del servidor local (v1.2.1). */
class MediaServerRangeTest {

    @Test
    fun sufijoDevuelveLosUltimosBytes() {
        // El caso real de Remy: la tele pide el final del MP4 para
        // localizar el moov (20 min, 241 MB).
        val r = MediaServer.parseRange("bytes=-500000", 241000000L)
        assertEquals(240500000L, r.start)
        assertEquals(240999999L, r.end)
        assertTrue(r.partial)
        assertFalse(r.unsatisfiable)
    }

    @Test
    fun sufijoMayorQueElArchivoEmpiezaEnCero() {
        val r = MediaServer.parseRange("bytes=-500", 100L)
        assertEquals(0L, r.start)
        assertEquals(99L, r.end)
        assertTrue(r.partial)
    }

    @Test
    fun sufijoCeroNoEsSatisfacible() {
        assertTrue(MediaServer.parseRange("bytes=-0", 1000L).unsatisfiable)
    }

    @Test
    fun sufijoNoNumericoEs416() {
        assertTrue(MediaServer.parseRange("bytes=-abc", 1000L).unsatisfiable)
    }

    @Test
    fun abiertoVaHastaElFinal() {
        val r = MediaServer.parseRange("bytes=100-", 1000L)
        assertEquals(100L, r.start)
        assertEquals(999L, r.end)
        assertTrue(r.partial)
        assertFalse(r.unsatisfiable)
    }

    @Test
    fun normal() {
        val r = MediaServer.parseRange("bytes=100-199", 1000L)
        assertEquals(100L, r.start)
        assertEquals(199L, r.end)
        assertTrue(r.partial)
    }

    @Test
    fun finalSeRecortaAlTamano() {
        val r = MediaServer.parseRange("bytes=900-5000", 1000L)
        assertEquals(900L, r.start)
        assertEquals(999L, r.end)
        assertTrue(r.partial)
    }

    @Test
    fun finMenorQueInicioNoEsSatisfacible() {
        assertTrue(MediaServer.parseRange("bytes=500-100", 1000L).unsatisfiable)
    }

    @Test
    fun inicioFueraDeRangoEs416() {
        assertTrue(MediaServer.parseRange("bytes=1000-1500", 1000L).unsatisfiable)
        assertTrue(MediaServer.parseRange("bytes=5000-", 1000L).unsatisfiable)
    }

    @Test
    fun sinCabeceraSirveElArchivoCompleto() {
        val r = MediaServer.parseRange(null, 1000L)
        assertEquals(0L, r.start)
        assertEquals(999L, r.end)
        assertFalse(r.partial)
        assertFalse(r.unsatisfiable)
    }

    @Test
    fun cabeceraInvalidaSirveElArchivoCompleto() {
        val r = MediaServer.parseRange("items=0-99", 1000L)
        assertFalse(r.partial)
        assertFalse(r.unsatisfiable)
    }

    @Test
    fun rangoMultipleNoSeSoporta() {
        assertTrue(MediaServer.parseRange("bytes=0-100,200-300", 1000L).unsatisfiable)
    }

    @Test
    fun textoNoNumericoEs416() {
        assertTrue(MediaServer.parseRange("bytes=abc-def", 1000L).unsatisfiable)
    }

    @Test
    fun rangoVacioEs416() {
        assertTrue(MediaServer.parseRange("bytes=", 1000L).unsatisfiable)
    }
}
