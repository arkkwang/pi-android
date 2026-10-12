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
    @Test fun persistedModesRemainReadable() {
        assertEquals("append",VoicePolicy.mode("append"))
        assertEquals("replace",VoicePolicy.mode("replace"))
    }
    @Test fun rejectUnknownMode() { assertTrue(runCatching { VoicePolicy.mode("send") }.isFailure) }
}
