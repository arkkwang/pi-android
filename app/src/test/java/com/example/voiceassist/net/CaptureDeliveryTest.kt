package com.example.voiceassist.net

import android.content.Context
import android.content.SharedPreferences
import com.example.voiceassist.data.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class CaptureDeliveryTest {
    private class Fixture {
        var commitAllowed = true
        private val stores = mutableMapOf<String, SharedPreferences>()
        val context = mock(Context::class.java).also { c ->
            `when`(c.getSharedPreferences(anyString(), anyInt())).thenAnswer { args ->
                stores.getOrPut(args.getArgument(0)) {
                    val values = mutableMapOf<String, String?>()
                    mock(SharedPreferences::class.java).also { prefs ->
                        `when`(prefs.getString(anyString(), isNull())).thenAnswer { values[it.getArgument(0)] }
                        `when`(prefs.getString(anyString(), anyString())).thenAnswer { values[it.getArgument(0)] ?: it.getArgument(1) }
                        `when`(prefs.edit()).thenAnswer {
                            val pending = mutableMapOf<String, String?>()
                            mock(SharedPreferences.Editor::class.java).also { editor ->
                                `when`(editor.putString(anyString(), anyString())).thenAnswer { pending[it.getArgument(0)] = it.getArgument(1); editor }
                                `when`(editor.remove(anyString())).thenAnswer { pending[it.getArgument(0)] = null; editor }
                                `when`(editor.commit()).thenAnswer {
                                    if (commitAllowed) pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                                    commitAllowed
                                }
                            }
                        }
                    }
                }
            }
        }
        val a = SettingsStore.save(context, ServerProfile("a", "A", "http://a", "", "/a"))
        val b = SettingsStore.save(context, ServerProfile("b", "B", "http://b", "", "/b"))
    }

    @Test fun durableRecordPrecedesDispatchAndSuccessClearsOnlyItsCapture() {
        val f = Fixture()
        var calls = 0
        val delivery = CaptureDelivery { owner, draft ->
            calls++
            assertEquals(f.a, owner)
            assertEquals(DraftDelivery.UNCONFIRMED, DraftStore.load(f.context, "a")?.delivery)
            assertEquals(draft.text, DraftStore.load(f.context, "a")?.text)
            "session-a"
        }
        val attempt = delivery.prepare(f.context, f.a, "hello", "/a")
        assertEquals(DraftDelivery.UNSENT, DraftStore.load(f.context, "a")?.delivery)
        assertTrue(delivery.isSending)
        assertEquals(CaptureDelivery.Result.Sent("session-a", true), delivery.deliver(f.context, attempt))
        assertNull(DraftStore.load(f.context, "a"))
        assertFalse(delivery.isSending)
        assertTrue(runCatching { delivery.deliver(f.context, attempt) }.isFailure)
        assertEquals(1, calls)
    }

    @Test fun unconfirmedOutcomeIsDurableAndCannotBeOverwrittenOrAutomaticallyRetried() {
        val f = Fixture()
        var calls = 0
        val delivery = CaptureDelivery { _, _ -> calls++; throw CaptureFailure(true, "response lost") }
        val attempt = delivery.prepare(f.context, f.a, "keep this", "/a")
        val result = delivery.deliver(f.context, attempt) as CaptureDelivery.Result.Retained
        assertTrue(result.unknown)
        assertEquals(DraftDelivery.UNCONFIRMED, DraftStore.load(f.context, "a")?.delivery)
        assertTrue(runCatching { delivery.prepare(f.context, f.a, "next", "/a") }.isFailure)
        assertEquals("keep this", DraftStore.load(f.context, "a")?.text)
        assertEquals(1, calls)
        assertFalse(delivery.isSending)
    }

    @Test fun explicitRejectionLeavesAnOrdinaryRecoverableDraft() {
        val f = Fixture()
        val delivery = CaptureDelivery { _, _ -> throw CaptureFailure(false, "rejected") }
        val result = delivery.deliver(f.context, delivery.prepare(f.context, f.a, "keep", "/a")) as CaptureDelivery.Result.Retained
        assertFalse(result.unknown)
        assertEquals(DraftDelivery.UNSENT, DraftStore.load(f.context, "a")?.delivery)
    }

    @Test fun missingDirectoryRetainsTextWithoutRequiringADeliveryAttempt() {
        val f = Fixture()
        DraftStore.completeCapture(f.context, "keep", "", null, f.a.id)
        val loaded = DraftStore.load(f.context, f.a.id)!!
        assertEquals("keep", loaded.text)
        assertEquals("", loaded.cwd)
        assertEquals(DraftDelivery.UNSENT, loaded.delivery)
    }

    @Test fun initialSaveFailureNeverDispatchesOrClaimsRecovery() {
        val f = Fixture()
        var calls = 0
        val delivery = CaptureDelivery { _, _ -> calls++; "session" }
        f.commitAllowed = false
        assertTrue(runCatching { delivery.prepare(f.context, f.a, "keep", "/a") }.isFailure)
        assertEquals(0, calls)
        assertFalse(delivery.isSending)
        assertNull(DraftStore.load(f.context, "a"))
    }

    @Test fun failureToPersistUncertaintyPreventsThePost() {
        val f = Fixture()
        var calls = 0
        val delivery = CaptureDelivery { _, _ -> calls++; "session" }
        val attempt = delivery.prepare(f.context, f.a, "keep", "/a")
        f.commitAllowed = false
        val result = delivery.deliver(f.context, attempt) as CaptureDelivery.Result.Retained
        assertFalse(result.unknown)
        assertEquals(0, calls)
        assertEquals("keep", DraftStore.load(f.context, "a")?.text)
    }

    @Test fun completionAfterProfileSwitchTouchesOnlyOriginalProfile() {
        val f = Fixture()
        DraftStore.completeCapture(f.context, "private B", "/b", null, "b")
        val delivery = CaptureDelivery { _, _ -> SettingsStore.activate(f.context, "b"); "session-a" }
        delivery.deliver(f.context, delivery.prepare(f.context, f.a, "private A", "/a"))
        assertEquals("b", SettingsStore.activeId(f.context))
        assertEquals("private B", DraftStore.load(f.context)?.text)
        assertNull(DraftStore.load(f.context, "a"))
    }

    @Test fun deletionBeforeDispatchDoesNotSendOrResurrectTheRemovedDraft() {
        val f = Fixture()
        var calls = 0
        val delivery = CaptureDelivery { _, _ -> calls++; "session-a" }
        val attempt = delivery.prepare(f.context, f.a, "A", "/a")
        SettingsStore.delete(f.context, "a")
        assertFalse((delivery.deliver(f.context, attempt) as CaptureDelivery.Result.Retained).unknown)
        assertEquals(0, calls)
        assertNull(DraftStore.load(f.context, "a"))
    }

    @Test fun lateFailedResultCannotRecreateADeletedProfileDraft() {
        val f = Fixture()
        val delivery = CaptureDelivery { _, _ ->
            SettingsStore.delete(f.context, "a")
            throw CaptureFailure(true, "response lost")
        }
        val result = delivery.deliver(f.context, delivery.prepare(f.context, f.a, "A", "/a")) as CaptureDelivery.Result.Retained
        assertTrue(result.unknown)
        assertFalse(result.message.contains("文字已保留"))
        assertNull(DraftStore.load(f.context, "a"))
    }

    @Test fun lateSuccessDoesNotClearANewerRecording() {
        val f = Fixture()
        val delivery = CaptureDelivery { _, old ->
            DraftStore.clear(f.context, old.id, "a")
            DraftStore.completeCapture(f.context, "new", "/a", null, "a")
            "session-a"
        }
        delivery.deliver(f.context, delivery.prepare(f.context, f.a, "old", "/a"))
        assertEquals("new", DraftStore.load(f.context, "a")?.text)
    }

    @Test fun secondConcurrentCaptureCannotStartANewPostOrReplaceText() {
        val f = Fixture()
        val delivery = CaptureDelivery { _, _ -> "session" }
        val first = delivery.prepare(f.context, f.a, "first", "/a")
        assertTrue(runCatching { delivery.prepare(f.context, f.b, "second", "/b") }.isFailure)
        assertNull(DraftStore.load(f.context, "b"))
        delivery.deliver(f.context, first)
    }
}
