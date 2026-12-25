package com.kapamilya.serena.ai.local

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 5.15.42: the steps of a request run in order on a fake phone. This checks the order, the checks and the stop,
 * not a real screen (that is tried on the phone).
 */
class StepRunnerTest {
    private class FakePhone(val gmailInstalled: Boolean = true, val unread: Int = 3) : StepRunner.Doer {
        var front = "some.app"; var unreadLeft = unread; val did = mutableListOf<String>()
        override suspend fun goHome(): Boolean { front = "launcher"; did += "home"; return front == "launcher" }
        override suspend fun goBack(): Boolean { val before = front; front = "previous"; did += "back"; return front != before }
        override suspend fun openApp(step: String): Boolean {
            did += "open"
            if (AssistantIntent.openTarget(step).equals("Gmail", true) && gmailInstalled) { front = "gmail"; return true }
            return false
        }
        override suspend fun markRead(step: String): Boolean {
            did += "markRead"
            if (front != "gmail" || unreadLeft == 0) return false
            unreadLeft = 0; return true
        }
        override suspend fun other(step: String): Boolean { did += "other"; return true }
        override fun stillRunning() = true
        override fun log(what: String) {}
    }

    @Test fun shinjisRequestRunsInOrder() = runBlocking {
        val phone = FakePhone()
        val r = StepRunner(phone).run(AssistantIntent.split("ホームに戻って Gmail を開いて既読にしてくれ"))
        assertEquals(listOf("home", "open", "markRead"), phone.did)
        assertEquals(StepRunner.Result(3, 3, null), r)
        assertEquals(0, phone.unreadLeft)
    }

    @Test fun stopsWhereItCouldNot() = runBlocking {
        val phone = FakePhone(gmailInstalled = false)
        val r = StepRunner(phone).run(AssistantIntent.split("ホームに戻って Gmail を開いて既読にしてくれ"))
        assertEquals(listOf("home", "open"), phone.did) // never marks mail read in the wrong app
        assertEquals(1, r.done)
        assertEquals("Gmail を開いて", r.failedStep)
    }

    @Test fun nothingToMarkIsNotDone() = runBlocking {
        val phone = FakePhone(unread = 0)
        val r = StepRunner(phone).run(AssistantIntent.split("open Gmail and then mark all as read"))
        assertEquals(1, r.done)
    }
}
