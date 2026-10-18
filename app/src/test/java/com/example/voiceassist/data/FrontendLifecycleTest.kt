package com.example.voiceassist.data

import org.junit.Assert.*
import org.junit.Test

class FrontendLifecycleTest {
    private val config = ConnectionConfig("http://host:30141", "pi", "secret-password")

    @Test fun identicalConnectionsStillHaveSeparateProfileIdentities() {
        assertNotEquals(config.copy(profileId = "a"),config.copy(profileId = "b"))
        val a = ServerProfile("a","A",config.url,config.password,"/project")
        assertNotEquals(a.connection(),a.copy(id = "b").connection())
        assertEquals(a.connection(),a.copy(cwd = "/other", name = "Renamed").connection())
        assertFalse(a.toString().contains("secret"))
    }

    @Test fun unchangedConnectionReusesPage() {
        assertEquals(config, config.copy())
    }

    @Test fun connectionAndCredentialChangesInvalidatePage() {
        assertNotEquals(config, config.copy(url = "http://other:30141"))
        assertNotEquals(config, config.copy(password = "updated"))
        assertNotEquals(config, config.copy(user = "other"))
    }

    @Test fun connectionDescriptionDoesNotRevealCredentialsOrHost() {
        assertFalse(config.toString().contains("secret"))
        assertFalse(config.toString().contains("host"))
    }

}
