package com.example.voiceassist.recording

import org.junit.Assert.*
import org.junit.Test

class CaptureReviewTest {
    @Test fun recognitionWaitsForChoiceAndOnlyOneActionCanConsumeIt() {
        val review = CaptureReview()
        assertNull(review.choose())
        review.complete("完整识别结果")
        assertEquals("完整识别结果", review.text)
        assertEquals("完整识别结果", review.choose())
        assertNull(review.choose())
        review.complete("迟到文字")
        assertNull(review.text)
    }
    @Test fun cancelBeforeOrAfterRecognitionDropsLateResults() {
        repeat(2) { after ->
            val review = CaptureReview()
            if (after == 1) review.complete("识别结果")
            review.cancel()
            review.complete("迟到结果")
            assertNull(review.choose())
            assertNull(review.text)
        }
    }
    @Test fun emptyResultCannotBeSentOrFilled() {
        val review = CaptureReview()
        review.complete("  ")
        assertNull(review.choose())
    }
}
