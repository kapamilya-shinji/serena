package com.shinji.serena

import com.kapamilya.serena.ai.local.AssistantHome
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantHomeTest {
    @Test fun goHomeAlone() {
        listOf("ホームに戻って", "ホームに戻ってください", "ホームに行って", "ホーム画面に戻って", "ホームへ戻って。",
            "go home", "Go to the home screen", "back to home please", "bumalik sa home", "balik sa home",
            "volver a inicio").forEach { assertTrue(it, AssistantHome.isOnlyGoHome(it)) }
    }

    @Test fun moreStepsOrOtherMeaning() {
        listOf("ホームに戻ってGmailを開いて", "駅のホームはどこ", "ホームセンターに行きたい", "ホームセンターの営業時間",
            "go home and open gmail").forEach { assertFalse(it, AssistantHome.isOnlyGoHome(it)) }
        assertFalse(AssistantHome.mentionsGoHome("駅のホームはどこ"))
        assertFalse(AssistantHome.mentionsGoHome("ホームセンターに行きたい"))
        assertFalse(AssistantHome.mentionsGoHome("駅のホームに行きたい"))
        assertFalse(AssistantHome.mentionsGoHome("what is on the home screen"))
        assertTrue(AssistantHome.mentionsGoHome("ホームに戻ってGmailを開いて"))
    }
}
