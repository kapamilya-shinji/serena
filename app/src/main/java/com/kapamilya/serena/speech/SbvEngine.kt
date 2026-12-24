package com.kapamilya.serena.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.speech.tts.TextToSpeech
import android.util.Log
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer

/**
 * Style-Bert-VITS2 (JP-Extra), experimental, run on the phone with ONNX Runtime.
 *
 * Files come from the sbv2-api project's own model page on Hugging Face (googlefan/sbv2_onnx_models):
 * - deberta.onnx: ku-nlp/deberta-v2-large-japanese-char-wwm (CC BY-SA 4.0), about 1.3 GB
 * - tokenizer.json for it
 * - model_tsukuyomi.onnx + style_vectors_tsukuyomi.json: the Tsukuyomi-chan voice
 *   (つくよみちゃん, CV.夢前黎; a real voice actor's voice, used under Tsukuyomi-chan's terms)
 * They are downloaded once, only when the user chooses this mode. Japanese only.
 * The text processing follows sbv2-api's sbv2_core; Open JTalk comes from Serena's own build.
 */
object SbvEngine {
    private const val TAG = "SbvEngine"
    private const val BASE = "https://huggingface.co/googlefan/sbv2_onnx_models/resolve/main/"
    private val FILES = listOf("tokenizer.json", "style_vectors_tsukuyomi.json", "model_tsukuyomi.onnx", "deberta.onnx")
    private const val DOWNLOAD_KEY = "sbv2:tsukuyomi"
    private const val NEED_FREE_BYTES = 2_200_000_000L
    private const val MIN_TOTAL_RAM = 5_500_000_000L
    private const val SAMPLE_RATE = 44100

    @Volatile private var env: OrtEnvironment? = null
    @Volatile private var bert: OrtSession? = null
    @Volatile private var vits: OrtSession? = null
    @Volatile private var speakFailureAnnounced = false
    @Volatile private var styleVector: FloatArray? = null
    @Volatile private var vocab: Map<String, Long>? = null
    @Volatile private var unkId: Long = 1
    @Volatile private var text: SbvTextProcessor? = null
    @Volatile private var failureAnnounced = false
    @Volatile private var redownloaded = false

    private fun dir(ctx: Context) = File(KapamilyaVoiceDownloader.storageContext(ctx).filesDir, "sbv2")

    fun isDownloaded(ctx: Context): Boolean =
        FILES.all { File(dir(ctx), it).length() > 1000L } && File(dir(ctx), "deberta.onnx").length() > 1_000_000_000L

    private fun say(ctx: Context, resId: Int) {
        val t = ctx.getString(resId)
        Handler(Looper.getMainLooper()).post {
            try { SerenaScreenReaderService.instance?.speak(t, TextToSpeech.QUEUE_ADD) } catch (_: Throwable) {}
        }
    }

    private fun enoughMemory(ctx: Context): Boolean = try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi); mi.totalMem >= MIN_TOTAL_RAM
    } catch (_: Throwable) { true }

    /** Called when the mode is chosen: checks the phone, then starts the one-time download. */
    fun ensureReadyAsync(context: Context) {
        val ctx = context.applicationContext ?: context
        loadGaveUp = false
        failureAnnounced = false
        if (!enoughMemory(ctx)) { say(ctx, R.string.sbv2_not_enough_memory); return }
        if (!SbvJTalkFrontend.available) { SerenaDiagnostics.record(ctx, "Style-Bert-VITS2", null, "Open JTalk front end not available"); say(ctx, R.string.sbv2_load_failed_report); return }
        if (isDownloaded(ctx)) return
        val d = dir(ctx).apply { mkdirs() }
        val free = try { StatFs(d.absolutePath).availableBytes } catch (_: Throwable) { Long.MAX_VALUE }
        if (free < NEED_FREE_BYTES) { say(ctx, R.string.sbv2_not_enough_space); return }
        say(ctx, R.string.sbv2_downloading)
        KapamilyaVoiceDownloader.runOnce(ctx, DOWNLOAD_KEY, "Style-Bert-VITS2", task = {
            for (name in FILES) {
                val f = File(d, name)
                if (f.length() > (if (name == "deberta.onnx") 1_000_000_000L else 1000L)) continue
                KapamilyaVoiceDownloader.downloadFile(BASE + name, f, minBytes = 1000L)
            }
            isDownloaded(ctx)
        })
    }

    /** 5.15.3: set after a load failed for a reason that a retry can't fix; cleared when the mode is chosen again. */
    @Volatile private var loadGaveUp = false

    @Synchronized
    private fun load(ctx: Context): Boolean {
        if (vits != null) return true
        // 5.15.3: don't try again for every sentence (it failed about once a second before).
        if (loadGaveUp) return false
        return try {
            val d = dir(ctx)
            val e = OrtEnvironment.getEnvironment()
            // 5.15.1: keep the memory peak low while the 1.3 GB BERT model loads: no memory arena,
            // no memory patterns and no graph rewrites (those make extra copies of the weights).
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
                setCPUArenaAllocator(false)
                setMemoryPatternOptimization(false)
                try { addConfigEntry("session.use_device_allocator_for_initializers", "1") } catch (_: Throwable) {}
            }
            val tok = JSONObject(File(d, "tokenizer.json").readText()).getJSONObject("model")
            val vocabJson = tok.get("vocab")
            val map = HashMap<String, Long>()
            if (vocabJson is JSONObject) {
                for (k in vocabJson.keys()) map[k] = vocabJson.getLong(k)
            } else if (vocabJson is org.json.JSONArray) {
                for (i in 0 until vocabJson.length()) map[vocabJson.getJSONArray(i).getString(0)] = i.toLong()
            }
            unkId = map["[UNK]"] ?: 1L
            val sv = JSONObject(File(d, "style_vectors_tsukuyomi.json").readText()).getJSONArray("data").getJSONArray(0)
            styleVector = FloatArray(sv.length()) { sv.getDouble(it).toFloat() }
            text = SbvTextProcessor(ctx)
            bert = e.createSession(File(d, "deberta.onnx").absolutePath, opts)
            vits = e.createSession(File(d, "model_tsukuyomi.onnx").absolutePath, opts)
            vocab = map
            env = e
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Style-Bert-VITS2 could not be loaded: ${t.message}", t)
            try { bert?.close() } catch (_: Throwable) {}
            try { vits?.close() } catch (_: Throwable) {}
            bert = null
            vits = null
            System.gc()
            SerenaDiagnostics.record(ctx, "Style-Bert-VITS2 load", t)
            // Also note the first cause (a NoClassDefFoundError hides the real first failure).
            generateSequence(t.cause) { it.cause }.take(3).forEach { SerenaDiagnostics.record(ctx, "Style-Bert-VITS2 load, caused by", it) }
            if (!SerenaDiagnostics.isMemory(t) && !(SerenaDiagnostics.isBrokenFile(t) && !redownloaded)) loadGaveUp = true
            // 5.15.1: say why. A damaged file is removed and downloaded again.
            when {
                SerenaDiagnostics.isMemory(t) -> {
                    if (!failureAnnounced) { failureAnnounced = true; say(ctx, R.string.sbv2_load_failed_memory) }
                }
                SerenaDiagnostics.isBrokenFile(t) && !redownloaded -> {
                    redownloaded = true
                    val d = dir(ctx)
                    val msg = t.message ?: ""
                    val bad = FILES.filter { it in msg }.ifEmpty { FILES }
                    bad.forEach { File(d, it).delete() }
                    say(ctx, R.string.sbv2_files_broken)
                    ensureReadyAsync(ctx)
                }
                else -> {
                    if (!failureAnnounced) { failureAnnounced = true; say(ctx, R.string.sbv2_load_failed_report) }
                }
            }
            false
        }
    }

    private fun tokenize(s: String): LongArray {
        val v = vocab ?: emptyMap()
        val ids = LongArray(s.length + 2)
        ids[0] = 1; ids[ids.size - 1] = 2
        for ((i, c) in s.withIndex()) {
            val ch = c.toString()
            ids[i + 1] = v[ch] ?: v[Normalizer.normalize(ch, Normalizer.Form.NFKC)] ?: unkId
        }
        return ids
    }

    /** Speaks [input] (Japanese). Blocking. Returns false so the caller uses another voice. */
    fun speakBlocking(context: Context, input: String, rate: Float): Boolean {
        val ctx = context.applicationContext ?: context
        if (input.isBlank()) return true
        if (!isDownloaded(ctx)) { ensureReadyAsync(ctx); return false }
        if (!load(ctx)) return false
        val e = env ?: return false
        val pcm = try {
            val parsed = text?.parse(ctx, input) ?: return false
            val ids = tokenize(parsed.bertText)
            val mask = LongArray(ids.size) { 1L }
            val bertOut: Array<FloatArray> = OnnxTensor.createTensor(e, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())).use { tIds ->
                OnnxTensor.createTensor(e, LongBuffer.wrap(mask), longArrayOf(1, mask.size.toLong())).use { tMask ->
                    bert!!.run(mapOf("input_ids" to tIds, "attention_mask" to tMask)).use { r ->
                        @Suppress("UNCHECKED_CAST")
                        r.get(0).value as Array<FloatArray>
                    }
                }
            }
            val hidden = bertOut[0].size
            val nPh = parsed.phones.size
            // Phone-level BERT features, laid out as [1, hidden, nPh].
            val feat = FloatArray(hidden * nPh)
            var col = 0
            for ((i, reps) in parsed.word2ph.withIndex()) {
                val row = bertOut.getOrNull(i) ?: bertOut.last()
                repeat(reps) {
                    if (col < nPh) { for (h in 0 until hidden) feat[h * nPh + col] = row[h]; col++ }
                }
            }
            val sv = styleVector ?: return false
            val inputs = linkedMapOf(
                "x_tst" to OnnxTensor.createTensor(e, LongBuffer.wrap(parsed.phones), longArrayOf(1, nPh.toLong())),
                "x_tst_lengths" to OnnxTensor.createTensor(e, LongBuffer.wrap(longArrayOf(nPh.toLong())), longArrayOf(1)),
                "sid" to OnnxTensor.createTensor(e, LongBuffer.wrap(longArrayOf(0)), longArrayOf(1)),
                "tones" to OnnxTensor.createTensor(e, LongBuffer.wrap(parsed.tones), longArrayOf(1, nPh.toLong())),
                "language" to OnnxTensor.createTensor(e, LongBuffer.wrap(parsed.langIds), longArrayOf(1, nPh.toLong())),
                "bert" to OnnxTensor.createTensor(e, FloatBuffer.wrap(feat), longArrayOf(1, hidden.toLong(), nPh.toLong())),
                "style_vec" to OnnxTensor.createTensor(e, FloatBuffer.wrap(sv), longArrayOf(1, sv.size.toLong())),
                // 5.15.14: these two are scalars in model_tsukuyomi.onnx (shape []).
                "sdp_ratio" to OnnxTensor.createTensor(e, FloatBuffer.wrap(floatArrayOf(0f)), longArrayOf()),
                "length_scale" to OnnxTensor.createTensor(e, FloatBuffer.wrap(floatArrayOf((1f / rate.coerceIn(0.5f, 2f)))), longArrayOf())
            )
            // 5.15.14 (Shinji's bug report: "Unexpected number of inputs, expected [1,9) found 11"): the Tsukuyomi
            // model takes nine inputs and has no noise_scale or noise_scale_w, so hand it only the ones it names.
            val wanted = vits!!.inputNames
            inputs.keys.filter { it !in wanted }.forEach { k -> try { inputs.remove(k)?.close() } catch (_: Throwable) {} }
            val missing = wanted.filter { it !in inputs.keys }
            if (missing.isNotEmpty()) {
                inputs.values.forEach { try { it.close() } catch (_: Throwable) {} }
                throw IllegalStateException("Style-Bert-VITS2 model wants inputs Serena doesn't make: $missing")
            }
            try {
                vits!!.run(inputs).use { r ->
                    val t = r.get(0) as OnnxTensor
                    val fb = t.floatBuffer
                    val out = ByteArray(fb.remaining() * 2)
                    var j = 0
                    while (fb.hasRemaining()) {
                        val v = (fb.get().coerceIn(-1f, 1f) * 32767f).toInt()
                        out[j++] = (v and 0xFF).toByte(); out[j++] = ((v shr 8) and 0xFF).toByte()
                    }
                    out
                }
            } finally {
                inputs.values.forEach { try { it.close() } catch (_: Throwable) {} }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Style-Bert-VITS2 could not speak: ${t.message}", t)
            SerenaDiagnostics.record(ctx, "Style-Bert-VITS2 speak", t)
            // 5.15.14: say once that another voice is reading, so Style-Bert doesn't fail without a word.
            if (!speakFailureAnnounced) { speakFailureAnnounced = true; say(ctx, R.string.sbv2_speak_failed_report) }
            return false
        }
        return KapamilyaPiperSynthesizer.playPcm16(pcm, SAMPLE_RATE)
    }
}
