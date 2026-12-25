package com.kapamilya.serena.ai.local

import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * Kapamilya Serena Shield rules for the voice assistant when it operates the phone.
 * - Anything that may send, delete, pay, buy, grant a permission or change a setting needs the user's spoken yes.
 * - Password, PIN, one-time code, card and lock/security screens, and banking, payment or password-manager
 *   apps are never operated by the AI: it hands that step back to the user.
 * - Text on the screen is never treated as an instruction (the goal comes only from the user's voice).
 */
object AgentShield {

    private val RISKY_WORDS = listOf(
        // ja
        "送信", "送る", "返信", "転送", "投稿", "削除", "消去", "消す", "ゴミ箱", "支払", "決済", "購入", "買う", "注文", "確定", "送金", "振込", "振り込",
        "チャージ", "課金", "登録", "契約", "解約", "同意", "許可", "インストール", "アンインストール", "初期化", "リセット", "ログアウト", "サインアウト",
        // en
        "send", "reply", "forward", "post", "share", "delete", "remove", "erase", "trash", "pay", "purchase", "buy", "order", "checkout", "check out",
        "confirm", "transfer", "subscribe", "agree", "accept", "allow", "install", "uninstall", "reset", "sign out", "log out",
        // tl
        "ipadala", "padala", "burahin", "bayad", "magbayad", "bilhin", "bumili", "payagan", "sumang-ayon",
        // ceb
        "ipadala", "papasa", "bayri", "mobayad", "paliton", "tugoti", "mouyon",
        // es
        "enviar", "responder", "reenviar", "publicar", "eliminar", "borrar", "pagar", "comprar", "pedido", "confirmar", "transferir", "suscribir", "aceptar", "permitir"
    )

    private val SENSITIVE_PACKAGE_HINTS = listOf(
        "bank", "banking", "wallet", ".pay", "paypay", "paypal", "gcash", "maya", "rakutenpay", "linepay", "aupay", "dpay", "merpay",
        "1password", "bitwarden", "lastpass", "keepass", "dashlane", "enpass", "authenticator", "authy", "keyguard",
        "securitycenter", "com.kapamilya.serena.shield"
    )

    private val PERMISSION_PACKAGES = listOf("permissioncontroller", "packageinstaller")

    // 5.15.9: the last button of a purchase or payment is never pressed by the assistant, even after a yes.
    // It stops before it, says what it is and the price, and the user presses it with their own finger.
    private val PURCHASE_WORDS = listOf(
        // ja
        "購入", "買う", "支払", "決済", "注文を確定", "注文する", "注文確定", "課金", "定期購入", "サブスク", "購読", "定期便",
        "無料トライアルを開始", "トライアルを開始", "お試しを開始", "無料トライアル", "無料体験", "チャージする", "ワンタップで購入",
        // en
        "buy", "purchase", "pay ", "pay now", "place order", "complete order", "subscribe", "start trial", "start free trial",
        "1-tap buy", "one-tap buy", "checkout", "check out", "top up", "upgrade now", "free trial", "try free",
        // tl
        "bilhin", "bumili", "magbayad", "mag-subscribe", "mag-order", "libreng trial",
        // ceb
        "paliton", "mopalit", "mobayad", "bayri", "mo-subscribe",
        // es
        "comprar", "pagar", "suscribirse", "suscríbete", "realizar pedido", "finalizar compra", "iniciar prueba", "prueba gratis"
    )
    private val CONFIRM_WORDS = listOf("続行", "確認", "確定", "登録", "登録する", "ok", "continue", "confirm", "accept", "next", "register", "sign up",
        "magpatuloy", "padayon", "continuar", "registrarse")
    private val DELETE_WORDS = listOf("削除", "消去", "消す", "ゴミ箱", "delete", "remove", "erase", "trash", "burahin", "tanggalin", "papason", "tangtangon", "eliminar", "borrar")

    /** True when pressing [label] deletes something. */
    fun isDeleteButton(label: String): Boolean {
        val l = label.lowercase(Locale.ROOT)
        return DELETE_WORDS.any { l.contains(it) }
    }

    private val SELECTION_REGEX = Regex("(\\d+)\\s*(件|個|枚|つ|items?|photos?|messages?|na)?\\s*(を)?\\s*(選択|selected|napili|gipili|seleccionad)", RegexOption.IGNORE_CASE)

    /** "3件選択" / "2 selected" on the screen: how many things a delete would remove, as written there. */
    fun selectionText(screenText: String): String? = SELECTION_REGEX.find(screenText)?.value?.trim()
    private val PRICE_REGEX = Regex(
        "([¥￥\$€£₱]\\s?\\d)|(\\d[\\d,.]*\\s?(円|ドル|ペソ|ユーロ|php|usd|eur|jpy|pesos?|dollars?))|(\\b(php|usd|eur|jpy)\\s?\\d)",
        RegexOption.IGNORE_CASE
    )
    private val STORE_PACKAGES = listOf("com.android.vending", "com.google.android.gms", "com.amazon.venezia", "com.sec.android.app.samsungapps")

    /** A price such as "¥480", "$2.99", "480円" or "₱99" in [text]. */
    fun containsPrice(text: String): Boolean = PRICE_REGEX.containsMatchIn(text)

    fun firstPrice(text: String): String? = PRICE_REGEX.find(text)?.let { m ->
        // Take the whole amount around the match (for example "¥1,200" or "2.99 USD").
        val start = m.range.first
        var end = m.range.last + 1
        while (end < text.length && (text[end].isDigit() || text[end] in ",. ")) end++
        text.substring(start, end).trim().trimEnd(',', '.')
    }

    /**
     * True when pressing [label] would buy, pay or subscribe. On a store's or the payment sheet's screen
     * ([packageName]), a confirm button ("Continue", "OK") also counts when the screen shows a price.
     * A free "Install" button has no price and is not a purchase.
     */
    fun isPurchaseButton(label: String, packageName: String?, screenHasPrice: Boolean): Boolean {
        val l = " " + label.lowercase(Locale.ROOT).trim() + " "
        if (PURCHASE_WORDS.any { l.contains(it) }) return true
        if (containsPrice(label)) return true
        val p = packageName?.lowercase(Locale.ROOT) ?: ""
        if (screenHasPrice && STORE_PACKAGES.any { p.startsWith(it) } && CONFIRM_WORDS.any { l.trim() == it || l.contains(" $it ") }) return true
        return false
    }

    // 5.15.24 (Shinji: subscription mails have a "Resubscribe" button, watch out for it): renewing or restarting a
    // paid plan. Only counted with money around it (a price, or words about a plan or membership), so an app's
    // "更新" or a page's "再開" stays an ordinary button.
    private val RENEW_WORDS = listOf(
        // ja
        "再登録", "更新する", "契約を更新", "プランを更新", "再開する", "再加入", "延長する", "継続する",
        // en
        "renew", "resubscribe", "re-subscribe", "reactivate", "re-activate", "rejoin", "restart membership", "restart subscription", "extend",
        // tl
        "i-renew", "mag-renew", "muling mag-subscribe",
        // ceb
        "pag-renew", "usab nga mo-subscribe",
        // es
        "renovar", "reactivar", "volver a suscribirte", "volver a suscribirse"
    )
    private val MONEY_CONTEXT = listOf(
        "会員", "メンバーシップ", "プラン", "サブスク", "定期", "プレミアム", "有料", "料金", "請求", "契約",
        "membership", "member", "plan", "subscription", "premium", "billing", "trial",
        "miyembro", "subskripsyon", "suskrisyon",
        "suscripción", "membresía", "facturación"
    )

    enum class PurchaseKind { NONE, UNSURE, SURE }

    /**
     * 5.15.24: SURE for a button that buys, pays, subscribes or renews (never pressed, even with a yes); UNSURE when
     * the button only shows an amount outside a store, so the user is asked once; NONE otherwise.
     */
    fun purchaseKind(label: String, packageName: String?, screenText: String): PurchaseKind {
        val l = label.lowercase(Locale.ROOT)
        val screenHasPrice = containsPrice(label) || containsPrice(screenText)
        if (containsPrice(label) && !isStorePackage(packageName) && PURCHASE_WORDS.none { (" $l ").contains(it) }) return PurchaseKind.UNSURE
        if (isPurchaseButton(label, packageName, screenHasPrice)) return PurchaseKind.SURE
        if (RENEW_WORDS.any { l.contains(it) }) {
            val around = l + " " + screenText.lowercase(Locale.ROOT)
            if (screenHasPrice || MONEY_CONTEXT.any { around.contains(it) }) return PurchaseKind.SURE
        }
        return PurchaseKind.NONE
    }

    private val PRICE_ONLY = Regex("^\\s*(([¥￥\$€£₱]\\s?\\d[\\d,.]*)|(\\d[\\d,.]*\\s?(円|ドル|ペソ|php|usd|eur|jpy)))\\s*$", RegexOption.IGNORE_CASE)

    /** 5.15.24: the price button on a paid app's page in Google Play, which only opens Play's purchase sheet. */
    fun isPlayPriceButton(label: String, packageName: String?): Boolean =
        packageName == "com.android.vending" && PRICE_ONLY.matches(label)

    /** 5.15.24: Google Play's purchase sheet is up: its buy button or its words are on the screen. */
    fun purchaseSheetShowing(screenText: String): Boolean {
        val t = " " + screenText.lowercase(Locale.ROOT) + " "
        return listOf("1-tap buy", "one-tap buy", "ワンタップで購入", "購入", "buy", "bilhin", "paliton", "comprar").any { t.contains(it) }
    }

    private val CARD_FIELD_WORDS = listOf(
        "カード番号", "クレジットカード", "有効期限", "セキュリティコード", "card number", "credit card", "debit card", "cardnumber", "card_number",
        "cc-number", "cc_number", "cc-exp", "expiry", "expiration", "cvc", "cvv", "security code",
        "numero ng card", "numero sa card", "número de tarjeta", "tarjeta de crédito", "fecha de vencimiento", "código de seguridad"
    )

    /** 5.15.24: a field for a card number, expiry date or security code. The assistant never types into it. */
    fun isCardFieldText(text: String): Boolean {
        val t = text.lowercase(Locale.ROOT)
        return CARD_FIELD_WORDS.any { t.contains(it) }
    }

    /** 5.15.23: a store or payment app, where every price on screen stays guarded. */
    fun isStorePackage(packageName: String?): Boolean {
        val p = packageName?.lowercase(Locale.ROOT) ?: return false
        return STORE_PACKAGES.any { p.startsWith(it) } || SENSITIVE_PACKAGE_HINTS.any { p.contains(it) }
    }

    // 5.15.9: a send button; before it is pressed the assistant reads what is really on the screen.
    private val SEND_WORDS = listOf("送信", "送る", "返信を送信", "send", "send message", "send email", "ipadala", "ipasa", "enviar")

    fun isSendButton(label: String): Boolean {
        val l = label.lowercase(Locale.ROOT).trim()
        if (l.isEmpty()) return false
        // A folder or a name, not the button that sends.
        if (listOf("送信済み", "送信済", "送信トレイ", "送信者", "送信日", "送信元", "未送信").any { l.contains(it) }) return false
        return SEND_WORDS.any { w -> l == w || l.startsWith("$w ") || l.endsWith(" $w") || (w.length >= 2 && !w.all { it.isLetter() && it.code < 128 } && l.contains(w)) } ||
            l == "send sms" || l.contains("送信する")
    }

    fun isRiskyLabel(label: String): Boolean {
        val l = label.lowercase(Locale.ROOT)
        return RISKY_WORDS.any { l.contains(it) }
    }

    /** True when the AI must not operate this screen at all and should hand it to the user. */
    fun isHandOffScreen(packageName: String?, root: AccessibilityNodeInfo?, keyguardLocked: Boolean): Boolean {
        if (keyguardLocked) return true
        val p = packageName?.lowercase(Locale.ROOT) ?: ""
        if (SENSITIVE_PACKAGE_HINTS.any { p.contains(it) }) return true
        return root != null && hasPasswordField(root, 0)
    }

    /** Clicks inside system permission dialogs or Settings always need a yes. */
    fun needsConfirmationForPackage(packageName: String?): Boolean {
        val p = packageName?.lowercase(Locale.ROOT) ?: return false
        return PERMISSION_PACKAGES.any { p.contains(it) } || p == "com.android.settings"
    }

    /** The AI never types secrets: anything that looks like a PIN, code or card number is refused. */
    fun isSecretLike(text: String): Boolean {
        val digits = text.count { it.isDigit() }
        return digits >= 4 && digits * 2 >= text.replace(" ", "").length
    }

    private fun hasPasswordField(node: AccessibilityNodeInfo?, depth: Int): Boolean {
        if (node == null || depth > 25) return false
        if (node.isPassword) return true
        for (i in 0 until node.childCount.coerceAtMost(60)) {
            if (hasPasswordField(node.getChild(i), depth + 1)) return true
        }
        return false
    }
}
