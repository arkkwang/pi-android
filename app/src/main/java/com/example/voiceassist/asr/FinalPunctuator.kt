package com.example.voiceassist.asr

import android.content.Context
import android.util.Log
import com.example.voiceassist.VoiceTiming
import com.k2fsa.sherpa.onnx.OfflinePunctuation
import com.k2fsa.sherpa.onnx.OfflinePunctuationConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuationModelConfig

/** Engine-owned; call only on its serial worker, after lexicon correction, never for partial text. */
internal class FinalPunctuator(context: Context) {
    private val assets = context.applicationContext.assets
    private var model: OfflinePunctuation? = null
    // A failed initialization is not retried on every recording. A new app process can try again.
    private var loadFailed = false

    fun restore(text: String): String {
        if (text.isBlank() || loadFailed) return text
        val started = VoiceTiming.now()
        return punctuateOrOriginal(text, {
            val punct = model ?: loadModel().also { model = it }
            val result = punct.addPunctuation(text)
            VoiceTiming.mark("punctuation.predicted chars=${text.length}", started)
            result
        }, { failure ->
            Log.w("VoiceAssist", "标点恢复失败，保留原文", failure)
        })
    }

    private fun loadModel(): OfflinePunctuation {
        val started = VoiceTiming.now()
        try {
            return OfflinePunctuation(assets, OfflinePunctuationConfig(
                model = OfflinePunctuationModelConfig(ctTransformer = MODEL_PATH, numThreads = 2),
            )).also { VoiceTiming.mark("punctuation.loaded", started) }
        } catch (failure: Throwable) {
            loadFailed = true
            throw failure
        }
    }

    companion object {
        const val MODEL_PATH = "sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8/model.int8.onnx"
    }
}
