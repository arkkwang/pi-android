package com.example.voiceassist.data

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RefinementSettingsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun endpointRetainsProviderPrefixAndAcceptsFullPath() {
        assertEquals("https://example.test/compatible/v1/chat/completions",
            RefinementConfig(baseUrl = "https://example.test/compatible/v1/").endpoint())
        assertEquals("https://example.test/v1/chat/completions",
            RefinementConfig(baseUrl = "https://example.test/v1/chat/completions/").endpoint())
    }

    @Test fun rejectsAmbiguousOrCredentialBearingUrls() {
        listOf("", "file:///tmp/api", "https://user:key@example.test/v1", "https://example.test/v1?key=secret", "https://example.test/v1#fragment").forEach {
            assertTrue(it, runCatching { RefinementConfig(baseUrl = it).endpoint() }.isFailure)
        }
    }

    @Test fun defaultsOffAndRoundTripsExplicitSettingsWithoutDescribingCredentials() {
        val file = File(folder.root, "text-refinement.json")
        assertFalse(RefinementSettings.read(file).enabled)
        val config = RefinementConfig(true, "https://example.test/v1", "fast-model", "secret")
        RefinementSettings.write(file, config)
        assertEquals(config, RefinementSettings.read(file))
        assertFalse(config.toString().contains("secret"))
        assertFalse(config.toString().contains("example.test"))
        assertFalse(File(folder.root, "text-refinement.json.tmp").exists())
        assertTrue(runCatching { RefinementSettings.write(file, config.copy(baseUrl = "invalid")) }.isFailure)
        assertEquals(config, RefinementSettings.read(file))
        RefinementSettings.write(file, config.copy(enabled = false))
        assertFalse(RefinementSettings.read(file).enabled)
    }

    @Test fun corruptConfigurationCannotEnableRequests() {
        val file = folder.newFile()
        file.writeText("{invalid")
        assertFalse(RefinementSettings.read(file).enabled)
    }
}
