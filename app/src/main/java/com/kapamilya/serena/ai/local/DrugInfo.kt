package com.kapamilya.serena.ai.local

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * 5.15.32 (Shinji asked "テグレトールって何" and wanted the side effects in detail; the assistant couldn't explain):
 * a medicine named by itself, by brand or by ingredient, is looked up on Wikipedia in the phone's language (free,
 * no sign-up; a brand name redirects to its ingredient's article), and only read when the article is about a
 * medicine. The answer is read in this order: what it is, common side effects, signs to see a doctor at once,
 * what to avoid, stopping suddenly (when the article says so), then the advice to ask a doctor or pharmacist.
 * "もっと詳しく" reads the whole side-effects part. Nothing that isn't in the article is said, and never a dose.
 * The parsing is pure, for tests; only [fetch] uses the network, once per question.
 */
object DrugInfo {
    data class Article(val title: String, val text: String, val categories: List<String>, val lang: String)
    data class Answer(val title: String, val what: String, val side: String, val serious: String, val avoid: String,
                      val stopping: String, val sideFull: String)

    private val SIDE_ASK = listOf("副作用", "副反応", "side effect", "adverse effect", "efectos secundarios", "efectos adversos", "epekto", "side-effect")
    private val WHAT_ASK = listOf("って何", "ってなに", "ってなーに", "ってなあに", "って何なの", "ってなんなの", "って何ですか", "ってなんですか", "は何", "はなに", "って何の薬", "とは", "どんな薬", "何の薬", "について教えて", "について調べて", "what is", "what's", "tell me about",
        "ano ang", "unsa ang", "qué es", "para qué sirve", "para que sirve")
    private val MORE_ASK = listOf("もっと詳しく", "もっとくわしく", "詳しく教えて", "全部教えて", "もっと教えて", "残りの副作用", "more detail", "tell me more", "more about",
        "mas detalye", "dagdag pa", "labi pa", "más detalles", "más información", "cuéntame más")

    fun asksSideEffects(request: String) = request.lowercase(Locale.ROOT).let { r -> SIDE_ASK.any { r.contains(it) } }
    fun asksWhatIs(request: String) = request.lowercase(Locale.ROOT).let { r -> WHAT_ASK.any { r.contains(it) } }
    fun asksMore(request: String) = request.lowercase(Locale.ROOT).replace(" ", " ").let { r -> MORE_ASK.any { r.contains(it) } }

    private val EXTRA_FILLER = listOf("の副作用を細かく教えて", "の副作用を詳しく教えて", "の副作用を全部教えて", "の副作用を教えて", "の副作用は", "の副作用", "副作用",
        "を細かく", "細かく", "詳しく", "くわしく", "全部", "ってどんな薬", "どんな薬", "って何の薬", "何の薬", "の薬", "って何ですか", "ってなんですか", "って何なの", "ってなんなの", "ってなーに", "ってなあに", "って何", "ってなに", "とは何", "とは", "って",
        "what are the side effects of", "the side effects of", "side effects of", "side effects", "the side effects", "in detail", "all the", "what are", "medicine", "medication", "drug",
        "mga epekto ng", "epekto ng", "epekto sa", "mga epekto", "efectos secundarios del", "efectos secundarios de", "efectos secundarios", "para qué sirve", "para que sirve", "el medicamento")

    /** The medicine's name from the question ("テグレトールの副作用を細かく教えて" -> "テグレトール"). */
    fun term(request: String): String {
        var t = " " + request.trim() + " "
        EXTRA_FILLER.sortedByDescending { it.length }.forEach { f -> t = t.replace(f, " ", ignoreCase = true) }
        return MedicalInfo.term(t).trim().replace(Regex("^(of|the|de|del|ng|sa)\\s+", RegexOption.IGNORE_CASE), "")
            .trimEnd('の', 'を', 'は', 'が', '、').trim()
    }

    private val DRUG_CATEGORY = Regex("(薬|医薬品|ATCコード|抗生物質|ワクチン)$|医薬品|drugs?\\b|medications?\\b|medicines\\b|pharmaceutical|anticonvulsant|antiepileptic|antibiotic|analgesic|" +
        "antidepressant|antipsychotic|antihistamine|anxiolytic|hypnotic|sedative|opioid|vaccine|ATC code|fármaco|medicamento|antiepiléptico|analgésico|antibiótico", RegexOption.IGNORE_CASE)
    private val DRUG_INTRO = Regex("医薬品|治療薬|の一種である薬|抗[^\\s。、]{1,8}薬|is an? (\\w+ )*(medication|drug|medicine)|medication used|fármaco|medicamento", RegexOption.IGNORE_CASE)

    /** True when the article is about a medicine: a medicine category, or its opening says so. */
    fun isDrug(a: Article): Boolean =
        a.categories.any { DRUG_CATEGORY.containsMatchIn(it.removePrefix("Category:").removePrefix("Categoría:")) } ||
            DRUG_INTRO.containsMatchIn(a.text.take(400))

    private val SIDE_HEAD = Regex("副作用|有害|side effect|adverse|efectos (adversos|secundarios)|reacciones adversas", RegexOption.IGNORE_CASE)
    private val AVOID_HEAD = Regex("禁忌|相互作用|併用|注意|contraindication|interaction|precaution|warning|contraindicaci|interaccion|precauci", RegexOption.IGNORE_CASE)
    private val SERIOUS = Regex("重大|重篤|致命|死亡|直ちに|すぐに|生命|serious|severe|life-threatening|fatal|immediately|emergency|grave|mortal|urgencia", RegexOption.IGNORE_CASE)
    private val STOPPING = Regex("急に|突然|急激な(中止|減量)|中止すると|離脱|断薬|abrupt|suddenly stop|stopping .{0,20}sudden|withdrawal|bruscamente|retirada|suspensión brusca", RegexOption.IGNORE_CASE)

    data class Section(val level: Int, val heading: String, val body: String)

    /** Splits a Wikipedia plain-text extract into the opening and its "== heading ==" sections. */
    fun sections(text: String): Pair<String, List<Section>> {
        val head = Regex("^(={2,6})\\s*(.+?)\\s*\\1\\s*$", RegexOption.MULTILINE)
        val marks = head.findAll(text).toList()
        val intro = if (marks.isEmpty()) text else text.substring(0, marks[0].range.first)
        val out = marks.mapIndexed { i, m ->
            val end = if (i + 1 < marks.size) marks[i + 1].range.first else text.length
            Section(m.groupValues[1].length, m.groupValues[2], text.substring(m.range.last + 1, end).trim())
        }
        return intro.trim() to out
    }

    /** A section's own text with its subsections ("=== ... ===" under it). */
    private fun withChildren(all: List<Section>, i: Int): String {
        val lvl = all[i].level
        val sb = StringBuilder(all[i].body)
        var j = i + 1
        while (j < all.size && all[j].level > lvl) { sb.append("\n").append(all[j].body); j++ }
        return sb.toString()
    }

    private fun split(text: String) = text.replace("\n", " ").split(Regex("(?<=[.!?。])\\s*")).map { it.trim() }.filter { it.length > 1 }

    /** Builds the spoken answer from [a], or null when the article has nothing on the medicine. */
    fun answer(a: Article): Answer? {
        val (intro, secs) = sections(a.text)
        val what = split(intro).take(2).joinToString(" ")
        if (what.isBlank()) return null
        val sideIdx = secs.indexOfFirst { SIDE_HEAD.containsMatchIn(it.heading) }
        val sideText = if (sideIdx >= 0) withChildren(secs, sideIdx) else ""
        val sideSentences = split(sideText)
        val side = sideSentences.take(4).joinToString(" ")
        val serious = sideSentences.drop(4).filter { SERIOUS.containsMatchIn(it) }.take(3).joinToString(" ")
        val avoidIdx = secs.indexOfFirst { AVOID_HEAD.containsMatchIn(it.heading) }
        val avoid = if (avoidIdx >= 0) split(withChildren(secs, avoidIdx)).take(2).joinToString(" ") else ""
        val noHeads = a.text.replace(Regex("^=+.*=+\\s*$", RegexOption.MULTILINE), " ")
        val stopping = split(noHeads).filter { STOPPING.containsMatchIn(it) }.distinct().take(2)
            .filter { s -> !side.contains(s) && !serious.contains(s) }.joinToString(" ")
        return Answer(a.title, what, side, serious, avoid, stopping, sideSentences.joinToString(" ").take(3000))
    }

    /** Reads [term]'s Wikipedia article in [lang] (redirects followed), with its visible categories. Network. */
    fun fetch(term: String, lang: String): Article? {
        if (term.isBlank()) return null
        val url = "https://$lang.wikipedia.org/w/api.php?action=query&prop=extracts%7Ccategories&explaintext=1&redirects=1" +
            "&cllimit=50&clshow=!hidden&format=json&formatversion=2&titles=" + URLEncoder.encode(term, "UTF-8")
        val body = try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 7000; c.readTimeout = 7000
            c.setRequestProperty("User-Agent", "KapamilyaSerena/1.0 (Android screen reader)")
            if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
        } catch (_: Exception) { null } ?: return null
        return try {
            val page = org.json.JSONObject(body).getJSONObject("query").getJSONArray("pages").getJSONObject(0)
            if (page.has("missing")) return null
            val cats = page.optJSONArray("categories")?.let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).optString("title") } } ?: emptyList()
            Article(page.optString("title"), page.optString("extract"), cats, lang)
        } catch (_: Exception) { null }
    }
}
