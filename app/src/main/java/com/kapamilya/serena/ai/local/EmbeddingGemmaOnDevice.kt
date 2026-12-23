package com.kapamilya.serena.ai.local

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * EmbeddingGemma 2 on the phone (LiteRT-LM EmbeddingEngine): turns text into a meaning vector,
 * so Serena can compare by meaning ("send" ~ "送信" ~ "paper plane icon") instead of by spelling.
 * Returns null when the model is not downloaded; callers then fall back to plain text matching
 * and must not call that AI.
 */
object EmbeddingGemmaOnDevice {
    private const val TAG = "EmbeddingGemma"
    private val mutex = Mutex()
    @Volatile private var engine: EmbeddingEngine? = null
    private val cache = object : LinkedHashMap<String, FloatArray>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 512
    }

    enum class Task(val prefix: String) {
        SIMILARITY("task: sentence similarity | text: "),
        QUERY("task: search query | text: "),
        DOCUMENT("task: search result | text: ")
    }

    fun isInstalled(ctx: Context) = LocalModelManager.isInstalled(ctx, LocalAiModel.EMBEDDING_GEMMA_2)

    fun release() {
        val e = engine
        engine = null
        try { e?.close() } catch (_: Throwable) {}
    }

    private fun ensure(ctx: Context): EmbeddingEngine? {
        engine?.let { return it }
        if (!isInstalled(ctx)) return null
        val path = LocalAiSettings.modelFile(ctx, LocalAiModel.EMBEDDING_GEMMA_2).absolutePath
        for (backend in listOf<() -> Backend>({ Backend.GPU() }, { Backend.CPU() })) {
            try {
                val e = EmbeddingEngine(EmbeddingEngineConfig(modelPath = path, backend = backend()))
                e.initialize()
                engine = e
                return e
            } catch (t: Throwable) {
                Log.w(TAG, "init failed: ${t.message}")
            }
        }
        return null
    }

    suspend fun embed(ctx: Context, text: String, task: Task = Task.SIMILARITY): FloatArray? = withContext(Dispatchers.Default) {
        val clean = text.trim().take(1000)
        if (clean.isEmpty()) return@withContext null
        val key = task.name + "|" + clean
        synchronized(cache) { cache[key] }?.let { return@withContext it }
        mutex.withLock {
            val e = ensure(ctx.applicationContext) ?: return@withLock null
            try {
                val v = e.computeEmbedding(listOf(InputData.Text(task.prefix + clean))).embedding
                synchronized(cache) { cache[key] = v }
                v
            } catch (t: Throwable) {
                Log.w(TAG, "embed failed: ${t.message}")
                null
            }
        }
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var dot = 0f; var na = 0f; var nb = 0f
        for (i in 0 until n) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        val d = sqrt(na) * sqrt(nb)
        return if (d > 0f) dot / d else 0f
    }

    /** Ranks [candidates] by meaning against [query]. Null when the model is unavailable. */
    suspend fun rank(ctx: Context, query: String, candidates: List<String>): List<Pair<Int, Float>>? {
        val q = embed(ctx, query, Task.QUERY) ?: return null
        val out = ArrayList<Pair<Int, Float>>()
        for ((i, c) in candidates.withIndex()) {
            val v = embed(ctx, c, Task.DOCUMENT) ?: return null
            out.add(i to cosine(q, v))
        }
        return out.sortedByDescending { it.second }
    }
}
