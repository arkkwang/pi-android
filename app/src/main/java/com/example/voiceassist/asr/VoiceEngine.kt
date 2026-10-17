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
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * 端侧语音识别引擎（进程级单例，见 [AsrEngine]）：sherpa-onnx + SenseVoice int8（中英为主）。
 *
 * - 模型直接从 APK assets 加载；助手服务/输入法创建时预热，用户触发时通常已就绪
 * - 麦克风 16kHz 单声道 PCM 采集
 * - 边录边出字：录音期间每 ~0.8s 解码刷新显示（[startListening] 的 onPartial），停止后出
 *   最终版（[stopListening]）
 * - 停顿分句：静音 ≥700ms 切一段，各段独立解码，段间以空格连接（[PauseSplitter]，按 100ms
 *   块 RMS 判定）；全程未切出段时退回整段解码，行为等同不分句
 * - 模型加载、部分解码、最终解码共用单线程，天然串行，无并发访问问题
 *
 * 所有回调都在后台线程触发，调用方需自行切到 UI 线程。
 */
class VoiceEngine internal constructor(context: Context) {

    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var recognizer: OfflineRecognizer? = null

    private var record: AudioRecord? = null
    private var captureThread: Thread? = null
    private val capturing = AtomicBoolean(false)
    private val chunks = ArrayList<FloatArray>()
    private val sampleRate = 16000

    // 停顿分句：capture 线程喂 RMS，解码线程读段区间并缓存已完成段的文本
    private val splitter = PauseSplitter()
    private val closedTexts = ArrayList<String>()
    private val finalPunctuator = FinalPunctuator(appContext)

    // 部分解码调度：保证同一时刻最多一个部分解码任务在队列里
    private val partialPending = AtomicBoolean(false)
    private var lastPartialAt = 0L
    @Volatile private var session = 0 // 递增会话号，抑制过期部分解码回调

    val isListening: Boolean get() = capturing.get()
    val isModelReady: Boolean get() = recognizer != null

    /** 确保模型已加载。已就绪则立即回调；首次在后台线程加载并记录耗时。 */
    fun ensureRecognizer(onReady: () -> Unit, onError: (String) -> Unit) {
        executor.execute {
            try {
                if (recognizer == null) {
                    val t0 = System.currentTimeMillis()
                    val cfg = OfflineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = sampleRate, featureDim = 80),
                        modelConfig = OfflineModelConfig(
                            senseVoice = OfflineSenseVoiceModelConfig(
                                model = "$MODEL_DIR/model.int8.onnx",
                                // 空串 = 自动检测中英；固定中文可改 "zh"，英文 "en"
                                language = "",
                                useInverseTextNormalization = true,
                            ),
                            tokens = "$MODEL_DIR/tokens.txt",
                            numThreads = 4,
                            modelType = "sense-voice",
                        ),
                    )
                    recognizer = OfflineRecognizer(appContext.assets, cfg)
                    Log.i(TAG, "模型加载完成 ${System.currentTimeMillis() - t0}ms")
                }
                onReady()
            } catch (t: Throwable) {
                Log.e(TAG, "模型加载失败", t)
                onError("模型加载失败：${t.message}")
            }
        }
    }

    /**
     * 开始录音。onPartial 会在录音期间被多次调用（后台线程），内容为截至当前的全部文本；
     * 停止后 [stopListening] 给出最终版。
     */
    fun startListening(
        onStarted: () -> Unit,
        onPartial: (String) -> Unit,
        onError: (String) -> Unit,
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
        synchronized(splitter) { splitter.reset(); closedTexts.clear() }
        lastPartialAt = 0L
        session++
        val mySession = session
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
                synchronized(splitter) { splitter.feed(rms(f)) }
                maybeSubmitPartial(mySession, onPartial)
            }
        }.apply { name = "voice-capture" }.also { it.start() }
    }

    /** 录音期间按 [PARTIAL_INTERVAL_MS] 节流提交增量解码，显示“说到哪出到哪”。 */
    private fun maybeSubmitPartial(mySession: Int, onPartial: (String) -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastPartialAt < PARTIAL_INTERVAL_MS) return
        if (!partialPending.compareAndSet(false, true)) return
        lastPartialAt = now
        val snapshot = synchronized(chunks) { ArrayList(chunks) }
        if (snapshot.isEmpty()) {
            partialPending.set(false)
            return
        }
        executor.execute {
            try {
                val rec = recognizer ?: return@execute
                if (mySession != session) return@execute // 会话已换代，丢弃过期部分结果
                // 已关段只解码一次并缓存；进行中段每次重解，前缀直接复用
                val pending = synchronized(splitter) {
                    val cs = splitter.closed()
                    if (cs.size > closedTexts.size) cs.drop(closedTexts.size) else emptyList()
                }
                for (r in pending) {
                    val t = decodeRange(rec, snapshot, r)
                    synchronized(splitter) { closedTexts.add(t) }
                }
                val open = synchronized(splitter) { splitter.openRange() }
                    ?.let { decodeRange(rec, snapshot, it) }
                    .orEmpty()
                val prefix = synchronized(splitter) { closedTexts.joinToString(" ") }
                // 全程未切出段（阈值不适应环境等）→ 退回整段解码，行为等同不分句
                val text = when {
                    prefix.isEmpty() && open.isEmpty() ->
                        decodeRange(rec, snapshot, PauseSplitter.Range(0, snapshot.size))
                    else -> joinSegments(listOf(prefix, open))
                }
                if (mySession == session && capturing.get() && text.isNotEmpty()) onPartial(text)
            } catch (t: Throwable) {
                Log.w(TAG, "部分解码失败: ${t.message}")
            } finally {
                partialPending.set(false)
            }
        }
    }

    /** 停止录音并整句解码出最终版（可能为空串）。 */
    fun stopListening(onFinal: (String) -> Unit, onError: (String) -> Unit) {
        if (!capturing.get() && record == null) {
            onFinal("")
            return
        }
        stopCapture()
        session++ // 使在途部分解码失效
        val snapshot = synchronized(chunks) {
            val c = ArrayList(chunks)
            chunks.clear()
            c
        }
        executor.execute {
            try {
                val rec = recognizer
                if (rec == null) {
                    onError("识别器未初始化")
                    return@execute
                }
                val t0 = System.currentTimeMillis()
                val ranges = synchronized(splitter) { splitter.finish() }
                val texts = ArrayList<String>(synchronized(splitter) { closedTexts })
                for (k in texts.size until ranges.size) texts += decodeRange(rec, snapshot, ranges[k])
                val text = if (ranges.isEmpty()) decodeRange(rec, snapshot, PauseSplitter.Range(0, snapshot.size))
                    else joinSegments(texts)
                Log.i(TAG, "最终解码 ${System.currentTimeMillis() - t0}ms, ${snapshot.size * 100 / sampleRate}s 音频, ${ranges.size} 段")
                onFinal(text)
            } catch (t: Throwable) {
                Log.e(TAG, "识别失败", t)
                onError("识别失败：${t.message}")
            }
        }
    }

    /** Called by RecordingController on this engine's worker after lexicon correction. */
    internal fun punctuateFinal(text: String): String = finalPunctuator.restore(text)

    fun cancelListening() {
        session++
        stopCapture()
        synchronized(chunks) { chunks.clear() }
        synchronized(splitter) { splitter.reset(); closedTexts.clear() }
    }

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
        if (hadCapture) VoiceTiming.mark("capture.stopped",stopStarted)
    }

    /** 解码 [range] 指定的 chunk 区间，返回去空白后的文本。 */
    private fun decodeRange(rec: OfflineRecognizer, chunks: List<FloatArray>, range: PauseSplitter.Range): String {
        if (range.end <= range.start) return ""
        val stream = rec.createStream()
        for (k in range.start until minOf(range.end, chunks.size)) stream.acceptWaveform(chunks[k], sampleRate)
        rec.decode(stream)
        val text = rec.getResult(stream).text.trim()
        stream.release()
        return text
    }

    private fun rms(f: FloatArray): Float {
        var s = 0.0
        for (v in f) s += v.toDouble() * v
        return sqrt(s / f.size).toFloat()
    }

    companion object {
        const val MODEL_DIR = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09"
        const val PARTIAL_INTERVAL_MS = 800L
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
