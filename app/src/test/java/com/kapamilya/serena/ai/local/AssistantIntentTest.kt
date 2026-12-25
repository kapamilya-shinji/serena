package com.kapamilya.serena.ai.local

import com.kapamilya.serena.ai.local.AssistantIntent.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 5.15.40: how the assistant reads spoken requests, from Shinji's own failures and common apps, in five
 * languages. The share that passes is printed, and every one must pass.
 */
class AssistantIntentTest {
    private val examples: List<Pair<String, Kind>> = listOf(
        // Shinji's own words that went wrong before
        "ホームに戻って" to Kind.GO_HOME,
        "既読にしてくれ" to Kind.MARK_READ,
        "テグレトールの副作用を細かく教えて" to Kind.DRUG,
        "今日のニュース" to Kind.WEB,
        // Japanese
        "ホームに戻ってください" to Kind.GO_HOME,
        "Gmailを開いて" to Kind.OPEN_APP,
        "YouTubeを起動して" to Kind.OPEN_APP,
        "LINEを開いて" to Kind.OPEN_APP,
        "設定を開いて" to Kind.OPEN_APP,
        "未読のメールを全部既読にして" to Kind.MARK_READ,
        "読んだことにして" to Kind.MARK_READ,
        "お母さんに電話して" to Kind.CALL,
        "090-1234-5678に電話をかけて" to Kind.CALL,
        "俺の名前はShinjiって覚えといて" to Kind.MEMORY,
        "何覚えとる？" to Kind.MEMORY,
        "コーヒーのことを忘れて" to Kind.MEMORY,
        "インフルエンザの症状を教えて" to Kind.MEDICAL,
        "ロキソニンは妊娠中に飲める？" to Kind.MEDICAL,
        "明日の天気" to Kind.WEB,
        "大垣のニュースを教えて" to Kind.WEB,
        "前の画面に戻って" to Kind.GO_BACK,
        "止めて" to Kind.STOP,
        "検索ボックスに猫と入力して" to Kind.OPERATE,
        "この動画を再生して" to Kind.OPERATE,
        "送信ボタンを押して" to Kind.OPERATE,
        "Wi-Fiをオンにして" to Kind.OPERATE,
        "これ何て書いてある？" to Kind.ANSWER,
        "元気？" to Kind.ANSWER,
        // English
        "go back to the home screen" to Kind.GO_HOME,
        "open Gmail" to Kind.OPEN_APP,
        "launch Spotify" to Kind.OPEN_APP,
        "mark all as read" to Kind.MARK_READ,
        "call Mom" to Kind.CALL,
        "remember that I use TalkBack" to Kind.MEMORY,
        "what are the side effects of ibuprofen" to Kind.DRUG,
        "what's the weather tomorrow" to Kind.WEB,
        "today's news" to Kind.WEB,
        "go back" to Kind.GO_BACK,
        "stop" to Kind.STOP,
        "press the send button" to Kind.OPERATE,
        "type hello in the search box" to Kind.OPERATE,
        "how are you?" to Kind.ANSWER,
        // Tagalog
        "bumalik sa home" to Kind.GO_HOME,
        "buksan ang Gmail" to Kind.OPEN_APP,
        "markahan bilang nabasa" to Kind.MARK_READ,
        "tawagan si Mama" to Kind.CALL,
        "pindutin ang send" to Kind.OPERATE,
        // Cebuano
        "balik sa home" to Kind.GO_HOME,
        "ablihi ang YouTube" to Kind.OPEN_APP,
        "tawgi si Papa" to Kind.CALL,
        // Spanish
        "vuelve a la pantalla de inicio" to Kind.GO_HOME,
        "abre Gmail" to Kind.OPEN_APP,
        "marcar como leídos" to Kind.MARK_READ,
        "llama a mamá" to Kind.CALL,
        "efectos secundarios del ibuprofeno" to Kind.DRUG,
        "pulsa el botón de enviar" to Kind.OPERATE,
    )

    @Test fun kinds() {
        val misses = examples.filter { (q, k) -> AssistantIntent.kind(q) != k }.map { (q, k) -> "$q: expected $k, got ${AssistantIntent.kind(q)}" }
        println("AssistantIntent: ${examples.size - misses.size} of ${examples.size} passed")
        assertEquals(misses.joinToString("\n"), 0, misses.size)
    }

    @Test fun steps() {
        assertEquals(listOf("ホームに戻って", "Gmail を開いて", "既読にしてくれ"), AssistantIntent.split("ホームに戻って Gmail を開いて既読にしてくれ"))
        assertEquals(listOf("open Gmail", "mark all as read"), AssistantIntent.split("open Gmail and then mark all as read"))
        assertEquals(listOf("今日のニュース"), AssistantIntent.split("今日のニュース"))
        assertEquals(listOf("テグレトールってなーに？"), AssistantIntent.split("テグレトールってなーに？"))
        assertEquals("Gmail", AssistantIntent.openTarget("Gmail を開いて"))
        assertEquals("YouTube", AssistantIntent.openTarget("ablihi ang YouTube"))
    }

    @Test fun references() {
        assertEquals("テグレトールの副作用は", AssistantIntent.resolve("それの副作用は", lastApp = "Gmail", lastTopic = "テグレトール"))
        assertEquals("Gmailを開いて", AssistantIntent.resolve("それを開いて", lastApp = "Gmail", lastTopic = null))
        assertEquals("今日のニュース", AssistantIntent.resolve("今日のニュース", lastApp = "Gmail", lastTopic = "テグレトール"))
        // 5.15.42: ordinary words are never replaced.
        assertEquals("今の天気は？", AssistantIntent.resolve("今の天気は？", lastApp = "Gmail", lastTopic = "テグレトール"))
        assertEquals("前のメールを読んで", AssistantIntent.resolve("前のメールを読んで", lastApp = "Gmail", lastTopic = "テグレトール"))
        assertEquals("I think that this is fine", AssistantIntent.resolve("I think that this is fine", lastApp = "Gmail", lastTopic = "carbamazepine"))
        assertEquals("open Gmail", AssistantIntent.resolve("open it", lastApp = "Gmail", lastTopic = null))
        assertEquals("what are carbamazepine's side effects", AssistantIntent.resolve("what are its side effects", lastApp = null, lastTopic = "carbamazepine"))
    }
}
