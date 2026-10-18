package com.example.voiceassist.asr

/** Independent of the 700 ms decode splitter. Durations use captured samples. */
internal class SpeechEndDetector(private val sampleRate: Int = 16000) {
    private var speechSamples = 0
    private var silenceSamples = 0
    private var heardSpeech = false
    private var ended = false

    /** A short noise burst or silence before the user starts must not finish recording. */
    fun feed(rms: Float, samples: Int): Boolean {
        if (ended || samples <= 0) return false
        if (rms >= 0.0035f) {
            speechSamples += samples
            if (speechSamples >= sampleRate / 5) heardSpeech = true
            silenceSamples = 0
        } else {
            if (!heardSpeech) speechSamples = 0
            else silenceSamples += samples
        }
        if (heardSpeech && silenceSamples >= sampleRate * 2) {
            ended = true
            return true
        }
        return false
    }
}
