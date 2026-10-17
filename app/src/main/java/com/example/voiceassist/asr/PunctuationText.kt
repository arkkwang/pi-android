package com.example.voiceassist.asr

/**
 * Accept only punctuation insertions. Keep original characters (including case, existing punctuation,
 * and whitespace); discard tokenizer-added spaces. Any deletion/rewrite rejects the entire result.
 */
internal fun punctuationOnly(original: String, predicted: String): String {
    if (original.isBlank() || predicted.isBlank()) return original
    val out = StringBuilder()
    var i = 0
    var j = 0
    while (j < predicted.length) {
        val c = predicted[j]
        // Native tokenization may add/remove spaces, especially around English and Chinese.
        if (c.isWhitespace()) { j++; continue }
        var next = i
        while (next < original.length && original[next].isWhitespace()) next++
        // New punctuation belongs before the original gap between words/segments.
        if (c in INSERTABLE_PUNCTUATION && (next >= original.length || c != original[next])) {
            out.append(c)
            j++
            continue
        }
        while (i < original.length && original[i].isWhitespace()) out.append(original[i++])
        if (i >= original.length || original[i] != c) return original
        out.append(c)
        i++
        j++
    }
    while (i < original.length && original[i].isWhitespace()) out.append(original[i++])
    return if (i == original.length) out.toString() else original
}

/** A punctuation failure must not discard an otherwise usable transcription. */
internal fun punctuateOrOriginal(
    original: String,
    predict: (String) -> String,
    onFailure: (Throwable) -> Unit = {},
): String {
    if (original.isBlank()) return original
    return try {
        punctuationOnly(original, predict(original))
    } catch (failure: Throwable) {
        onFailure(failure)
        original
    }
}

private const val INSERTABLE_PUNCTUATION = "，。？！、；：,.?!;:"
