package com.example.voiceassist.asr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import com.example.voiceassist.VoiceTiming
import com.example.voiceassist.data.HotwordStore
import com.example.voiceassist.data.VocabMigration
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * 端侧语音识别引擎（进程级单例，见 [AsrEngine]）：sherpa-onnx + Qwen3-ASR-0.6B int8。
 *
 * - 模型由设置页下载到应用私有目录；助手服务/输入法创建时预热（冷启动加载约需数十秒）
 * - 麦克风 16kHz 单声道 PCM 采集；700ms 静音切段回显，2s 静音通知控制器结束整次录音
 * - 热词：识别器级 context 偏置（[HotwordStore]），变更后后台重建识别器
 * - 输出自带标点，直接进词库纠错
 * - 防回显：极短音频不解码；热词表回显/模板词输出按空结果处理（[AsrHotwordLeakSanitizer]）
 */
class VoiceEngine internal constructor(private val appContext: Context) {

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var recognizer: OfflineRecognizer? = null
    @Volatile private var hotwords: String = ""

    private var record: AudioRecord? = null
    private var captureThread: Thread? = null
    private val capturing = AtomicBoolean(false)
    private val chunks = ArrayList<FloatArray>()
    private val sampleRate = 16000

    // 边录边解：停顿检测 → 已完成段落派后台解码；每个音频块恰好属于一个段（连续无缝）
    private val splitter = PauseSplitter()
    private class SegmentResult(val range: PauseSplitter.Range, @Volatile var text: String?)
    private val segmentLock = Any()
    private val segments = ArrayList<SegmentResult>()
    @Volatile private var runId = 0

    val isListening: Boolean get() = capturing.get()
    val isModelReady: Boolean get() = recognizer != null

    /** 确保模型已加载。已就绪则立即回调；首次在后台线程加载并记录耗时。 */
    fun ensureRecognizer(onReady: () -> Unit, onError: (String) -> Unit) {
        executor.execute {
            try {
                VocabMigration.run(appContext)
                if (recognizer == null) {
                    if (!ModelDownloadService.store(appContext).isReady()) {
                        onError("语音模型尚未下载，请打开设置 → 语音 → 离线语音模型")
                        return@execute
                    }
                    val t0 = System.currentTimeMillis()
                    hotwords = HotwordStore.asrHotwords(appContext)
                    recognizer = OfflineRecognizer(config = qwenConfig(hotwords))
                    Log.i(TAG, "Qwen3-ASR 加载完成 ${System.currentTimeMillis() - t0}ms, " +
                        "热词 ${countHotwords(hotwords)} 个")
                }
                onReady()
            } catch (t: Throwable) {
                Log.e(TAG, "模型加载失败", t)
                onError("模型加载失败：${t.message}")
            }
        }
    }

    /** 热词变更后重建识别器（后台）；未加载过则等首次预热自然带上最新热词。 */
    fun refreshHotwords() {
        executor.execute {
            if (recognizer == null) return@execute
            try {
                val next = HotwordStore.asrHotwords(appContext)
                if (next == hotwords) return@execute
                val t0 = System.currentTimeMillis()
                val previous = recognizer
                recognizer = OfflineRecognizer(config = qwenConfig(next))
                previous?.release()
                hotwords = next
                Log.i(TAG, "热词更新，识别器已重建 ${System.currentTimeMillis() - t0}ms, " +
                    "热词 ${countHotwords(next)} 个")
            } catch (t: Throwable) {
                Log.e(TAG, "热词重建失败，保留原识别器", t)
            }
        }
    }

    private fun qwenConfig(hotwords: String) = OfflineRecognizerConfig(
        modelConfig = OfflineModelConfig(
            qwen3Asr = OfflineQwen3AsrModelConfig(
                convFrontend = "${modelDirectory}/conv_frontend.onnx",
                encoder = "${modelDirectory}/encoder.int8.onnx",
                decoder = "${modelDirectory}/decoder.int8.onnx",
                tokenizer = "${modelDirectory}/tokenizer",
                hotwords = hotwords,
                maxNewTokens = 512,
            ),
            numThreads = 4,
        ),
    )

    private val modelDirectory: String get() = ModelDownloadService.store(appContext).directory.absolutePath

    /** 开始录音。停顿闭合的段落会在后台预解码，[onPartial] 随段落完成陆续给出已解码文本。 */
    fun startListening(
        onStarted: () -> Unit,
        onPartial: (String) -> Unit,
        onError: (String) -> Unit,
        onSpeechEnd: () -> Unit,
    ) {
        if (capturing.get()) { onError("麦克风正被占用"); return }
        val granted = appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            onError("麦克风权限未授权")
            return
        }
        stopCapture()
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onError("AudioRecord 初始化失败")
            return
        }
        val rec = try { AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf * 2, sampleRate)
        ) } catch (t: Exception) { onError("麦克风初始化失败：${t.message}"); return }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            onError("AudioRecord 初始化失败")
            return
        }
        synchronized(chunks) { chunks.clear() }
        splitter.reset()
        synchronized(segmentLock) { segments.clear() }
        record = rec
        try {
            rec.startRecording()
            check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "麦克风未进入录音状态" }
        } catch (t: Exception) {
            record = null
            rec.release()
            onError("无法开始录音：${t.message}")
            return
        }
        capturing.set(true)
        onStarted()
        captureThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = ShortArray(1600) // 100ms @16kHz
            val endpoint = SpeechEndDetector(sampleRate)
            while (capturing.get()) {
                val n = try { rec.read(buf, 0, buf.size) } catch (t: Exception) {
                    if (capturing.getAndSet(false)) onError("麦克风读取失败：${t.message}")
                    break
                }
                if (n <= 0) {
                    if (capturing.getAndSet(false)) onError("麦克风读取失败：$n")
                    break
                }
                val f = FloatArray(n)
                for (i in 0 until n) f[i] = buf[i] / 32768.0f
                synchronized(chunks) { chunks.add(f) }
                val level = rms(f)
                val closed = synchronized(splitter) { splitter.feed(level); splitter.popClosed() }
                for (r in closed) dispatchDecode(r, onPartial)
                if (endpoint.feed(level, n)) onSpeechEnd()
            }
        }.apply { name = "voice-capture" }.also { it.start() }
    }

    /** 停止录音并整段解码出最终版（可能为空串）。 */
    fun stopListening(onFinal: (String) -> Unit, onError: (String) -> Unit) {
        if (!capturing.get() && record == null) {
            onFinal("")
            return
        }
        stopCapture()
        val snapshot = synchronized(chunks) {
            val c = ArrayList(chunks)
            chunks.clear()
            c
        }
        val myRun = runId
        executor.execute {
            try {
                val rec = recognizer
                if (rec == null) {
                    onError("识别器初始化中，请稍后重试")
                    return@execute
                }
                val t0 = System.currentTimeMillis()
                val hotwordList = hotwords.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val parts = synchronized(segmentLock) { segments.toList() }
                // 已派段未出结果的（加载中/解码失败）在终稿补解；tail 只解最后未派部分
                var tailStart = 0
                val sb = ArrayList<String>(parts.size + 1)
                for (p in parts) {
                    val t = p.text ?: try {
                        decodeClean(rec, snapshot.subList(p.range.start, p.range.end), hotwordList)
                    } catch (t: Throwable) {
                        Log.w(TAG, "段终稿补解失败 ${p.range}", t)
                        ""
                    }
                    if (t.isNotEmpty()) sb += t
                    tailStart = maxOf(tailStart, p.range.end)
                }
                if (snapshot.size > tailStart) {
                    val tail = decode(rec, snapshot.subList(tailStart, snapshot.size))
                    if (tail.isNotEmpty()) sb += tail
                }
                var text = joinSegments(sb)
                // 防回显：热词表回显/模板词输出按空结果处理
                text = AsrHotwordLeakSanitizer.sanitize(
                    text, hotwords.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                )
                VoiceTiming.mark("recording.decoded")
                Log.i(TAG, "最终解码 ${System.currentTimeMillis() - t0}ms, " +
                    "${snapshot.size / 10.0}s 音频, ${parts.size} 段(尾解 ${snapshot.size - tailStart} 块), ${text.length} 字")
                if (myRun == runId) onFinal(text)
            } catch (t: Throwable) {
                Log.e(TAG, "识别失败", t)
                onError("识别失败：${t.message}")
            }
        }
    }

    /** 派解一个已完成段：拷贝音频块入队，解码完成后回填文本并推送 partial。 */
    private fun dispatchDecode(range: PauseSplitter.Range, onPartial: (String) -> Unit) {
        val audio = synchronized(chunks) { ArrayList(chunks.subList(range.start, range.end)) }
        val seg = synchronized(segmentLock) { SegmentResult(range, null).also { segments.add(it) } }
        val myRun = runId
        val hotwordList = hotwords.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        executor.execute {
            val rec = recognizer
            val text = if (rec == null) null else try {
                decodeClean(rec, audio, hotwordList)
            } catch (t: Throwable) {
                Log.w(TAG, "段解码失败，终稿时重试", t)
                null
            }
            var partialText = ""
            synchronized(segmentLock) {
                if (runId == myRun) {
                    seg.text = text
                    partialText = joinSegments(segments.mapNotNull { it.text })
                }
            }
            if (runId == myRun && partialText.isNotEmpty()) onPartial(partialText)
        }
    }

    fun cancelListening() {
        runId++
        stopCapture()
        synchronized(chunks) { chunks.clear() }
        splitter.reset()
        synchronized(segmentLock) { segments.clear() }
    }

    private fun decode(rec: OfflineRecognizer, chunks: List<FloatArray>): String {
        val stream = rec.createStream()
        for (c in chunks) stream.acceptWaveform(c, sampleRate)
        rec.decode(stream)
        val text = rec.getResult(stream).text.trim()
        stream.release()
        return text
    }

    /** 解码 + 分片级防回显：短段是热词表/模板词回显的高发场景，在每个分片上就过滤。 */
    private fun decodeClean(
        rec: OfflineRecognizer,
        audio: List<FloatArray>,
        hotwordList: List<String>,
    ): String {
        val text = decode(rec, audio)
        if (text.isEmpty() || isTemplateEcho(text)) return ""
        return AsrHotwordLeakSanitizer.sanitize(text, hotwordList)
    }

    private fun rms(f: FloatArray): Float {
        var s = 0.0
        for (v in f) s += v.toDouble() * v
        return sqrt(s / f.size).toFloat()
    }

    private fun countHotwords(hotwords: String) = hotwords.split(",").count { it.isNotBlank() }

    private fun stopCapture() {
        val stopStarted = VoiceTiming.now()
        val hadCapture = record != null
        capturing.set(false)
        record?.let { runCatching { it.stop() } }
        captureThread?.let { t -> if (t !== Thread.currentThread()) runCatching { t.join(2000) } }
        captureThread = null
        record?.let { r ->
            runCatching { r.stop() }
            r.release()
        }
        record = null
        if (hadCapture) VoiceTiming.mark("capture.stopped", stopStarted)
    }

    companion object {
        private const val TAG = "VoiceAssist"
    }
}

/**
 * 进程级共享引擎：助手会话、主界面测试、语音输入法（IME）都拿同一实例，
 * 模型一次加载全进程可用。助手服务与 IME 创建时各自触发预热即可。
 */
object AsrEngine {
    @Volatile
    private var instance: VoiceEngine? = null

    fun get(context: Context): VoiceEngine =
        instance ?: synchronized(this) {
            instance ?: VoiceEngine(context.applicationContext).also { instance = it }
        }
}
