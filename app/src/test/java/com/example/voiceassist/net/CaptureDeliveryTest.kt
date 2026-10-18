package com.example.voiceassist.net

import android.content.Context
import android.content.SharedPreferences
import com.example.voiceassist.data.ServerProfile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class CaptureDeliveryTest {
    private class Fixture {
        val a = ServerProfile("a", "A", "http://a", "", "/a")
        var profiles = listOf(a)
        val prefs = mock(SharedPreferences::class.java).also { p ->
            `when`(p.getString("profiles", "[]")).thenAnswer {
                JSONArray().apply { profiles.forEach { profile ->
                    put(JSONObject().put("id",profile.id).put("name",profile.name).put("url",profile.url)
                        .put("password",profile.password).put("cwd",profile.cwd))
                } }.toString()
            }
        }
        val context = mock(Context::class.java).also { c ->
            `when`(c.getSharedPreferences("voice_profiles", Context.MODE_PRIVATE)).thenReturn(prefs)
        }
        fun assertNoWrites() {
            verify(prefs, never()).edit()
            verify(context, never()).getSharedPreferences("voice_profile_drafts", Context.MODE_PRIVATE)
        }
    }

    @Test fun captureSubmitsOnceWithoutPersistingText() {
        val f = Fixture()
        var calls = 0
        val delivery = CaptureDelivery { owner, cwd, text ->
            calls++; assertEquals(f.a, owner); assertEquals("/a", cwd); assertEquals("hello", text)
            "session-a"
        }
        val attempt = delivery.prepare(f.a, "hello", "/a")
        assertTrue(delivery.isSending)
        assertEquals(CaptureDelivery.Result.Sent("session-a"), delivery.deliver(f.context, attempt))
        assertFalse(delivery.isSending)
        assertTrue(runCatching { delivery.deliver(f.context, attempt) }.isFailure)
        assertEquals(1, calls)
        f.assertNoWrites()
    }

    @Test fun unknownResultIsReportedWithoutRetryAndDoesNotBlockTheNextRecording() {
        val f = Fixture()
        var calls = 0
        val delivery = CaptureDelivery { _, _, _ -> calls++; throw CaptureFailure(true, "response lost") }
        val attempt = delivery.prepare(f.a, "first", "/a")
        val result = delivery.deliver(f.context, attempt) as CaptureDelivery.Result.Failed
        assertTrue(result.unknown)
        assertTrue(result.message.contains("发送结果未确认"))
        assertTrue(result.message.contains("A"))
        assertEquals(1, calls)
        assertFalse(delivery.isSending)
        val next = delivery.prepare(f.a, "new recording", "/a")
        assertEquals(1, calls) // Preparing a new operation does not retry the old one.
        delivery.deliver(f.context, next)
        assertEquals(2, calls)
        f.assertNoWrites()
    }

    @Test fun explicitRejectionIsReportedAsNotSubmitted() {
        val f = Fixture()
        val delivery = CaptureDelivery { _, _, _ -> throw CaptureFailure(false, "rejected") }
        val result = delivery.deliver(f.context, delivery.prepare(f.a, "text", "/a")) as CaptureDelivery.Result.Failed
        assertFalse(result.unknown)
        assertTrue(result.message.contains("本次未提交"))
        assertFalse(delivery.isSending)
        f.assertNoWrites()
    }

    @Test fun missingDirectoryOrTextFailsBeforeClaimingAnAttempt() {
        val f = Fixture()
        var calls = 0
        val delivery = CaptureDelivery { _, _, _ -> calls++; "session" }
        assertTrue(runCatching { delivery.prepare(f.a, "text", "") }.isFailure)
        assertTrue(runCatching { delivery.prepare(f.a, "", "/a") }.isFailure)
        assertEquals(0, calls)
        assertFalse(delivery.isSending)
        f.assertNoWrites()
    }

    @Test fun deletedOrChangedConnectionBeforeDispatchPreventsSubmission() {
        for (changed in listOf(emptyList(), listOf(ServerProfile("b", "B", "http://other", "")))) {
            val f = Fixture()
            var calls = 0
            val delivery = CaptureDelivery { _, _, _ -> calls++; "session-a" }
            val attempt = delivery.prepare(f.a, "text", "/a")
            f.profiles = changed
            assertFalse((delivery.deliver(f.context, attempt) as CaptureDelivery.Result.Failed).unknown)
            assertEquals(0, calls)
            assertFalse(delivery.isSending)
            f.assertNoWrites()
        }
    }

    @Test fun secondInFlightCaptureCannotSubmitAndLateResultKeepsOriginalOwner() {
        val f = Fixture()
        val delivery = CaptureDelivery { owner, _, _ ->
            f.profiles = emptyList() // Deleting a profile after dispatch does not undo the request.
            assertEquals(f.a, owner)
            "session-a"
        }
        val first = delivery.prepare(f.a, "first", "/a")
        assertTrue(runCatching { delivery.prepare(f.a, "second", "/a") }.isFailure)
        assertEquals(CaptureDelivery.Result.Sent("session-a"), delivery.deliver(f.context, first))
        assertFalse(delivery.isSending)
        f.assertNoWrites()
    }
}
