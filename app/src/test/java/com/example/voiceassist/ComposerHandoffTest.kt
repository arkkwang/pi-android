package com.example.voiceassist

import com.example.voiceassist.data.ConnectionConfig
import com.example.voiceassist.data.VoicePolicy
import org.junit.Assert.*
import org.junit.Test

class ComposerHandoffTest {
    private val connection = ConnectionConfig("https://example.test/app?session=old&cwd=old&theme=dark", "pi", "", "profile-a")
    @Test fun handoffIsOneTimeAndNeverCarriesSendAuthorization() {
        val token = ComposerHandoff.offer(connection, "/a b", "识别结果")
        val content = ComposerHandoff.take(token, connection)!!
        assertEquals("识别结果", content.text)
        assertEquals("/a b", content.cwd)
        assertNull(ComposerHandoff.take(token, connection))
    }
    @Test fun profileOrCredentialChangeDiscardsHandoff() {
        for (changed in listOf(connection.copy(profileId="b"), connection.copy(password="new"))) {
            val token = ComposerHandoff.offer(connection, "/a", "text")
            assertNull(ComposerHandoff.take(token, changed))
            assertNull(ComposerHandoff.take(token, connection))
        }
    }
    @Test fun unrecognizedTokenCannotReadOrConsumeAnotherCapture() {
        val token = ComposerHandoff.offer(connection, "/a", "text")
        assertNull(ComposerHandoff.take("untrusted", connection))
        assertNotNull(ComposerHandoff.take(token, connection))
    }
    @Test fun newComposerRemovesOldSessionAndKeepsOtherUrlOptions() {
        assertEquals("https://example.test/app?theme=dark&cwd=%2Fa+b", VoicePolicy.composerUrl(connection.url,"/a b"))
    }
}
