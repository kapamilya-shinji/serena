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
