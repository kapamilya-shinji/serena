package com.kapamilya.serena

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsBackupTest {
    @Test fun secretsStayOut() {
        assertEquals(false, SettingsBackup.allowed("gemini_api_key"))
        assertEquals(false, SettingsBackup.allowed("firebase_token"))
        assertEquals(false, SettingsBackup.allowed("vault_password"))
        assertEquals(true, SettingsBackup.allowed("speech_rate"))
        assertEquals(true, SettingsBackup.allowed("voice_mode"))
    }
    @Test fun privateFilesAreNotListed() {
        val all = SettingsBackup.FILES + SettingsBackup.DEVICE_FILES
        listOf("serena_clipboard_prefs", "serena_crash_prefs", "serena_bug_reports", "serena_telemetry_prefs").forEach {
            assertEquals(false, it in all)
        }
    }
}
