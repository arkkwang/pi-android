package com.example.voiceassist.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DraftAuthorizationTest {
    // 恢复草稿结构上不存在自动发送授权；外部捕获当次提交的授权不持久化。
    @Test fun draftsCarryNoSendAuthorization() {
        assertEquals(setOf("id","text","cwd","mode"), Draft.capture("text","/work",null,"replace").json().keySet())
    }
    @Test fun legacyDraftsRemainUnsentAndUnconfirmedStateRoundTripsWithoutSendAuthority() {
        val ordinary = Draft.capture("text", "/work", null, "replace")
        assertEquals(DraftDelivery.UNSENT, Draft.parse(ordinary.json()).delivery)
        val pending = ordinary.copy(delivery = DraftDelivery.UNCONFIRMED)
        assertEquals(pending, Draft.parse(pending.json()))
        assertEquals("unconfirmed", pending.json().getString("delivery"))
        assertFalse(pending.json().has("autoSend"))
    }
    @Test fun invalidDeliveryStateIsRejected() {
        val json = Draft.capture("text", "/work", null, "replace").json().put("delivery", "auto-send")
        assertTrue(runCatching { Draft.parse(json) }.isFailure)
    }
    @Test fun appendModeStillCreatesIndependentNativeCapture() {
        val old = Draft.capture("first","/selected",null,"replace")
        val next = Draft.capture("second","/selected","session","append")
        assertNotEquals(old.id,next.id)
        assertEquals("second",next.text)
        assertEquals("session",next.sessionId)
    }
    @Test fun everyCaptureHasFreshIdentityAndOnlyItsOwnText() {
        val old = Draft.capture("pending", "/old", "old-session", "replace")
        val fresh = Draft.capture("new", "/new", "new-session", "replace")
        assertNotEquals(old.id, fresh.id)
        assertEquals("new", fresh.text)
        assertEquals("new-session", fresh.sessionId)
    }
}
