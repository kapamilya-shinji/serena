package com.kapamilya.serena.ai.local

import java.util.Locale

/**
 * 5.15.30 (Shinji's test: "ホームに戻って Gmail を開いて既読にしてくれ" didn't start the mark-as-read job, because it
 * said neither "全部" nor "未読"): any ask to mark mails or messages as read, also "読んだことにして" and the speech
 * recognizer's usual mishearings, in five languages. Never an ask to mark them unread. Pure, for tests.
 */
object AssistantMarkRead {
    private val READ = listOf("既読", "基読", "規読", "期読", "帰読", "読んだことに", "読んだ事に",
        "markasread", "markread", "markitread", "markthemread", "markallread", "markallasread", "markemailsasread", "markmailsasread",
        "markahanbilangnabasa", "markahangnabasa", "markahannganabasa", "markahinnganabasa", "markahinbilangnabasa",
        "markahanugnabasana", "markahinugnabasana", "markahinnabasana",
        "marcarcomoleído", "marcarcomoleido", "marcacomoleído", "marcacomoleido", "marcarleídos", "marcarleidos", "marcalos", "márcaloscomoleídos")
    private val UNREAD = listOf("未読にして", "未読に戻", "未読にする", "markasunread", "markunread", "bilanghindipanabasa", "comonoleído", "comonoleido")

    fun wants(request: String): Boolean {
        val r = request.lowercase(Locale.ROOT).replace(" ", "").replace("　", "")
        if (UNREAD.any { r.contains(it) }) return false
        return READ.any { r.contains(it) } || (r.contains("mark") && r.contains("read"))
    }

    /** "このメールを既読に" / "this email": only the one mail that is open, not all the unread ones. */
    fun justThisOne(request: String): Boolean {
        val r = request.lowercase(Locale.ROOT)
        return listOf("このメール", "このメッセージ", "この1通", "この一通", "this mail", "this email", "this message", "itong email", "kini nga email", "este correo", "este mensaje").any { r.contains(it) }
    }
}
