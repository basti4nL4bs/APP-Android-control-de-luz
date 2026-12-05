package com.example.controlluzjarbis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProtocoloTest {

    @Test
    fun checksumDelEjemplo() {
        assertEquals("C|12|ON*41", Protocolo.conChecksum("C|12|ON"))
    }

    @Test
    fun aceptaChecksumCorrecto() {
        assertEquals("C|12|ON", Protocolo.validar("C|12|ON*41"))
    }

    @Test
    fun aceptaLineaSinChecksum() {
        assertEquals("R|3|ON|512", Protocolo.validar("R|3|ON|512"))
    }

    @Test
    fun descartaChecksumIncorrecto() {
        assertNull(Protocolo.validar("C|12|ON*42"))
    }
}
