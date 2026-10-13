package com.example.voiceassist.data
import org.junit.Assert.*
import org.junit.Test
class VoicePolicyTest {
    @Test fun normalizeExactOrigins() {
        assertEquals("http://example.com:80",VoicePolicy.origin("http://EXAMPLE.com/app"))
        assertNotEquals(VoicePolicy.origin("http://example.com:30142/app"),VoicePolicy.origin("http://example.com:30141"))
        assertEquals("https://example.com:443",VoicePolicy.origin("https://example.com/app"))
    }
    @Test fun rejectUnsafeAddresses() {
        listOf("file:///tmp/a", "javascript:alert(1)", "https://user:pass@example.com", "http://example.com#secret", "http://").forEach {
            assertTrue(it,runCatching { VoicePolicy.origin(it) }.isFailure)
        }
    }
    @Test fun sessionNavigationReplacesBothConflictingParameters() {
        assertEquals("http://host/?session=new", VoicePolicy.sessionUrl("http://host", "new"))
        assertEquals("http://host/?session=new", VoicePolicy.sessionUrl("http://host/?cwd=%2Fwork", "new"))
        assertEquals("http://host/?sidebar=collapsed&x=a%26b&session=new", VoicePolicy.sessionUrl(
            "http://host/?session=old&cwd=%2Fwork&sidebar=collapsed&session=other&x=a%26b", "new"))
        assertEquals("https://host:443/base/?sidebar=collapsed&session=new", VoicePolicy.sessionUrl(
            "https://host:443/base/?%73ession=old&%63wd=x&sidebar=collapsed", "new"))
    }
    @Test fun invalidSessionIdCannotBecomeARoute() {
        listOf("", "bad&cwd=x", "../bad", "x".repeat(129)).forEach {
            assertTrue(runCatching { VoicePolicy.sessionUrl("http://host", it) }.isFailure)
        }
    }
    @Test fun persistedModesRemainReadable() {
        assertEquals("append",VoicePolicy.mode("append"))
        assertEquals("replace",VoicePolicy.mode("replace"))
    }
    @Test fun rejectUnknownMode() { assertTrue(runCatching { VoicePolicy.mode("send") }.isFailure) }
}
