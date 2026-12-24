package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.15.11: the assistant's guards for purchases, sends and deletes. */
class AgentShieldTest {
    private val play = "com.android.vending"

    @Test fun purchaseWordsInFiveLanguages() {
        listOf("購入", "定期購入", "無料トライアルを開始", "無料トライアル", "Buy", "Subscribe", "Start free trial", "1-tap buy",
            "Bilhin", "Magbayad", "Paliton", "Mobayad", "Comprar", "Suscribirse", "Prueba gratis").forEach {
            assertTrue(it, AgentShield.isPurchaseButton(it, "com.example", false))
        }
    }

    @Test fun priceOnlyButtonIsAPurchase() {
        listOf("¥480", "￥1,200", "$2.99", "€4,99", "₱99", "480円", "2.99 USD").forEach {
            assertTrue(it, AgentShield.isPurchaseButton(it, play, false))
        }
    }

    @Test fun registerOrContinueOnAStoreSheetWithAPriceIsAPurchase() {
        assertTrue(AgentShield.isPurchaseButton("登録", play, true))
        assertTrue(AgentShield.isPurchaseButton("続行", play, true))
        assertTrue(AgentShield.isPurchaseButton("Continue", "com.google.android.gms", true))
        // Not on a store, or no price on the screen: an ordinary button.
        assertFalse(AgentShield.isPurchaseButton("登録", "com.example.app", true))
        assertFalse(AgentShield.isPurchaseButton("続行", play, false))
    }

    @Test fun freeButtonsAreNotPurchases() {
        listOf("インストール", "Install", "開く", "Open", "更新", "アップデート", "Payment settings", "Display").forEach {
            assertFalse(it, AgentShield.isPurchaseButton(it, play, true))
        }
    }

    @Test fun firstPriceTakesTheWholeAmount() {
        assertEquals("¥1,200", AgentShield.firstPrice("合計 ¥1,200 （税込）"))
        assertNull(AgentShield.firstPrice("無料"))
    }

    @Test fun sendButtons() {
        listOf("送信", "送る", "Send", "Send message", "Ipadala", "Enviar").forEach { assertTrue(it, AgentShield.isSendButton(it)) }
        listOf("送信済み", "Sent", "Sender", "Sending options").forEach { assertFalse(it, AgentShield.isSendButton(it)) }
    }

    @Test fun deleteButtonsAndSelectionCount() {
        listOf("削除", "ゴミ箱に移動", "Delete", "Remove", "Burahin", "Eliminar").forEach { assertTrue(it, AgentShield.isDeleteButton(it)) }
        assertFalse(AgentShield.isDeleteButton("保存"))
        assertEquals("3件選択", AgentShield.selectionText("戻る 3件選択 削除"))
        assertEquals("2 selected", AgentShield.selectionText("2 selected Delete"))
        assertNull(AgentShield.selectionText("受信トレイ"))
    }
}
