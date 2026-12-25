package com.kapamilya.serena.ai.local

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * 5.15.28 (Shinji: "あるなら入れよう", medical information from trustworthy free sources only, and never deciding a
 * dose): health questions are answered from MedlinePlus, the US National Library of Medicine's free service
 * (no key, no sign-up), never from the on-device AI's own memory. English and Spanish summaries come straight
 * from MedlinePlus; for other languages the topic's English name is found through Wikipedia's language links and
 * the English summary is read. Every answer ends with a line to ask a doctor or pharmacist; a question about how
 * much to take gets no amount; words of an emergency get the emergency number first.
 */
object MedicalInfo {
    private val MEDICAL = listOf(
        // ja
        "症状", "病気", "薬", "副作用", "頭痛", "腹痛", "熱が", "発熱", "咳", "せき", "風邪", "インフルエンザ", "コロナ", "糖尿病", "血圧", "がん", "癌",
        "アレルギー", "花粉症", "喘息", "ぜんそく", "うつ病", "認知症", "感染症", "ワクチン", "下痢", "便秘", "めまい", "吐き気", "痛風", "貧血", "骨折", "病院に行",
        // en
        "symptom", "disease", "illness", "medicine", "medication", "side effect", "headache", "fever", "cough", "flu", "covid", "diabetes",
        "blood pressure", "cancer", "allergy", "asthma", "depression", "dementia", "infection", "vaccine", "diarrhea", "nausea", "dizzy", "anemia",
        // tl
        "sintomas", "gamot", "lagnat", "ubo", "sakit ng ulo", "trangkaso", "alerdyi", "hika", "bakuna",
        // ceb
        "tambal", "hilanat", "sip-on", "sakit sa ulo", "hubak",
        // es
        "síntoma", "sintoma", "enfermedad", "medicamento", "efecto secundario", "efectos secundarios", "fiebre", "tos", "gripe", "diabetes",
        "presión arterial", "alergia", "asma", "vacuna", "mareo"
    )
    private val DOSE = listOf("何錠", "何粒", "何ミリ", "何mg", "どれだけ飲", "どれくらい飲", "何回飲", "量は", "飲む量", "服用量",
        "how much should i take", "how many should i take", "how many pills", "dose", "dosage", "how much to take",
        "ilang tableta", "gaano karami", "pila ka tableta", "cuánto tomar", "cuántas pastillas", "dosis")
    private val EMERGENCY = listOf("胸が痛", "息ができ", "息が苦し", "意識がない", "意識が無", "倒れ", "血が止まらな", "けいれん", "痙攣", "脳卒中", "死にそう",
        "chest pain", "can't breathe", "cannot breathe", "unconscious", "stroke", "seizure", "bleeding a lot",
        "hindi makahinga", "masakit ang dibdib", "dili makaginhawa", "dolor de pecho", "no puedo respirar", "inconsciente")

    fun isMedical(request: String): Boolean { val r = request.lowercase(Locale.ROOT); return MEDICAL.any { r.contains(it) } || isEmergency(request) }
    fun asksDose(request: String): Boolean { val r = request.lowercase(Locale.ROOT); return DOSE.any { r.contains(it) } }
    fun isEmergency(request: String): Boolean { val r = request.lowercase(Locale.ROOT); return EMERGENCY.any { r.contains(it) } }

    private val FILLER = listOf("の症状", "の副作用", "について教えて", "について調べて", "について", "を教えて", "教えて", "を調べて", "調べて", "とは何", "とは", "って何", "ってなに",
        "の原因", "の治療", "の予防", "は？", "？", "?", "。", "どんな病気", "って", "知りたい",
        "symptoms of", "side effects of", "what is", "what are", "tell me about", "causes of", "treatment for", "about", "please",
        "sintomas ng", "ano ang", "unsa ang", "sintomas sa", "síntomas del", "síntomas de", "efectos secundarios del", "efectos secundarios de", "qué es", "qué son", "háblame de")

    /** The illness or medicine asked about ("インフルエンザの症状を教えて" -> "インフルエンザ"). */
    fun term(request: String): String {
        var t = " " + request.trim() + " "
        FILLER.sortedByDescending { it.length }.forEach { f -> t = t.replace(f, " ", ignoreCase = true) }
        t = t.replace(Regex("\\s+"), " ").trim()
        t = t.replace(Regex("^(the|a|an|el|la|los|las|del|de|ng|sa|si)\\s+", RegexOption.IGNORE_CASE), "")
        return t.trimEnd('の', 'を', 'は', 'が').trim()
    }

    private fun get(url: String, timeoutMs: Int = 6000): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
        c.setRequestProperty("User-Agent", "KapamilyaSerena/1.0 (Android screen reader)")
        if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
    } catch (_: Exception) { null }

    /** The English title of [term]'s Wikipedia page in [lang], through its language links, or null. */
    fun englishName(term: String, lang: String): String? {
        if (term.isBlank()) return null
        val json = get("https://$lang.wikipedia.org/w/api.php?action=query&redirects=1&prop=langlinks&lllang=en&format=json&titles=" +
            URLEncoder.encode(term, "UTF-8")) ?: return null
        return Regex("\"lang\"\\s*:\\s*\"en\"\\s*,\\s*\"\\*\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)
            ?: Regex("\"\\*\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)
    }

    /** MedlinePlus's summary for [term] ("en" or "es"), as plain sentences, or null. */
    fun medlineSummary(term: String, lang: String): String? {
        if (term.isBlank()) return null
        val db = if (lang == "es") "healthTopicsSpanish" else "healthTopics"
        val xml = get("https://wsearch.nlm.nih.gov/ws/query?db=$db&retmax=1&term=" + URLEncoder.encode(term, "UTF-8")) ?: return null
        val raw = Regex("<content name=\"FullSummary\">(.*?)</content>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1) ?: return null
        val title = Regex("<content name=\"title\">(.*?)</content>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)
        val text = plain((title?.let { "$it. " } ?: "") + raw)
        // Only read it when it is really about what was asked: the search can return a nearby topic.
        if (!mentions(text, term)) return null
        return sentences(text, 5).ifBlank { null }
    }

    /** True when [text] names [term] (a word of it of 4 letters or more, any case). */
    fun mentions(text: String, term: String): Boolean {
        val t = text.lowercase(Locale.ROOT)
        val words = term.lowercase(Locale.ROOT).split(Regex("[\\s,()\\-]+")).filter { it.length >= 4 }
        return if (words.isEmpty()) t.contains(term.lowercase(Locale.ROOT)) else words.any { t.contains(it.take(maxOf(4, it.length - 2))) }
    }

    fun plain(html: String): String = html
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        .replace(Regex("<span class=\"qt0\">|</span>"), "")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&amp;", "&").replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ").trim()

    fun sentences(text: String, max: Int): String {
        val parts = text.split(Regex("(?<=[.!?。])\\s+")).filter { it.isNotBlank() }
        return parts.take(max).joinToString(" ")
    }
}
