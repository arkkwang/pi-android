package com.example.voiceassist.data

import org.junit.Assert.*
import org.junit.Test

class ProfileFallbackTest {
    private fun profile(id: String) = ServerProfile(id, id, "http://localhost:30141/$id", "secret")

    @Test fun failedProfileIsSkippedInStoredOrder() {
        val fallback = ProfileFallback()
        val profiles = listOf(profile("a"), profile("b"), profile("c"))
        assertEquals("b", fallback.next(profiles, "a")?.id)
        assertEquals("c", fallback.next(profiles, "b")?.id)
        assertNull(fallback.next(profiles, "c"))
    }

    @Test fun resetRestartsTheRound() {
        val fallback = ProfileFallback()
        val profiles = listOf(profile("a"), profile("b"))
        assertEquals("b", fallback.next(profiles, "a")?.id)
        assertNull(fallback.next(profiles, "b"))
        fallback.reset()
        assertEquals("a", fallback.next(profiles, "b")?.id)
    }

    @Test fun emptyOrSingleProfileFallsThroughToFailure() {
        val fallback = ProfileFallback()
        assertNull(fallback.next(emptyList(), ""))
        assertNull(fallback.next(listOf(profile("a")), "a"))
    }

    @Test fun unknownActiveIdStillTriesAllProfiles() {
        val fallback = ProfileFallback()
        val profiles = listOf(profile("a"), profile("b"))
        assertEquals("a", fallback.next(profiles, "ghost")?.id)
        assertEquals("b", fallback.next(profiles, "a")?.id)
    }
}
