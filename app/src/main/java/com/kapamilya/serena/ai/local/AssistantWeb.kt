package com.kapamilya.serena.ai.local

import java.net.URLEncoder
import java.util.Locale

/**
 * 5.15.27 (Shinji: the assistant should look things up: news, weather, sports, Wikipedia for people and things,
 * free ways first, no sign-up or paid service): sorting a request into the kind of lookup it needs, in the five
 * languages Serena speaks. Pure functions, so they can be tested.
 */
object AssistantWeb {
    private val WEATHER = listOf("天気", "気温", "雨降る", "雨が降", "傘", "weather", "temperature", "forecast", "will it rain",
        "panahon", "ulan", "init ngayon", "panahon karon", "ulan karon", "clima", "tiempo hace", "va a llover", "pronóstico")
    private val QUAKE = listOf("地震", "津波", "震度", "earthquake", "tsunami", "lindol", "linog", "terremoto", "sismo")
    private val CURRENCY = listOf("為替", "円高", "円安", "レート", "exchange rate", "palitan ng pera", "tipo de cambio")
    private val CURRENCY_PAIR = Regex("(\\d[\\d,.]*\\s*(円|ドル|ペソ|ユーロ|dollars?|pesos?|euros?|yen)).*(何円|何ドル|何ペソ|in (yen|dollars|pesos|euros)|en (yenes|dólares|pesos))", RegexOption.IGNORE_CASE)
    private val SPORTS = listOf("野球", "サッカー", "試合", "スコア", "優勝", "大谷", "ボクシング", "格闘", "ufc", "nba", "mlb", "nfl",
        "baseball", "soccer", "football", "basketball", "match", "score", "game result", "who won",
        "laro", "basketbol", "nanalo", "midaog", "dula", "partido", "marcador", "quién ganó", "béisbol", "fútbol", "baloncesto")
    private val NEWS = listOf("ニュース", "記事", "速報", "news", "headline", "balita", "noticias", "titulares")
    private val SOURCES = listOf("nhk", "bbc", "abs", "cbn", "gma")
    private val WHO_WHAT_JA = listOf("とは", "って何", "ってなに", "って誰", "ってだれ", "について教えて", "について調べて", "を調べて", "の意味", "ウィキペディア", "wikipedia")
    private val WHO_WHAT_PREFIX = listOf("who is ", "who was ", "what is ", "what's ", "tell me about ", "look up ",
        "sino si ", "sino ang ", "ano ang ", "kinsa si ", "kinsa ang ", "unsa ang ", "quién es ", "quién fue ", "qué es ", "háblame de ")

    /** "weather", "earthquake", "currency", "sports", "news", "who_what", or null. */
    fun kind(request: String): String? {
        val r = request.lowercase(Locale.ROOT).trim()
        if (r.isBlank()) return null
        // Questions about the screen or the phone itself are not web lookups.
        // Nor is a request to work in an app ("ニュースのメールを開いて").
        if (listOf("画面", "通知", "メール", "screen", "notification", "mail", "battery", "バッテリー", "開い", "押し", "送っ", "送信", "消して", "削除", "タップ",
                "open ", "send ", "delete ", "tap ").any { r.contains(it) }) return null
        return when {
            WEATHER.any { r.contains(it) } -> "weather"
            QUAKE.any { r.contains(it) } -> "earthquake"
            CURRENCY.any { r.contains(it) } || CURRENCY_PAIR.containsMatchIn(r) -> "currency"
            SPORTS.any { r.contains(it) } -> "sports"
            NEWS.any { r.contains(it) } -> "news"
            WHO_WHAT_JA.any { r.contains(it) } || WHO_WHAT_PREFIX.any { r.startsWith(it) } -> "who_what"
            else -> null
        }
    }

    fun namesNewsSource(request: String): Boolean = SOURCES.any { request.lowercase(Locale.ROOT).contains(it) }

    private val FILLER = listOf("今日の", "今日", "最新の", "最近の", "の結果", "結果", "のニュース", "ニュース", "を教えて", "教えて", "を調べて", "調べて",
        "について", "読んで", "を読んで", "はどうなった", "どうなった", "は？", "？", "?", "。", "、", "って", "知りたい", "ください",
        "today's", "latest", "news about", "news on", "the news", "news", "tell me", "please", "what happened", "result of", "results", "result", "score of", "score",
        "balita tungkol sa", "balita", "ngayon", "karon", "ano ang", "unsa ang", "noticias de", "noticias sobre", "noticias", "de hoy", "hoy", "today",
        "resultado de", "resultado")

    /** The subject left after the asking words, for a news search ("大谷の試合の結果" -> "大谷の試合"). */
    fun topic(request: String): String {
        var t = " " + request.trim() + " "
        FILLER.sortedByDescending { it.length }.forEach { f -> t = t.replace(f, " ", ignoreCase = true) }
        t = t.replace(Regex("\\s+"), " ").trim().trimEnd('の', 'を', 'は', 'が').trim()
        return if (t.length < 2) "" else t
    }

    fun wikiKeyword(request: String): String {
        var t = request.trim().trimEnd('?', '？', '。', '.')
        WHO_WHAT_PREFIX.forEach { p -> if (t.lowercase(Locale.ROOT).startsWith(p)) t = t.substring(p.length) }
        return t.trim()
    }

    /** (locale tag, Google News hl/gl/ceid query) for the phone's language. */
    fun newsLocale(locale: Locale): Pair<String, String> = when (locale.language) {
        "ja" -> "ja-JP" to "hl=ja&gl=JP&ceid=JP:ja"
        "tl", "fil", "ceb" -> "en-PH" to "hl=en-PH&gl=PH&ceid=PH:en"
        "es" -> "es-US" to "hl=es-419&gl=US&ceid=US:es-419"
        "nl" -> "nl-NL" to "hl=nl&gl=NL&ceid=NL:nl"
        else -> "en-US" to "hl=en-US&gl=US&ceid=US:en"
    }

    fun googleNewsTopUrl(locale: Pair<String, String>): String = "https://news.google.com/rss?" + locale.second

    fun googleNewsSearchUrl(query: String, locale: Pair<String, String>): String =
        "https://news.google.com/rss/search?q=" + URLEncoder.encode(query, "UTF-8") + "&" + locale.second
}
