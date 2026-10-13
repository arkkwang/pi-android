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

    @Test fun coldHandoffWaitsForBothResumeAndTrustedBridge() {
        val handoff = DraftHandoff()
        assertFalse(handoff.shouldDeliver(true, true))
        handoff.request()
        assertFalse(handoff.shouldDeliver(false, true))
        assertFalse(handoff.shouldDeliver(true, false))
        assertTrue(handoff.shouldDeliver(true, true))
    }

    @Test fun pendingHandoffCannotInjectAnotherProfilesDraft() {
        val handoff = DraftHandoff()
        handoff.request("a")
        assertFalse(handoff.shouldDeliver(true, true, "b"))
        assertTrue(handoff.shouldDeliver(true, true, "a"))
        handoff.delivered()
        assertFalse(handoff.shouldDeliver(true, true, "a"))
    }

    @Test fun warmHandoffDoesNotReplayOnEveryResume() {
        val handoff = DraftHandoff()
        handoff.request()
        assertTrue(handoff.shouldDeliver(true, true))
        handoff.delivered()
        assertFalse(handoff.shouldDeliver(true, true))
        handoff.request() // a later capture is a new explicit handoff
        assertTrue(handoff.shouldDeliver(true, true))
    }

    @Test fun ReloadOrFailedDeliveryDoesNotDiscardPendingCapture() {
        val handoff = DraftHandoff()
        handoff.request()
        assertFalse(handoff.shouldDeliver(true, false))
        assertTrue(handoff.shouldDeliver(true, true))
        // Only a successful post is acknowledged; otherwise next getState may retry delivery.
        assertTrue(handoff.shouldDeliver(true, true))
    }
}
