package com.kapamilya.serena.ai.local

import java.util.Locale

/**
 * 5.15.40 (Shinji: "アシスタントを今のクロードができる最上位まで持ってけ"): understands a spoken request as steps,
 * before the on-device AI is asked, so a different wording doesn't make it fall through.
 * - [split] cuts a request into its steps in the order said ("ホームに戻って Gmail を開いて既読にして" -> home, open
 *   Gmail, mark read), in five languages.
 * - [kind] names what one step asks for. Anything not recognised stays [Kind.OPERATE] (the AI works it out on
 *   screen) or [Kind.ANSWER] (a question).
 * - [resolve] fills "それ", "さっきの", "it", "that" from the previous request's app or topic.
 * Safety words (emergency, self-harm) are never decided here: they are checked before this, as before. Pure, for tests.
 */
object AssistantIntent {
    enum class Kind { GO_HOME, OPEN_APP, MARK_READ, CALL, MEMORY, DRUG, MEDICAL, WEB, GO_BACK, STOP, OPERATE, ANSWER }

    // Step connectors. Japanese: a て-form followed by more words ("戻って、Gmailを開いて"); others: "and then" etc.
    private val SPLIT_JA = Regex("(?<=(戻って|もどって|行って|いって|開いて|ひらいて|起動して|帰って|かえって|閉じて|押して|探して|検索して|見て|読んで))[、,\\s]*(それから|そして|次に|で、)?\\s*(?=\\S)")
    private val SPLIT_OTHER = Regex("\\s*(,\\s*)?\\b(and then|then|after that|and|tapos|pagkatapos|unya|dayon|y luego|luego|después)\\b\\s*", RegexOption.IGNORE_CASE)

    fun split(request: String): List<String> {
        val r = request.trim().trimEnd('。', '.', '！', '!')
        val ja = r.split(SPLIT_JA).map { it.trim().trim('、', ',') }.filter { it.isNotBlank() }
        val parts = if (ja.size > 1) ja else r.split(SPLIT_OTHER).map { it.trim().trim(',') }.filter { it.isNotBlank() }
        // Only split when each step stands alone as an action; otherwise keep the request whole.
        return if (parts.size > 1 && parts.all { kind(it) != Kind.ANSWER }) parts else listOf(r)
    }

    private val OPEN = listOf("開いて", "開け", "ひらいて", "起動", "立ち上げ", "open", "launch", "start the", "buksan", "buksan mo", "ablihi", "abre", "abrir")
    private val BACK = listOf("前の画面", "一つ戻", "ひとつ戻", "戻るボタン", "go back", "back one", "bumalik ng isa", "atras", "vuelve atrás")
    private val STOP = listOf("止めて", "とめて", "やめて", "ストップ", "stop", "cancel", "tama na", "hunong", "para", "detente")
    private val CALL = Regex("(電話して|電話をかけ|に電話|へ電話|\\bcall\\b|\\btawagan\\b|\\btawgi\\b|\\bllama\\b|\\bllamar\\b)", RegexOption.IGNORE_CASE)
    private val QUESTION = Regex("(\\?|？|ですか|ますか|かな|って何|ってなに|ってなーに|とは|どう|いつ|どこ|誰|なぜ|何|\\bwhat\\b|\\bwho\\b|\\bwhen\\b|\\bwhere\\b|\\bwhy\\b|\\bhow\\b|\\bano\\b|\\bsino\\b|\\bunsa\\b|\\bqué\\b|\\bquién\\b|\\bcómo\\b)", RegexOption.IGNORE_CASE)
    private val ACTION = listOf("して", "やって", "押", "送", "消", "を書いて", "書いてください", "打って", "入力", "探して", "検索", "再生", "スクロール", "選んで", "オンに", "オフに",
        "tap", "press", "send", "delete", "type", "write", "search", "play", "scroll", "select", "turn on", "turn off",
        "pindutin", "ipadala", "burahin", "i-type", "ipindot", "ipadala", "pulsa", "envía", "borra", "escribe", "busca")

    fun kind(step: String): Kind {
        val r = step.lowercase(Locale.ROOT)
        if (AssistantHome.mentionsGoHome(step) && AssistantHome.isOnlyGoHome(step)) return Kind.GO_HOME
        if (AssistantMemory.understand(step) != null) return Kind.MEMORY
        if (AssistantMarkRead.wants(step)) return Kind.MARK_READ
        if (CALL.containsMatchIn(r)) return Kind.CALL
        if (STOP.any { r.trim() == it || r.trim().startsWith("$it ") } && r.length <= 12) return Kind.STOP
        if (BACK.any { r.contains(it) }) return Kind.GO_BACK
        if (OPEN.any { r.contains(it) } && openTarget(step).isNotBlank()) return Kind.OPEN_APP
        if (DrugInfo.asksSideEffects(step)) return Kind.DRUG
        if (MedicalInfo.isMedical(step)) return Kind.MEDICAL
        if (AssistantWeb.kind(step) != null) return Kind.WEB
        if (ACTION.any { r.contains(it) }) return Kind.OPERATE
        if (QUESTION.containsMatchIn(r)) return Kind.ANSWER
        return Kind.OPERATE
    }

    /** The app named in an "open" step ("Gmail を開いて" -> "Gmail"), or "". */
    fun openTarget(step: String): String {
        var t = " " + step.trim() + " "
        listOf("を開いてください", "を開いて", "開いてください", "開いて", "を起動して", "起動して", "を立ち上げて", "を開け", "開け", "アプリ",
            "please", "open up", "open", "launch", "start the", "the app", "app", "buksan mo ang", "buksan ang", "buksan", "ablihi ang", "ablihi", "abre la", "abre el", "abre", "abrir", "por favor")
            .forEach { t = t.replace(it, " ", ignoreCase = true) }
        return t.replace(Regex("\\s+"), " ").trim().trimEnd('を', 'の', 'は', '、').trim()
    }

    private val REF = Regex("(それ|さっきの|今の|前の|そのアプリ|その薬|\\bit\\b|\\bthat\\b|\\bthat one\\b|\\biyon\\b|\\bniana\\b|\\bkana\\b|\\beso\\b|\\beso mismo\\b)", RegexOption.IGNORE_CASE)

    /** "それの副作用は" after "テグレトールって何" -> "テグレトールの副作用は"; "それを開いて" after a Gmail request -> "Gmailを開いて". */
    fun resolve(request: String, lastApp: String?, lastTopic: String?): String {
        if (!REF.containsMatchIn(request)) return request
        val r = request.lowercase(Locale.ROOT)
        val wantsApp = OPEN.any { r.contains(it) } || r.contains("アプリ") || r.contains("app")
        val fill = (if (wantsApp) lastApp ?: lastTopic else lastTopic ?: lastApp) ?: return request
        return REF.replaceFirst(request, fill)
    }
}
