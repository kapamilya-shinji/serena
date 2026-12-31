package com.kapamilya.serena.sticker

import java.util.Locale

/**
 * 5.16.0 (Shinji, Dec 31: "今のスタンプ…めくらに縁遠い。なら、縁遠くねえものを作ってやれ"): chat stickers are read
 * by screen readers only as "スタンプ" or "スタンプ、ボタン". These pure rules find them and remember what was
 * already described, so the picture model runs once per sticker. For tests; nothing is kept on disk.
 */
object StickerRules {
    enum class Mode { OFF, TOUCH, ALL }

    /** Default: describe when his finger is on a sticker (my pick: no surprise speech, little battery). */
    fun modeOf(stored: Int): Mode = Mode.values().getOrElse(stored) { Mode.TOUCH }

    /** Chat apps where new stickers are described as they arrive in the "all" mode. */
    val CHAT_APPS = setOf(
        "jp.naver.line.android", "com.facebook.orca", "com.whatsapp", "org.telegram.messenger",
        "com.viber.voip", "com.discord", "com.instagram.android", "com.google.android.apps.messaging", "com.kakao.talk"
    )

    private val WORDS = listOf("スタンプ", "ステッカー", "sticker", "stamp", "pegatina", "estampa")

    /**
     * Whether a node is a sticker: its words say only that it's a sticker (as LINE's do), or its view id names a
     * sticker and it has no words of its own (sticker picker cells).
     */
    fun isSticker(text: CharSequence?, description: CharSequence?, viewId: String?, className: CharSequence?): Boolean {
        val words = listOfNotNull(text, description).joinToString(" ").trim()
        val low = words.lowercase(Locale.ROOT).replace(Regex("[、,。.\\s]+"), " ").trim()
        val id = viewId?.lowercase(Locale.ROOT).orEmpty()
        val cls = className?.toString().orEmpty()
        if (low.isNotEmpty()) {
            // Only words that say "sticker" (and maybe "button" / "image"), nothing that already describes it.
            val rest = WORDS.fold(low) { acc, w -> acc.replace(w, " ") }
                .replace(Regex("ボタン|画像|イメージ|button|image|imagen|larawan|hulagway|botón|pindutan"), " ").trim()
            return rest.isEmpty() && WORDS.any { low.contains(it) }
        }
        return id.contains("sticker") && (cls.contains("Image") || cls.contains("View"))
    }

    /** A 64-bit difference hash of a 9x8 grey picture (row by row), so the same sticker is known again. */
    fun dHash(grey9x8: IntArray): Long {
        require(grey9x8.size == 72)
        var h = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            h = h shl 1
            if (grey9x8[y * 9 + x] > grey9x8[y * 9 + x + 1]) h = h or 1L
        }
        return h
    }

    /** The descriptions already made, newest kept; at most [max]. */
    class Memory(private val max: Int = 300) {
        private val map = object : LinkedHashMap<Long, String>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?) = size > max
        }
        @Synchronized fun get(hash: Long): String? = map[hash] ?: map.entries.firstOrNull { java.lang.Long.bitCount(it.key xor hash) <= 4 }?.value
        @Synchronized fun put(hash: Long, description: String) { map[hash] = description }
        @Synchronized fun size() = map.size
    }
}
