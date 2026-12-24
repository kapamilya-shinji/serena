package com.kapamilya.serena.menu

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import com.kapamilya.serena.R
import com.kapamilya.serena.SerenaScreenReaderService
import com.kapamilya.serena.serenaMenuDialog
import com.kapamilya.serena.serenaMenuItem

/**
 * 5.15.19 (Shinji, Dec 24: 70 items in the Kapamilya menu are too many; "そうするか" to grouping them).
 * The menu opens on five favorites he can change, then one entry per genre. No item is removed: every one of
 * the 70 is in exactly one genre, and a favorite is only a second way to the same item.
 *
 * [KEYS] names the items of showNormalSerenaMenu in their order there. If the two ever differ in length
 * (someone added an item and not its key), [build] gives back the old flat list, so nothing goes missing.
 */
object MenuGenres {
    private const val TAG = "MenuGenres"
    private const val PREF_FAVORITES = "menu_favorites"

    val KEYS = listOf(
        "smart_summary", "ai_assistant", "ask_screen", "describe_icon", "stop_agent", "ai_settings", "report_problem",
        "voice_menu", "progress_sound", "progress_haptic", "progress_speak", "daily_hub", "news_reader", "phone_dialer",
        "mode_switch", "engine", "router", "dialect", "phone_status", "location_precision", "country",
        "reading_control", "clipboard_history", "notification_filter", "spatial_sound", "audio_ducking", "whisper_mode",
        "keyboard_mode", "voice_input", "voice_translation", "translation_lang", "image_explainer", "sound_recognition",
        "live_commentary", "product_reader", "document_reader", "bayanihan_link", "sentinel_eyes", "fashion_scanner",
        "serena_camera", "omni_security", "ai_suite", "screen_summary", "notification_digest", "surrounding_radar",
        "hourly_chime", "chime_interval", "screen_curtain", "light_checker", "compass", "sonar_radar",
        "fingerprint_guidance", "usage_hints", "indoor_nav", "street_nav", "walk_nav", "food_scanner", "transit_nav",
        "barcode", "kanji_detail", "speech_rate", "page_next", "page_prev", "read_from_top", "call_dev", "email_dev",
        "diagnostics", "check_update", "settings", "help"
    )

    class Genre(val icon: String, val nameRes: Int, val keys: List<String>)

    val GENRES = listOf(
        Genre("📖", R.string.menu_genre_reading, listOf("mode_switch", "reading_control", "read_from_top", "page_next",
            "page_prev", "speech_rate", "kanji_detail", "keyboard_mode", "voice_input", "clipboard_history", "usage_hints",
            "fingerprint_guidance", "screen_curtain")),
        Genre("🔊", R.string.menu_genre_voice, listOf("voice_menu", "engine", "router", "dialect", "progress_sound",
            "progress_haptic", "progress_speak", "spatial_sound", "audio_ducking", "whisper_mode", "hourly_chime",
            "chime_interval")),
        Genre("🤖", R.string.menu_genre_ai, listOf("smart_summary", "ai_assistant", "ask_screen", "describe_icon",
            "stop_agent", "ai_settings", "screen_summary", "image_explainer", "omni_security", "ai_suite", "bayanihan_link")),
        Genre("📷", R.string.menu_genre_camera, listOf("live_commentary", "product_reader", "document_reader",
            "serena_camera", "fashion_scanner", "food_scanner", "barcode", "light_checker", "sentinel_eyes")),
        Genre("🚶", R.string.menu_genre_walk, listOf("surrounding_radar", "sonar_radar", "compass", "indoor_nav",
            "street_nav", "walk_nav", "transit_nav", "location_precision", "country")),
        Genre("📬", R.string.menu_genre_info, listOf("notification_filter", "notification_digest", "sound_recognition",
            "daily_hub", "news_reader", "phone_dialer", "phone_status", "voice_translation", "translation_lang")),
        Genre("🛟", R.string.menu_genre_help, listOf("report_problem", "diagnostics", "call_dev", "email_dev",
            "check_update", "settings", "help"))
    )

    val DEFAULT_FAVORITES = listOf("smart_summary", "ai_assistant", "voice_menu", "live_commentary", "ai_suite")

    /** Every key in exactly one genre, nothing extra: checked by a unit test too. */
    fun problems(): List<String> {
        val inGenres = GENRES.flatMap { it.keys }
        val out = mutableListOf<String>()
        if (KEYS.toSet().size != KEYS.size) out += "duplicate key"
        (KEYS - inGenres.toSet()).forEach { out += "not in a genre: $it" }
        (inGenres - KEYS.toSet()).forEach { out += "unknown in genre: $it" }
        if (inGenres.size != inGenres.toSet().size) out += "in two genres"
        return out
    }

    fun favorites(ctx: Context): List<String> {
        val saved = prefs(ctx).getString(PREF_FAVORITES, null)?.split(',')?.filter { it in KEYS }
        return if (saved != null && saved.size == 5) saved else DEFAULT_FAVORITES
    }

    private fun setFavorite(ctx: Context, slot: Int, key: String) {
        val now = favorites(ctx).toMutableList()
        now[slot] = key
        prefs(ctx).edit().putString(PREF_FAVORITES, now.joinToString(",")).apply()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("serena_menu_layout", Context.MODE_PRIVATE)

    /** The top of the menu: five favorites, the genres, and the way to change the favorites. */
    fun build(service: SerenaScreenReaderService, all: List<serenaMenuItem>): List<serenaMenuItem> {
        if (all.size != KEYS.size || problems().isNotEmpty()) {
            Log.w(TAG, "Menu has ${all.size} items, keys ${KEYS.size}, problems ${problems()}: showing the flat menu")
            return all
        }
        val byKey = KEYS.zip(all).toMap()
        val top = mutableListOf<serenaMenuItem>()
        favorites(service).forEach { k -> byKey[k]?.let { top += it } }
        GENRES.forEach { g ->
            val sub = g.keys.mapNotNull { byKey[it] }
            val name = service.getString(g.nameRes)
            top += serenaMenuItem(g.icon, service.getString(R.string.menu_genre_entry, name, sub.size)) {
                open(service, name, sub)
            }
        }
        top += serenaMenuItem("⭐", service.getString(R.string.menu_fav_change)) { chooseSlot(service, byKey) }
        return top
    }

    private fun open(service: SerenaScreenReaderService, name: String, items: List<serenaMenuItem>) {
        val withBack = items + serenaMenuItem("⬅️", service.getString(R.string.menu_back)) { service.showNormalSerenaMenu() }
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                val first = withBack.first().title
                service.speak(service.getString(R.string.menu_genre_opened, name, items.size, first), TextToSpeech.QUEUE_FLUSH)
                val dlg = serenaMenuDialog(service, false, withBack)
                service.activeMenuDialog = dlg
                dlg.show()
            } catch (e: Exception) {
                Log.w(TAG, "Genre $name did not open: ${e.message}")
            }
        }, 150L)
    }

    private fun chooseSlot(service: SerenaScreenReaderService, byKey: Map<String, serenaMenuItem>) {
        val favs = favorites(service)
        val slots = favs.mapIndexed { i, k ->
            serenaMenuItem("⭐", service.getString(R.string.menu_fav_slot, i + 1, byKey[k]?.title ?: k)) {
                chooseGenre(service, byKey, i)
            }
        }
        open(service, service.getString(R.string.menu_fav_change), slots)
    }

    private fun chooseGenre(service: SerenaScreenReaderService, byKey: Map<String, serenaMenuItem>, slot: Int) {
        val genres = GENRES.map { g ->
            serenaMenuItem(g.icon, service.getString(g.nameRes)) {
                val picks = g.keys.mapNotNull { k ->
                    byKey[k]?.let { item ->
                        serenaMenuItem(item.icon, item.title) {
                            setFavorite(service, slot, k)
                            service.speak(service.getString(R.string.menu_fav_set, slot + 1, item.title), TextToSpeech.QUEUE_FLUSH)
                        }
                    }
                }
                open(service, service.getString(g.nameRes), picks)
            }
        }
        open(service, service.getString(R.string.menu_fav_change), genres)
    }
}
