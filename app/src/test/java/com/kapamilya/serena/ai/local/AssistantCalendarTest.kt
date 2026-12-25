package com.kapamilya.serena.ai.local

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantCalendarTest {
    @Test fun days() {
        assertEquals(0, AssistantCalendar.parse("今日の予定は？"))
        assertEquals(1, AssistantCalendar.parse("明日の予定を教えて"))
        assertEquals(0, AssistantCalendar.parse("what's on my calendar today"))
        assertEquals(1, AssistantCalendar.parse("ano ang iskedyul ko bukas"))
        assertEquals(1, AssistantCalendar.parse("¿qué tengo mañana?"))
    }
    @Test fun notCalendar() {
        assertEquals(null, AssistantCalendar.parse("今日のニュース"))
        assertEquals(null, AssistantCalendar.parse("明日の予定に会議を入れて")) // adding isn't done here
        assertEquals(null, AssistantCalendar.parse("テグレトールってなーに？"))
    }
}
