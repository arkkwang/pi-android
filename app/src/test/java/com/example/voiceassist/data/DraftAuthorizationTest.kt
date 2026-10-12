package com.example.voiceassist.data

import org.junit.Assert.*
import org.junit.Test

class DraftAuthorizationTest {
    @Test fun existingAndInAppDraftsDefaultToManual() {
        assertFalse(Draft("old","text","/work",null,"replace").autoSend)
        assertFalse(Draft.capture("text","/work",null,"replace").autoSend)
        assertFalse(Draft.capture("text","/work","session","append").autoSend)
    }
    @Test fun onlyNewExternalCaptureGetsAuthorization() {
        val first = Draft.externalCapture("first","/selected")
        val second = Draft.externalCapture("second","/selected")
        assertTrue(first.autoSend)
        assertNull(first.sessionId)
        assertEquals("/selected",first.cwd)
        assertNotEquals(first.id,second.id)
    }
    @Test fun WebEditsCannotRetainOrUpgradeAuthorization() {
        val external = Draft.externalCapture("first","/selected")
        val manual = external.asWebEdit()
        assertFalse(manual.autoSend)
        assertEquals(external.id,manual.id)
        assertEquals(external.text,manual.text)
        assertFalse(manual.asWebEdit().autoSend)
    }
    @Test fun appendModeStillCreatesIndependentNativeCapture() {
        val old = Draft.externalCapture("first","/selected")
        val next = Draft.capture("second","/selected","session","append")
        assertNotEquals(old.id,next.id)
        assertEquals("second",next.text)
        assertFalse(next.autoSend)
    }
    @Test fun everyCaptureHasFreshIdentityAndOnlyItsOwnText() {
        val old = Draft.capture("pending", "/old", "old-session", "replace")
        val fresh = Draft.capture("new", "/new", "new-session", "replace")
        assertNotEquals(old.id, fresh.id)
        assertEquals("new", fresh.text)
        assertEquals("new-session", fresh.sessionId)
    }
    @Test fun storedAuthorizationIsStrictBooleanWithBackwardCompatibleDefault() {
        assertFalse(Draft.storedAutoSend(null))
        assertFalse(Draft.storedAutoSend(false))
        assertTrue(Draft.storedAutoSend(true))
        assertTrue(runCatching { Draft.storedAutoSend("true") }.isFailure)
        assertTrue(runCatching { Draft.storedAutoSend(1) }.isFailure)
    }
}
