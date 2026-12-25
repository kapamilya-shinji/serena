package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.15.32: medicine questions by name, and the answer built from a Wikipedia article (sample text, not real). */
class DrugInfoTest {
    @Test fun names() {
        assertEquals("テグレトール", DrugInfo.term("テグレトールって何"))
        // Shinji's own words in his test of 5.15.31.
        assertEquals("テグレトール", DrugInfo.term("テグレトールってなーに？"))
        assertTrue(DrugInfo.asksWhatIs("テグレトールってなーに？"))
        assertEquals("テグレトール", DrugInfo.term("テグレトールの副作用を細かく教えて"))
        assertEquals("carbamazepine", DrugInfo.term("what are the side effects of carbamazepine"))
        assertTrue(DrugInfo.asksSideEffects("テグレトールの副作用を細かく教えて"))
        assertTrue(DrugInfo.asksWhatIs("テグレトールって何"))
        assertTrue(DrugInfo.asksMore("もっと詳しく"))
        assertFalse(DrugInfo.asksSideEffects("今日のニュース"))
    }

    private val sample = """カルバマゼピンは、抗てんかん薬の一種である。三叉神経痛にも使われる。
== 効能・効果 ==
てんかん、躁状態、三叉神経痛。
== 副作用 ==
眠気、めまい、ふらつきが多い。吐き気が出ることもある。発疹が出ることがある。かすみ目も報告されている。重篤な皮膚障害が起きることがあり、その場合は直ちに受診する。
=== その他 ===
血液の異常が起きることがある。
== 相互作用 ==
グレープフルーツジュースで血中濃度が上がる。多くの薬と飲み合わせに注意が要る。
== 注意 ==
急に中止すると発作が起きることがある。"""

    @Test fun answerOrder() {
        val a = DrugInfo.Article("カルバマゼピン", sample, listOf("Category:抗てんかん薬"), "ja")
        assertTrue(DrugInfo.isDrug(a))
        val ans = DrugInfo.answer(a)
        assertNotNull(ans)
        ans!!
        assertTrue(ans.what.startsWith("カルバマゼピンは"))
        assertTrue(ans.side.contains("眠気"))
        assertTrue(ans.serious.contains("直ちに"))
        assertTrue(ans.avoid.contains("グレープフルーツ"))
        assertTrue(ans.stopping.contains("急に中止"))
        assertTrue(ans.sideFull.contains("血液の異常"))
    }

    @Test fun notADrug() {
        val temple = DrugInfo.Article("薬師寺", "薬師寺は奈良市にある寺院である。", listOf("Category:奈良市の寺院"), "ja")
        assertFalse(DrugInfo.isDrug(temple))
        val app = DrugInfo.Article("YouTube", "YouTube is an online video sharing platform.", listOf("Category:Video hosting"), "en")
        assertFalse(DrugInfo.isDrug(app))
    }
}

/** 5.15.33: the call test and notice phrases, and legal questions. No real number is ever dialled in a test. */
class CallOfferPhrasesTest {
    @Test fun phrases() {
        assertTrue(MedicalInfo.asksCallTest("発信のテスト"))
        assertTrue(MedicalInfo.asksCallTest("call test"))
        assertFalse(MedicalInfo.asksCallTest("胸がすごく痛い"))
        assertTrue(MedicalInfo.asksNotice("医療の注意書きを読んで"))
        assertTrue(MedicalInfo.isLegal("慰謝料はもらえる？"))
        assertFalse(MedicalInfo.isLegal("今日の天気"))
    }
}
