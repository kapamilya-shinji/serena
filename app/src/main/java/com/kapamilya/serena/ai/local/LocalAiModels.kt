package com.kapamilya.serena.ai.local

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * The on-device models Serena can use. All of them run fully on the phone through LiteRT-LM.
 * Nothing on the screen, in photos or in the camera is ever sent off the device.
 *
 * Sources (checked Dec 2026, Apache-2.0, no login needed):
 *  - https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm
 *  - https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm
 *  - https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm
 */
enum class LocalAiModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val downloadUrl: String,
    val approxBytes: Long,
    val isChatModel: Boolean
) {
    GEMMA4_E2B(
        id = "gemma4_e2b",
        displayName = "Gemma 4 E2B",
        fileName = "gemma-4-E2B-it.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        approxBytes = 2_590_000_000L,
        isChatModel = true
    ),
    GEMMA4_E4B(
        id = "gemma4_e4b",
        displayName = "Gemma 4 E4B",
        fileName = "gemma-4-E4B-it.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
        approxBytes = 3_660_000_000L,
        isChatModel = true
    ),
    EMBEDDING_GEMMA_2(
        id = "embeddinggemma2",
        displayName = "EmbeddingGemma 2",
        fileName = "embeddinggemma-2-740m.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm/resolve/main/embeddinggemma-2-740m.litertlm",
        approxBytes = 485_000_000L,
        isChatModel = false
    );

    /** Human-readable size such as "2.6 GB" / "485 MB". */
    fun sizeLabel(): String {
        val gb = approxBytes / 1_000_000_000.0
        return if (gb >= 1.0) String.format(Locale.US, "%.1f GB", gb)
        else String.format(Locale.US, "%d MB", approxBytes / 1_000_000L)
    }

    companion object {
        fun fromId(id: String?): LocalAiModel? = entries.firstOrNull { it.id == id }
    }
}

/** User settings for the on-device AI. */
object LocalAiSettings {
    private const val PREFS = "serena_local_ai"
    private const val KEY_CHAT_MODEL = "chat_model"
    const val KEY_AUTO_LABEL = "auto_label_unlabeled_buttons"
    const val KEY_WHAT_CHANGED = "announce_what_changed"

    fun prefs(ctx: Context) = com.kapamilya.serena.SafeContextUtils.deviceProtectedPrefs(ctx, PREFS)

    /** E2B is the default; the user can switch to E4B in the settings screen. */
    fun selectedChatModel(ctx: Context): LocalAiModel =
        LocalAiModel.fromId(prefs(ctx).getString(KEY_CHAT_MODEL, null))?.takeIf { it.isChatModel }
            ?: LocalAiModel.GEMMA4_E2B

    fun setSelectedChatModel(ctx: Context, model: LocalAiModel) {
        if (!model.isChatModel) return
        prefs(ctx).edit().putString(KEY_CHAT_MODEL, model.id).apply()
        GemmaOnDevice.releaseEngine()
    }

    fun isAutoLabelEnabled(ctx: Context) = prefs(ctx).getBoolean(KEY_AUTO_LABEL, true)
    fun setAutoLabelEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(KEY_AUTO_LABEL, on).apply()

    enum class ImageDescMode { TEXT_ONLY, IMAGE_ONLY, ALL }
    private const val KEY_IMAGE_DESC_MODE = "image_description_mode"

    /** Like TalkBack's image description setting. Default: ALL (text in the image plus a description). */
    fun imageDescMode(ctx: Context): ImageDescMode =
        runCatching { ImageDescMode.valueOf(prefs(ctx).getString(KEY_IMAGE_DESC_MODE, ImageDescMode.ALL.name)!!) }
            .getOrDefault(ImageDescMode.ALL)

    fun setImageDescMode(ctx: Context, mode: ImageDescMode) = prefs(ctx).edit().putString(KEY_IMAGE_DESC_MODE, mode.name).apply()

    fun isWhatChangedEnabled(ctx: Context) = prefs(ctx).getBoolean(KEY_WHAT_CHANGED, false)
    fun setWhatChangedEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(KEY_WHAT_CHANGED, on).apply()

    /** Folder for model files: app-specific storage, needs no permission, removed with the app. */
    fun modelDir(ctx: Context): File {
        val dir = ctx.getExternalFilesDir("models") ?: File(ctx.filesDir, "models")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun modelFile(ctx: Context, model: LocalAiModel): File = File(modelDir(ctx), model.fileName)

    /** Instruction that makes the model answer in the user's language. */
    fun answerLanguageInstruction(): String = when (Locale.getDefault().language.lowercase(Locale.ROOT)) {
        "ja" -> "必ず自然な日本語で答えてください。"
        "tl", "fil" -> "Always answer in natural Tagalog (Filipino)."
        "ceb", "bis" -> "Always answer in natural Cebuano (Bisaya), not Tagalog."
        "es" -> "Responde siempre en español natural."
        "nl" -> "Antwoord altijd in natuurlijk Nederlands."
        else -> "Always answer in natural English."
    }
}
