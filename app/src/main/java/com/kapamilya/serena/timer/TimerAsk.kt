package com.kapamilya.serena.timer

import java.util.Locale

/** 5.15.63: "タイマーあと何分？" and the like, in the five languages. Pure, for tests. */
object TimerAsk {
    private val JA = Regex("タイマー.*(あと|残り|のこり)|(あと|残り)\\s*(何|なん)\\s*(分|秒|時間).*タイマー")
    private val OTHER = Regex("(how (long|much time)|time left|time remaining).*timer|timer.*(left|remaining)|ilang minuto.*timer|timer.*(natitira|nahibilin)|cu[aá]nto.*temporizador|temporizador.*(queda|resta)")

    fun asksTimeLeft(request: String): Boolean {
        val r = request.trim()
        if (r.isEmpty()) return false
        // "タイマーを5分にセット" sets a timer; this is only for asking what is left.
        if (Regex("(セット|かけて|設定|set |start )").containsMatchIn(r.lowercase(Locale.ROOT))) return false
        return JA.containsMatchIn(r) || OTHER.containsMatchIn(r.lowercase(Locale.ROOT))
    }
}
