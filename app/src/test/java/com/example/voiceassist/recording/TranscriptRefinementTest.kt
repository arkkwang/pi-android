package com.example.voiceassist.recording

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class TranscriptRefinementTest {
    private fun CountDownLatch.awaitResult() { assertTrue("callback did not arrive", await(2, TimeUnit.SECONDS)) }

    @Test fun successCompletesOnceWithRefinedText() {
        TranscriptRefinement().use { runner ->
            val result = AtomicReference<TranscriptRefinement.Result>()
            val done = CountDownLatch(1)
            val calls = AtomicInteger()
            val pending = runner.start("我想。 加登录。", refine = { "我想加登录。" }) {
                result.set(it); calls.incrementAndGet(); done.countDown()
            }
            done.awaitResult()
            pending.useOriginal()
            assertEquals("我想加登录。", result.get().text)
            assertEquals(TranscriptRefinement.Outcome.REFINED, result.get().outcome)
            assertEquals(1, calls.get())
        }
    }

    @Test fun deadlineReturnsOriginalAndLateModelCannotReplaceItOrBlockNextRecording() {
        TranscriptRefinement().use { runner ->
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val exited = CountDownLatch(1)
            val completed = CountDownLatch(1)
            val calls = AtomicInteger()
            val result = AtomicReference<TranscriptRefinement.Result>()
            try {
                runner.start("原文", timeoutMs = 100, refine = {
                    started.countDown()
                    // Model code that does not honor interrupts must not block delivery or accumulate work.
                    while (release.count > 0) { try { release.await() } catch (_: InterruptedException) {} }
                    exited.countDown()
                    "迟到的文字"
                }) { result.set(it); calls.incrementAndGet(); completed.countDown() }
                started.awaitResult(); completed.awaitResult()
                assertEquals("原文", result.get().text)
                assertEquals(TranscriptRefinement.Outcome.TIMED_OUT, result.get().outcome)
                val next = CountDownLatch(1)
                runner.start("下一条", refine = { error("must not queue") }) {
                    assertEquals("下一条", it.text)
                    assertEquals(TranscriptRefinement.Outcome.UNAVAILABLE, it.outcome)
                    next.countDown()
                }
                next.awaitResult()
            } finally { release.countDown() }
            exited.awaitResult()
            assertEquals(1, calls.get())
        }
    }

    @Test fun skipUsesOriginalAndCancellationProducesNoDelivery() {
        for (skip in listOf(true, false)) TranscriptRefinement().use { runner ->
            val started = CountDownLatch(1)
            val exited = CountDownLatch(1)
            val calls = AtomicInteger()
            val pending = runner.start("可用原文", refine = { cancelled ->
                started.countDown()
                try { CountDownLatch(1).await() } catch (_: InterruptedException) {}
                assertTrue(cancelled())
                exited.countDown()
                "迟到结果"
            }) { assertEquals("可用原文", it.text); calls.incrementAndGet() }
            started.awaitResult()
            if (skip) pending.useOriginal() else pending.cancel()
            exited.awaitResult()
            assertEquals(if (skip) 1 else 0, calls.get())
        }
    }

    @Test fun failureAndEmptyOutputKeepUsableTranscript() {
        for (fails in listOf(true, false)) TranscriptRefinement().use { runner ->
            val done = CountDownLatch(1)
            runner.start("原文", refine = { if (fails) throw IllegalStateException("unavailable") else " " }) {
                assertEquals("原文", it.text)
                assertEquals(TranscriptRefinement.Outcome.UNAVAILABLE, it.outcome)
                done.countDown()
            }
            done.awaitResult()
        }
    }
}
