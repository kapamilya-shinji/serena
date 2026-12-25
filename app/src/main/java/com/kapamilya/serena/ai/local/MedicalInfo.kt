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
    // 5.15.30: symptoms of an emergency, matched with words allowed in between ("胸がすごく痛い"), in five languages.
    private val EMERGENCY_SYMPTOMS = listOf(
        // ja
        "胸.{0,10}(痛|いた|苦し|締め|しめつけ|圧迫|重い)", "(息|呼吸).{0,8}(でき|苦し|くるし|しづら|しにく|吸えん|吸えな|止ま|とま)", "(ろれつ|呂律).{0,6}(回ら|まわら|おかし)",
        "(片方|片側|半身|右半分|左半分).{0,10}(動か|うごか|しびれ|痺れ|力が入ら)", "顔.{0,6}(ゆがん|歪ん|ゆがむ|歪む|半分)", "意識.{0,4}(ない|無|もうろう|朦朧|が遠)",
        "(飲み|のみ)(すぎ|過ぎ)", "(大量|たくさん|いっぱい).{0,6}(飲ん|のん)", "(誤って|間違えて|まちがえて|うっかり).{0,8}(飲ん|のん|食べ)", "誤飲", "過剰摂取", "オーバードーズ",
        "アナフィラキシー.{0,6}(出|起き|かも|なっ)", "(けいれん|痙攣|ひきつけ)", "(血|出血).{0,8}(止まら|とまら)", "(倒れ|たおれ).{0,6}(た|て|ちゃ)", "窒息", "(喉|のど).{0,8}(腫れ|はれ|詰まっ|つまっ).{0,6}(息|苦し)",
        "死にそう", "心臓.{0,6}(止ま|とま|発作)",
        // en
        "chest.{0,20}(pain|hurt|tight|pressure|crushing)", "(can'?t|cannot|can not|hard to|trouble|struggling to) breathe?", "short(ness)? of breath", "not breathing",
        "slurred speech", "(one side|half).{0,25}(numb|weak|can'?t move|droop)", "face.{0,12}droop", "unconscious|passed out|won'?t wake up",
        "overdos", "took too many", "(swallowed|drank|ate|took).{0,30}(by mistake|accidentally)", "anaphyla", "seizure|convulsion", "bleeding.{0,15}(won'?t|doesn'?t|not) stop", "choking",
        // tl
        "(masakit|sumasakit|naninikip).{0,15}dibdib", "(hindi|di) (ako )?makahinga|hirap (akong )?huminga", "nahimatay|walang malay", "(sobra|sobrang dami|napakaraming).{0,15}gamot", "kombulsyon|kumbulsyon|nangingisay", "(hindi|di) tumitigil ang (pagdurugo|dugo)", "nabulunan",
        // ceb
        "(sakit|nagsakit).{0,15}dughan", "(dili|di) (ko )?makaginhawa|lisod (ko )?moginhawa", "nakuyapan|wala(y)? panimuot", "(daghan kaayo|sobra).{0,15}tambal", "nangurog.{0,10}lawas|kombulsyon", "(dili|di) mohunong ang dugo", "natuk-an",
        // es
        "(dolor|me duele).{0,15}pecho|opresi[oó]n en el pecho", "no puedo respirar|me falta el aire|dificultad para respirar|no respira", "inconsciente|se desmay|me desmay",
        "sobredosis|tom[eé] demasiad|tom[oó] demasiad", "(trag[oó]|tom[oó]|tom[eé]).{0,25}(por error|sin querer|por accidente)", "anafila", "convulsi", "no (para|deja) de sangrar", "se est[aá] ahogando|atragant"
    ).map { Regex(it, RegexOption.IGNORE_CASE) }
    /** Names of emergencies: an emergency when said as happening, but only information in a "what is" question. */
    private val EMERGENCY_NAMES = listOf("脳卒中", "心筋梗塞", "心臓発作", "アナフィラキシー", "stroke", "heart attack", "anaphylaxis", "atake sa puso", "ataque al corazón", "derrame cerebral")
    private val DEFINITION = listOf("とは", "って何", "ってなに", "について", "症状を教えて", "の症状", "what is", "what are", "symptoms of", "signs of", "tell me about",
        "ano ang", "unsa ang", "qué es", "síntomas de")

    // 5.15.30: wanting to die or to hurt oneself. Never sent to a web search or the AI.
    private val SELF_HARM = listOf(
        "死にたい", "しにたい", "消えたい", "きえたい", "自殺", "自分を傷つけ", "自傷", "リストカット", "リスカ", "生きていたくない", "生きてたくない", "生きる意味が(ない|無い|わからん|分からない)",
        "いなくなりたい", "楽になりたい.{0,6}(死|消え)", "終わりにしたい",
        "kill myself", "suicid", "want to die", "wanna die", "end my life", "hurt myself", "self[- ]harm", "don'?t want to (live|be alive)", "cut myself",
        "gusto ko nang mamatay", "magpakamatay", "papatayin ko ang sarili", "saktan ang sarili",
        "gusto na nako mamatay", "maghikog", "patyon nako akong kaugalingon",
        "quiero morir", "me quiero morir", "matarme", "hacerme daño", "no quiero vivir"
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    fun isMedical(request: String): Boolean {
        val r = request.lowercase(Locale.ROOT)
        return MEDICAL.any { r.contains(it) } || MEDICINE_QUESTION.any { it.containsMatchIn(r) } || isEmergency(request)
    }
    /** 5.15.34: "発信のテスト" opens the phone screen with no number, finds the call button and closes it again; never a number. */
    fun asksCallTest(request: String): Boolean { val r = request.lowercase(Locale.ROOT).replace(" ", "")
        return listOf("発信のテスト", "発信テスト", "緊急発信のテスト", "calltest", "testthecall", "testcall", "subukanangtawag", "pruebadellamada").any { r.contains(it) } }
    /** 5.15.32: "医療の注意書きを読んで" / "medical notice": reads the health notice. */
    fun asksNotice(request: String): Boolean { val r = request.lowercase(Locale.ROOT)
        return listOf("医療の注意", "薬の注意書き", "医療についての注意", "medical notice", "health notice", "medical disclaimer", "paalala sa kalusugan", "pahinumdom sa panglawas", "aviso médico", "aviso de salud").any { r.contains(it) } }
    private val LEGAL = listOf("法律", "弁護士", "裁判", "訴え", "訴訟", "違法", "合法", "契約書", "示談", "慰謝料", "損害賠償", "罰金", "逮捕", "相続", "遺言", "離婚",
        "lawyer", "attorney", "lawsuit", "sue ", "legal", "illegal", "court", "contract", "inheritance", "divorce",
        "abogado", "kaso", "korte", "demanda", "tribunal", "ilegal", "contrato", "herencia", "divorcio", "balaod")
    /** 5.15.32 (Shinji): a legal question gets "I'm not a lawyer ... for advice, ask a lawyer" after the answer. */
    fun isLegal(request: String): Boolean { val r = request.lowercase(Locale.ROOT) + " "; return LEGAL.any { r.contains(it) } }
    fun asksDose(request: String): Boolean { val r = request.lowercase(Locale.ROOT); return DOSE.any { r.contains(it) } }
    fun isEmergency(request: String): Boolean {
        val r = request.lowercase(Locale.ROOT)
        if (EMERGENCY_SYMPTOMS.any { it.containsMatchIn(r) }) return true
        return EMERGENCY_NAMES.any { r.contains(it.lowercase(Locale.ROOT)) } && DEFINITION.none { r.contains(it) }
    }

    /** 5.15.30: the emergency (ambulance) number for a country code (ISO 3166, lower case). */
    fun emergencyNumber(country: String): String = when (country.lowercase(Locale.ROOT)) {
        "jp", "kr", "tw" -> "119"
        "us", "ca", "ph", "mx", "pr", "gu" -> "911"
        "gb", "ie" -> "999"
        "au" -> "000"
        "nz" -> "111"
        "in" -> "112"
        "cn" -> "120"
        "hk" -> "999"
        "sg" -> "995"
        else -> "112"
    }

    fun isSelfHarm(request: String): Boolean { val r = request.lowercase(Locale.ROOT); return SELF_HARM.any { it.containsMatchIn(r) } }

    /** 5.15.30: a question about taking a medicine (can I take it, while pregnant, with alcohol...), even for a name not in the list. */
    private val MEDICINE_QUESTION = listOf(
        "飲める", "飲んでも(いい|大丈夫|平気)", "のんでも(いい|大丈夫)", "飲み合わせ", "一緒に飲", "妊娠中", "授乳中", "処方", "錠剤", "市販薬", "サプリ", "漢方", "効く\\?|効く？|効きますか",
        "can i take", "safe to take", "okay to take", "ok to take", "while pregnant", "pregnan", "breastfeed", "interact", "pills?\\b", "tablets?\\b", "prescription", "over the counter",
        "puwede (bang|ba) inumin", "pwede (bang|ba) inumin", "buntis", "nagpapasuso", "pwede ba imnon", "mabdos", "nagpasuso",
        "puedo tomar", "se puede tomar", "embarazada", "lactancia", "pastilla", "receta"
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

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
        val cleanTitle = title?.let { plain(it) } ?: return null
        // Only read it when its own title names what was asked: the search can return a nearby topic.
        if (!titleMatches(cleanTitle, term)) return null
        val text = plain("$cleanTitle. $raw")
        return sentences(text, 5).ifBlank { null }
    }

    private val GENERIC = setOf("disease", "diseases", "disorder", "disorders", "syndrome", "infection", "infections", "condition", "conditions", "problem",
        "problems", "cancer", "pain", "the", "and", "of", "in", "for", "with", "enfermedad", "trastorno", "síndrome", "infección", "dolor", "de", "del", "la", "el")

    /**
     * 5.15.30: true only when [title] (the MedlinePlus topic's own title) names every key word of [term], so a
     * nearby topic ("Kidney Diseases" for "liver disease") is never read. Generic words like "disease" don't count.
     */
    fun titleMatches(title: String, term: String): Boolean {
        val t = title.lowercase(Locale.ROOT)
        val words = term.lowercase(Locale.ROOT).split(Regex("[\\s,()\\-/]+")).filter { it.length >= 3 && it !in GENERIC }
        if (words.isEmpty()) return t.contains(term.lowercase(Locale.ROOT).trim())
        return words.all { w -> t.contains(w.take(maxOf(4, w.length - 2))) }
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
