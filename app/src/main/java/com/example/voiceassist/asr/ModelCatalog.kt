package com.example.voiceassist.asr

data class ModelFile(val path: String, val size: Long, val sha256: String)

/** Pinned to the existing sherpa release. Both hosts serve the same checked bytes. */
object ModelCatalog {
    const val ID = "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25"
    private const val HF_REVISION = "68818b2313fe77bd06f6a7c5068ff3ef59d02b8a"
    private const val MS_REVISION = "de9e449eb376dcb472c1ce8141fbae8d524fabbd"
    val files = listOf(
        ModelFile("conv_frontend.onnx", 44148281, "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e"),
        ModelFile("encoder.int8.onnx", 182491662, "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9"),
        ModelFile("decoder.int8.onnx", 755914231, "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771"),
        ModelFile("tokenizer/merges.txt", 1671853, "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"),
        ModelFile("tokenizer/vocab.json", 2776833, "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"),
        ModelFile("tokenizer/tokenizer_config.json", 12487, "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c"),
    )
    val totalBytes = files.sumOf { it.size }

    internal enum class Source {
        MODELSCOPE, HUGGING_FACE;

        fun url(file: ModelFile): String = when (this) {
            MODELSCOPE -> {
                val path = if (file.path.startsWith("tokenizer/")) file.path else "model_0.6B/${file.path}"
                "https://modelscope.cn/models/zengshuishui/Qwen3-ASR-onnx/resolve/$MS_REVISION/$path"
            }
            HUGGING_FACE -> "https://huggingface.co/csukuangfj2/$ID/resolve/$HF_REVISION/${file.path}"
        }
    }
}
