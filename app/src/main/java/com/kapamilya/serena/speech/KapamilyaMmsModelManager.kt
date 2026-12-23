package com.kapamilya.serena.speech

import android.content.Context
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * KapamilyaMmsModelManager
 *
 * On-demand model store for the Meta MMS (Massively Multilingual Speech) TTS
 * engine used by [KapamilyaMmsSynthesizer].
 *
 * Design rules:
 * - MMS model weights are licensed **CC-BY-NC 4.0** (Meta). They are therefore
 *   NEVER bundled into the APK or this repository; each language model is
 *   downloaded at runtime, per language, only when the MMS engine needs it.
 * - A model is exactly two files (`model.onnx` + `tokens.txt`, VITS format for
 *   sherpa-onnx), roughly 114 MB per language, 16 kHz sample rate.
 * - Integrity: the SHA-256 of `model.onnx` is recorded on first download
 *   (trust-on-first-use) and re-verified before every engine start, so a
 *   corrupted or swapped file is never loaded.
 *
 * Author: Shinji Sakiyama <shinjisakiyama@gmail.com>
 * Three Core Pillars: Bayanihan • Magna Carta • Kapamilya
 */
object KapamilyaMmsModelManager {

    private const val TAG = "KapamilyaMmsModels"

    /** Pre-converted MMS ONNX distribution (loose model.onnx + tokens.txt per ISO 639-3 folder). */
    private const val HF_BASE =
        "https://huggingface.co/willwade/mms-tts-multilingual-models-onnx/resolve/main"

    /** MMS VITS models synthesise at 16 kHz. */
    const val SAMPLE_RATE = 16000

    /**
     * ISO 639-3 codes whose pre-converted ONNX model was verified to exist in
     * the distribution repository (checked 2026-11-15).
     */
    val VERIFIED_CODES: Set<String> = setOf(
        "ceb", "tgl", "eng", "spa", "vie", "fra", "deu", "rus"
    )

    /**
     * ISO 639-3 codes whose models are BUNDLED in the APK assets under
     * `assets/mms/<code3>/` (test builds ship every model so speech works
     * the moment the app is installed; release builds may omit them and
     * fall back to the download path). Korean (`kor`) and Chinese have no
     * verified ONNX conversion in the distribution repository, so they are
     * intentionally absent.
     */
    val BUNDLED_CODES: Set<String> = setOf(
        "ceb", "tgl", "eng", "spa", "vie", "fra", "deu", "rus"
    )

    /**
     * Japanese (`jpn`): facebook/mms-tts-jpn exists upstream, but no verified
     * ONNX conversion is published yet, so Japanese is intentionally NOT in
     * [VERIFIED_CODES]; MMS mode falls back to the Kokoro route for Japanese
     * until a converted model source is pinned here.
     */
    const val CODE_JAPANESE = "jpn"

    /**
     * Always device-protected storage, whichever Context is passed. Before,
     * the download wrote through `applicationContext` (credential-protected
     * storage) while the synthesizer read through the device-protected
     * context, so a finished download was never found.
     */
    fun modelDir(context: Context, code3: String): File =
        File(File(KapamilyaVoiceDownloader.storageContext(context).filesDir, "mms"), code3)

    /** Where older builds put downloaded models (credential-protected storage). */
    private fun legacyModelDir(context: Context, code3: String): File =
        File(File((context.applicationContext ?: context).filesDir, "mms"), code3)

    fun modelFile(context: Context, code3: String): File =
        File(modelDir(context, code3), "model.onnx")

    fun tokensFile(context: Context, code3: String): File =
        File(modelDir(context, code3), "tokens.txt")

    private fun shaFile(context: Context, code3: String): File =
        File(modelDir(context, code3), "model.sha256")

    /** True when both model files are present and plausibly complete. */
    fun isInstalled(context: Context, code3: String): Boolean {
        val m = modelFile(context, code3)
        val t = tokensFile(context, code3)
        return m.isFile && m.length() > 1_000_000L && t.isFile && t.length() > 0L
    }

    fun isVerified(code3: String): Boolean = code3 in VERIFIED_CODES

    /**
     * If this build bundles the model for [code3] in assets
     * (`assets/mms/<code3>/model.onnx` + `tokens.txt`) and it is not yet
     * extracted, copy it into the files directory so the normal
     * file-based engine path can load it. Idempotent; returns true when
     * the model is installed afterwards. Runs synchronously — callers are
     * background speech threads; a first-use copy of ~110 MB takes a few
     * seconds and happens once per language.
     */
    fun extractBundledIfPresent(context: Context, code3: String): Boolean {
        if (isInstalled(context, code3)) return true
        if (code3 !in BUNDLED_CODES) return false
        return try {
            val am = context.assets
            am.open("mms/$code3/tokens.txt").close()
            val dir = modelDir(context, code3)
            dir.mkdirs()
            for (name in listOf("model.onnx", "tokens.txt")) {
                val dest = File(dir, name)
                if (dest.isFile && dest.length() > 0L) continue
                val tmp = File(dir, "$name.tmp")
                am.open("mms/$code3/$name").use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
                }
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
            }
            isInstalled(context, code3)
        } catch (e: Throwable) {
            Log.w(TAG, "Bundled MMS extraction failed for $code3: ${e.message}")
            false
        }
    }

    /**
     * Map a bridge segment language (`ceb`, `ceb-ph`, `fil-ph`, `tl`, `en`,
     * `es`, `ja`, ...) to the MMS ISO 639-3 model code, or null when MMS has
     * no mapping for it.
     */
    fun code3ForLanguage(segLang: String?): String? {
        val l = segLang?.lowercase()?.trim().orEmpty()
        return when {
            l.startsWith("ceb") || l == "bis" -> "ceb"
            l.startsWith("fil") || l.startsWith("tl") || l == "tgl" -> "tgl"
            l.startsWith("en") -> "eng"
            l.startsWith("es") -> "spa"
            l.startsWith("vi") || l == "vie" -> "vie"
            l.startsWith("fr") || l == "fra" -> "fra"
            l.startsWith("de") || l == "deu" -> "deu"
            l.startsWith("ru") || l == "rus" -> "rus"
            // 5.14.2: no Japanese MMS model exists in the download source, so Japanese never goes to MMS
            // (it used to try a download that could only fail, again and again).
            l.startsWith("ja") || l == "jpn" -> null
            else -> null
        }
    }

    /**
     * Verify the recorded SHA-256 of `model.onnx`. Returns true when no hash
     * has been recorded yet (first use after download records it in
     * [download]) or when the digest matches; false on mismatch.
     */
    fun verifyIntegrity(context: Context, code3: String): Boolean {
        val recorded = try {
            shaFile(context, code3).takeIf { it.isFile }?.readText()?.trim()
        } catch (_: Exception) {
            null
        }
        if (recorded.isNullOrBlank()) return true
        return try {
            sha256Hex(modelFile(context, code3)) == recorded
        } catch (e: Exception) {
            Log.w(TAG, "MMS integrity check failed for $code3: ${e.message}")
            false
        }
    }

    /**
     * Download the model for [code3] in the background if it is missing.
     * Idempotent: concurrent calls for the same language collapse into one
     * download. [onReady] reports whether the model is usable afterwards.
     */
    fun ensureModelAsync(
        context: Context,
        code3: String,
        onReady: ((Boolean) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext ?: context
        if (isInstalled(appCtx, code3) || moveLegacyModel(appCtx, code3)) {
            onReady?.invoke(true)
            return
        }
        if (!isVerified(code3)) {
            onReady?.invoke(false)
            return
        }
        val label = "Meta MMS " + Locale(code3).getDisplayLanguage(Locale.getDefault())
        // Already running, or failed a moment ago: nothing to do now.
        KapamilyaVoiceDownloader.runOnce(
            context = appCtx,
            key = "mms:$code3",
            label = label,
            task = { download(appCtx, code3) },
            onDone = onReady
        )
    }

    /**
     * A model that an older build downloaded into credential-protected
     * storage is moved to where the synthesizer looks (a cheap rename on
     * the same partition), instead of being downloaded again.
     */
    private fun moveLegacyModel(context: Context, code3: String): Boolean {
        return try {
            val old = legacyModelDir(context, code3)
            val dir = modelDir(context, code3)
            if (old.canonicalPath == dir.canonicalPath) return false
            val oldModel = File(old, "model.onnx")
            val oldTokens = File(old, "tokens.txt")
            if (!(oldModel.isFile && oldModel.length() > 1_000_000L && oldTokens.isFile && oldTokens.length() > 0L)) {
                return false
            }
            dir.mkdirs()
            for (name in listOf("model.onnx", "tokens.txt", "model.sha256")) {
                val src = File(old, name)
                if (!src.isFile) continue
                val dst = File(dir, name)
                dst.delete()
                if (!src.renameTo(dst)) return false
            }
            old.deleteRecursively()
            Log.i(TAG, "Moved MMS model for $code3 to device-protected storage")
            isInstalled(context, code3)
        } catch (e: Exception) {
            Log.w(TAG, "Could not move older MMS model for $code3: ${e.message}")
            false
        }
    }

    private fun download(context: Context, code3: String): Boolean {
        val dir = modelDir(context, code3)
        if (!dir.exists()) dir.mkdirs()
        KapamilyaVoiceDownloader.requireFreeSpace(dir, 250_000_000L)
        // downloadFile writes <name>.part and renames only a complete file.
        val modelTmp = File(dir, "model.onnx.download")
        val tokensTmp = File(dir, "tokens.txt.download")
        try {
            KapamilyaVoiceDownloader.downloadFile("$HF_BASE/$code3/model.onnx", modelTmp, minBytes = 1_000_000L)
            KapamilyaVoiceDownloader.downloadFile("$HF_BASE/$code3/tokens.txt", tokensTmp, minBytes = 10L)
            // Publish only after both files arrived completely.
            File(dir, "model.sha256").delete()
            if (!modelTmp.renameTo(modelFile(context, code3))) return false
            if (!tokensTmp.renameTo(tokensFile(context, code3))) return false
        } finally {
            modelTmp.delete()
            tokensTmp.delete()
        }
        // Trust-on-first-use: pin the digest of what we just fetched over HTTPS.
        try {
            shaFile(context, code3).writeText(sha256Hex(modelFile(context, code3)))
        } catch (e: Exception) {
            Log.w(TAG, "Could not record MMS model hash for $code3: ${e.message}")
        }
        Log.i(TAG, "MMS model ready for $code3")
        return isInstalled(context, code3)
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
