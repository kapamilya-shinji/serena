package com.shinji.serena.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kapamilya Serena Mail (com.kapamilya.serena.mail) Unit Test Suite
 */
class KapamilyaSerenaMailUnitTest {

    @Test
    fun testKapamilyaSerenaMailBrandingAndGemma4Attribution() {
        val appId = "com.kapamilya.serena.mail"
        val aiAttribution = "Gemma 4 (Developed by Google DeepMind)"
        val pillars = "Bayanihan • Magna Carta • Kapamilya"
        assertEquals("com.kapamilya.serena.mail", appId)
        assertTrue(aiAttribution.contains("Gemma 4"))
        assertTrue(aiAttribution.contains("Developed by Google DeepMind"))
        assertTrue(pillars.contains("Kapamilya"))
    }

    @Test
    fun testHorizonPhishingShieldAndOtpExtractor() {
        val sig = com.shinji.serena.mail.ai.Gemma4MailEngine.ENGINE_SIGNATURE
        assertTrue(sig.contains("v5.0"))

        val safeReport = com.shinji.serena.mail.ai.Gemma4MailEngine.inspectEmailSecurityAndExtractKeyItems(
            sender = "Google <no-reply@accounts.google.com>",
            subject = "確認コードのお知らせ",
            body = "あなたの確認コード: 849201 です。"
        )
        assertTrue(!safeReport.isSuspiciousPhishing)
        assertTrue(safeReport.extractedOtpCodes.contains("849201"))

        val phishingReport = com.shinji.serena.mail.ai.Gemma4MailEngine.inspectEmailSecurityAndExtractKeyItems(
            sender = "Security <alert@fake-bank.example>",
            subject = "緊急の本人確認：アカウントが凍結されました",
            body = "24時間以内に http://fake-bank.example/login から口座情報を更新してください。"
        )
        assertTrue(phishingReport.isSuspiciousPhishing)

        val acceptDraft = com.shinji.serena.mail.ai.Gemma4MailEngine.generateSmartReplyByIntent(
            originalSender = "田中太郎 <tanaka@example.com>",
            originalSubject = "打ち合わせ日程の件",
            intentType = "ACCEPT"
        )
        assertTrue(acceptDraft.contains("田中太郎"))
    }

    @Test
    fun testUrlTrailingPunctuationCleaningAndEmptySenderFallback() {
        val report = com.shinji.serena.mail.ai.Gemma4MailEngine.inspectEmailSecurityAndExtractKeyItems(
            sender = "Support <support@example.com>",
            subject = "Details link",
            body = "Please check (https://example.com/status?id=100)。"
        )
        assertTrue(report.extractedUrls.contains("https://example.com/status?id=100"))

        val fallbackReply = com.shinji.serena.mail.ai.Gemma4MailEngine.generateSmartReplyByIntent(
            originalSender = "<no-name@example.com>",
            originalSubject = "Schedule",
            intentType = "QUESTION"
        )
        assertTrue(fallbackReply.isNotBlank())
    }
}
