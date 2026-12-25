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

    // 5.15.24
    @Test fun renewWithMoneyAroundIsAPurchase() {
        assertEquals(AgentShield.PurchaseKind.SURE, AgentShield.purchaseKind("Resubscribe", "com.google.android.gm", ""))
        assertEquals(AgentShield.PurchaseKind.SURE, AgentShield.purchaseKind("Renew", "com.example", "Premium plan ¥980/month"))
        assertEquals(AgentShield.PurchaseKind.SURE, AgentShield.purchaseKind("再登録", "com.example", "プレミアム会員"))
        assertEquals(AgentShield.PurchaseKind.SURE, AgentShield.purchaseKind("更新する", "com.example", "年間プラン 4,800円"))
        assertEquals(AgentShield.PurchaseKind.SURE, AgentShield.purchaseKind("Renovar", "com.example", "suscripción"))
    }

    @Test fun renewWithoutMoneyIsOrdinary() {
        assertEquals(AgentShield.PurchaseKind.NONE, AgentShield.purchaseKind("更新する", "com.example", "アプリの最新版があります"))
        assertEquals(AgentShield.PurchaseKind.NONE, AgentShield.purchaseKind("更新", play, "アップデートがあります"))
        assertEquals(AgentShield.PurchaseKind.NONE, AgentShield.purchaseKind("再開する", "com.example", "動画を再生"))
    }

    @Test fun anAmountOutsideAStoreIsAsked() {
        assertEquals(AgentShield.PurchaseKind.UNSURE, AgentShield.purchaseKind("最大69,400円相当もらえる", "com.example", ""))
        assertEquals(AgentShield.PurchaseKind.SURE, AgentShield.purchaseKind("¥480で購入", "com.example", ""))
        assertEquals(AgentShield.PurchaseKind.SURE, AgentShield.purchaseKind("¥480", play, ""))
    }

    @Test fun freeInstallIsNotAPurchaseEvenWithPricesAround() {
        assertEquals(AgentShield.PurchaseKind.NONE, AgentShield.purchaseKind("インストール", play, "アプリ内購入あり ¥120 おすすめ ¥480"))
        assertEquals(AgentShield.PurchaseKind.NONE, AgentShield.purchaseKind("Install", play, "Contains ads $1.99"))
    }

    @Test fun playPriceButtonOnlyInPlay() {
        assertTrue(AgentShield.isPlayPriceButton("¥480", play))
        assertTrue(AgentShield.isPlayPriceButton("480円", play))
        assertTrue(AgentShield.isPlayPriceButton("$2.99", play))
        assertFalse(AgentShield.isPlayPriceButton("¥480", "com.example"))
        assertFalse(AgentShield.isPlayPriceButton("1-tap buy", play))
        assertFalse(AgentShield.isPlayPriceButton("¥480で購入", play))
        assertTrue(AgentShield.purchaseSheetShowing("Google Play ¥480 1-tap buy"))
        assertTrue(AgentShield.purchaseSheetShowing("ワンタップで購入 ¥480"))
        assertFalse(AgentShield.purchaseSheetShowing("Nova Launcher ¥480 4.5★"))
    }

    @Test fun cardFields() {
        listOf("カード番号", "Card number", "cc-number", "有効期限 (MM/YY)", "CVC", "Security code", "Número de tarjeta").forEach {
            assertTrue(it, AgentShield.isCardFieldText(it))
        }
        listOf("メールアドレス", "Name on account", "Search").forEach { assertFalse(it, AgentShield.isCardFieldText(it)) }
    }

    @Test fun onlyAClearNoGoesOn() {
        listOf("いいえ", "いいえ、違います", "違う", "No", "no it isn't", "Hindi", "Dili").forEach { assertTrue(it, VoiceInput.isNo(it)) }
        listOf("", "わからん", "I don't know", "いや、それ買うやつ", "はい", "maybe no", "not sure", "うーん").forEach { assertFalse(it, VoiceInput.isNo(it)) }
    }
}
