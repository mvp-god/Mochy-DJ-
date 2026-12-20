package com.mochyy.mochymusic.modules.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModuleEndpointDisplayTest {
    @Test fun hidesPathQueryFragmentAndCredentials() {
        assertEquals("music.example:8443", ModuleEndpointDisplay.host("https://user:secret@music.example:8443/path?token=secret#private"))
    }
    @Test fun preservesExplicitLocalPortForIdentificationOnly() {
        assertEquals("localhost:1234", ModuleEndpointDisplay.host("http://localhost:1234/private"))
    }
    @Test fun rejectsMalformedAndNonWebEndpoints() {
        listOf("not a url", "file:///secret", "https:///secret", "https://music.example:99999", "https://music.example:0").forEach {
            assertNull(ModuleEndpointDisplay.host(it))
        }
    }
}
