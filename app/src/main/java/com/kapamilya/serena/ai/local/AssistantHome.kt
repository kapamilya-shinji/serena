package com.kapamilya.serena.ai.local

import java.util.Locale

/**
 * 5.15.21: "go to the home screen" as a spoken request, in Serena's languages. Only a request to go home
 * counts: "駅のホーム", "駅のホームに行きたい" or "ホームセンター" never do: the word must be followed by going there, and not follow の.
 */
object AssistantHome {
    private val GO_HOME = listOf(
        // Japanese
        Regex("(?<!の)ホーム(画面)?(に|へ)(戻|もど|帰|かえ|行|い)(っ|り|れ|る|く|こ)"),
        Regex("(?<!の)ホーム(画面)?を(開|ひら)"),
        // English
        Regex("\\b(go|back|return|take me)( back)?( to)?( the)? home( screen)?\\b"),
        // Tagalog
        Regex("\\b(bumalik|pumunta|balik)( ka)? sa home( screen)?\\b"),
        // Cebuano
        Regex("\\b(balik|adto|muadto|mobalik)( sa)? home( screen)?\\b"),
        // Spanish
        Regex("\\b(ir|ve|vuelve|volver|regresa|regresar)( a)?( la)? (inicio|pantalla de inicio)\\b"),
    )

    /** Leftover words that don't ask for anything more. */
    private val POLITE = Regex("(ください|下さい|ちょうだい|お願い(します)?|して|て|よ|ね|な|please|po|palihug|por favor|now|ahora|[、。,.!！?？\\s])", RegexOption.IGNORE_CASE)

    fun mentionsGoHome(request: String): Boolean {
        val r = request.lowercase(Locale.ROOT)
        return GO_HOME.any { it.containsMatchIn(r) }
    }

    /** True when the whole request is only "go home" (said politely or not), with no other step after it. */
    fun isOnlyGoHome(request: String): Boolean {
        val r = request.lowercase(Locale.ROOT).trim()
        val hit = GO_HOME.firstOrNull { it.containsMatchIn(r) } ?: return false
        val rest = hit.replace(r, " ")
            .replace(Regex("^(て|って|ってください|てください|り|る|く)"), "")
        val left = POLITE.replace(rest, "")
        // Verb endings that may remain after the match (戻って, 行ってください, 帰ろう...).
        return left.replace(Regex("[っりれるくてこうよ]"), "").length <= 1
    }
}
