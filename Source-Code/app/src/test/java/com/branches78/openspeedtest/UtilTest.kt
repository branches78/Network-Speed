package com.branches78.openspeedtest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Direcciones escritas a mano y detección del propio dispositivo (pestaña Dispositivos). */
class UtilTest {

    @Test
    fun normalizesServerAddresses() {
        assertEquals("http://192.168.1.10", Util.normalizeServerUrl("192.168.1.10"))
        assertEquals("http://192.168.1.10:3000", Util.normalizeServerUrl("  192.168.1.10:3000/ "))
        assertEquals("https://host.lan:8443/speed", Util.normalizeServerUrl("https://host.lan:8443/speed/?a=1#x"))
        assertEquals("HTTP://Host:80", Util.normalizeServerUrl("HTTP://Host:80"))
        assertEquals("http://[fd00::1]:8080", Util.normalizeServerUrl("[fd00::1]:8080"))
    }

    @Test
    fun rejectsInvalidAddresses() {
        assertNull(Util.normalizeServerUrl(""))
        assertNull(Util.normalizeServerUrl("   "))
        assertNull(Util.normalizeServerUrl("http://"))
        assertNull(Util.normalizeServerUrl("bad host"))
        assertNull(Util.normalizeServerUrl("192.168.1.10:99999"))
    }

    @Test
    fun detectsOwnAddresses() {
        val ownIps = listOf("192.168.1.16")
        assertTrue(Util.isOwnAddress("http://localhost:8080", ownIps))
        assertTrue(Util.isOwnAddress("http://127.0.0.5", ownIps))
        assertTrue(Util.isOwnAddress("http://[::1]:8080", ownIps))
        assertTrue(Util.isOwnAddress("http://192.168.1.16:8080", ownIps))
        assertFalse(Util.isOwnAddress("http://192.168.1.20:8080", ownIps))
        assertFalse(Util.isOwnAddress("not a url", ownIps))
    }
}
