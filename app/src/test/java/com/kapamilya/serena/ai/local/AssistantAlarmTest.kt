package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantAlarmTest {
    private fun t(s: String) = AssistantAlarm.parse(s)
    @Test fun timers() {
        assertEquals(AssistantAlarm.Ask.Timer(300), t("5分のタイマーをセットして"))
        assertEquals(AssistantAlarm.Ask.Timer(90), t("タイマー1分30秒"))
        assertEquals(AssistantAlarm.Ask.Timer(3600), t("1時間のタイマー"))
        assertEquals(AssistantAlarm.Ask.Timer(600), t("set a timer for 10 minutes"))
        assertEquals(AssistantAlarm.Ask.Timer(300), t("timer ng 5 minuto"))
        assertEquals(AssistantAlarm.Ask.Timer(900), t("pon un temporizador de 15 minutos"))
    }
    @Test fun alarms() {
        assertEquals(AssistantAlarm.Ask.Alarm(7, 30), t("7時半に起こして"))
        assertEquals(AssistantAlarm.Ask.Alarm(19, 0), t("午後7時にアラーム"))
        assertEquals(AssistantAlarm.Ask.Alarm(6, 45), t("アラームを6:45に"))
        assertEquals(AssistantAlarm.Ask.Alarm(18, 45), t("set an alarm for 6:45 pm"))
        assertEquals(AssistantAlarm.Ask.Alarm(7, 0), t("wake me up at 7"))
        assertEquals(AssistantAlarm.Ask.Alarm(6, 0), t("alarm sa alas 6 sa buntag"))
        assertEquals(AssistantAlarm.Ask.Alarm(8, 30), t("alarma a las 8:30"))
    }
    @Test fun notAlarms() {
        assertEquals(null, t("今日のニュース"))
        assertEquals(null, t("テグレトールってなーに？"))
        assertEquals(null, t("タイマー"))
    }
}
