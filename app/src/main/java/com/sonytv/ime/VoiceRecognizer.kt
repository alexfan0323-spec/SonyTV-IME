package com.sonytv.ime

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 基于 Sherpa-ONNX 的电视端纯离线中英双语流式语音识别引擎。
 * - 使用 sherpa-onnx-streaming-zipformer-small-bilingual-zh-en (int8)
 * - 支持中文、英文及中英混合实时流式识别
 * - 自动支持静音端点检测（说完停顿自动结束并上屏）与手动点击停止
 */
class VoiceRecognizer(private val context: Context) {

    companion object {
        private const val SAMPLE_RATE = 16000
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val isRecording = AtomicBoolean(false)

    @Volatile
    private var recognizer: OnlineRecognizer? = null

    @Volatile
    private var initError: String? = null

    fun isListening(): Boolean = isRecording.get()

    fun hasRecordPermission(): Boolean {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    /** 异步预加载模型，避免首次点击语音键卡顿 */
    fun preloadAsync() {
        executor.execute { ensureInitialized() }
    }

    private fun ensureInitialized(): OnlineRecognizer? {
        recognizer?.let { return it }
        return try {
            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(
                    sampleRate = SAMPLE_RATE,
                    featureDim = 80
                ),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "asr/encoder.int8.onnx",
                        decoder = "asr/decoder.onnx",
                        joiner = "asr/joiner.int8.onnx"
                    ),
                    tokens = "asr/tokens.txt",
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                    modelType = "zipformer"
                ),
                endpointConfig = EndpointConfig(
                    rule1 = EndpointRule(false, 2.8f, 0.0f),
                    rule2 = EndpointRule(true, 1.3f, 0.0f),
                    rule3 = EndpointRule(false, 0.0f, 15.0f)
                ),
                enableEndpoint = true,
                decodingMethod = "greedy_search"
            )
            val rec = OnlineRecognizer(assetManager = context.assets, config = config)
            recognizer = rec
            initError = null
            rec
        } catch (e: Throwable) {
            initError = e.message ?: "模型初始化失败"
            null
        }
    }

    /**
     * 开始录音与流式识别。
     * @param onPartial 实时识别中的中英文文本
     * @param onFinal 识别完成（手动停止或静音停顿）时的最终文本
     * @param onError 权限缺失或录音异常回调
     */
    fun start(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (!hasRecordPermission()) {
            onError(context.getString(R.string.voice_no_perm))
            return
        }
        if (!isRecording.compareAndSet(false, true)) return

        executor.execute {
            val rec = ensureInitialized()
            if (rec == null) {
                isRecording.set(false)
                onError(context.getString(R.string.voice_init_fail, initError ?: "unknown"))
                return@execute
            }

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                isRecording.set(false)
                onError(context.getString(R.string.voice_mic_fail))
                return@execute
            }

            val bufferSize = (minBuf * 2).coerceAtLeast(SAMPLE_RATE / 2)
            var audioRecord: AudioRecord? = null
            val stream = rec.createStream()
            var lastText = ""

            try {
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    isRecording.set(false)
                    onError(context.getString(R.string.voice_mic_fail))
                    return@execute
                }

                audioRecord.startRecording()
                val shortBuf = ShortArray(1600) // 100ms 块
                val floatBuf = FloatArray(1600)

                while (isRecording.get()) {
                    val read = audioRecord.read(shortBuf, 0, shortBuf.size)
                    if (read > 0) {
                        for (i in 0 until read) {
                            floatBuf[i] = shortBuf[i] / 32768.0f
                        }
                        val chunk = if (read == floatBuf.size) floatBuf else floatBuf.copyOf(read)
                        stream.acceptWaveform(chunk, SAMPLE_RATE)
                        while (rec.isReady(stream)) {
                            rec.decode(stream)
                        }
                        val current = formatBilingualText(rec.getResult(stream).text)
                        if (current != lastText) {
                            lastText = current
                            onPartial(current)
                        }
                        if (rec.isEndpoint(stream) && lastText.isNotEmpty()) {
                            isRecording.set(false)
                            break
                        }
                    }
                }

                // 结束前再冲刷尾帧，确保最后一个字不丢失
                stream.inputFinished()
                while (rec.isReady(stream)) {
                    rec.decode(stream)
                }
                val finalText = formatBilingualText(rec.getResult(stream).text).ifEmpty { lastText }
                onFinal(finalText)
            } catch (e: Throwable) {
                onError(context.getString(R.string.voice_err, e.message ?: "retry"))
            } finally {
                isRecording.set(false)
                try {
                    audioRecord?.stop()
                } catch (_: Exception) {
                }
                try {
                    audioRecord?.release()
                } catch (_: Exception) {
                }
                try {
                    stream.release()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun stop() {
        isRecording.set(false)
    }

    fun release() {
        isRecording.set(false)
        executor.execute {
            try {
                recognizer?.release()
            } catch (_: Exception) {
            }
            recognizer = null
        }
    }

    /** 清理中英双语模型输出的多余空格，保留英文单词间空格 */
    private fun formatBilingualText(raw: String): String {
        return raw.trim()
            .replace(Regex("(?<=[\\u4e00-\\u9fa5])\\s+(?=[\\u4e00-\\u9fa5])"), "")
            .replace(Regex("\\s{2,}"), " ")
    }
}
