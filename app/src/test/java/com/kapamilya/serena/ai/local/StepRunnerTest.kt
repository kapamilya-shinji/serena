package com.kapamilya.serena.ai.local

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 5.15.42: the steps of a request run in order on a fake phone. This checks the order, the checks and the stop,
 * not a real screen (that is tried on the phone).
 */
class StepRunnerTest {
    private class FakePhone(val gmailInstalled: Boolean = true, val unread: Int = 3, val homeWorksOnTry: Int = 1,
                            val userSaysYesToCall: Boolean = false, val online: Boolean = true) : StepRunner.Doer {
        var front = "some.app"; var unreadLeft = unread; val did = mutableListOf<String>()
        var homeTries = 0; val spoken = mutableListOf<String>(); var dialedNumber: String? = null
        override suspend fun goHome(): Boolean { did += "home"; homeTries++; if (homeTries >= homeWorksOnTry) front = "launcher"; return front == "launcher" }
        override suspend fun tryAnotherWay(step: String, kind: AssistantIntent.Kind, attempt: Int): Boolean {
            did += "again:${kind.name}"
            if (kind == AssistantIntent.Kind.GO_HOME) { homeTries++; if (homeTries >= homeWorksOnTry) front = "launcher"; return front == "launcher" }
            return false
        }
        override suspend fun call(step: String): Boolean {
            did += "call"
            // Like the real one: asks first, and dials only on yes. The test never has a real number.
            return if (userSaysYesToCall) { dialedNumber = "test"; true } else false
        }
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
        override suspend fun other(step: String): Boolean {
            did += "other:${AssistantIntent.kind(step).name}"
            if (!online && AssistantIntent.kind(step) in setOf(AssistantIntent.Kind.WEB, AssistantIntent.Kind.DRUG, AssistantIntent.Kind.ANSWER)) { spoken += "offline"; return false }
            spoken += "answer"; return true
        }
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
        assertEquals(listOf("home", "open", "again:OPEN_APP", "again:OPEN_APP"), phone.did) // tries twice more, never marks mail read in the wrong app
        assertEquals(1, r.done)
        assertEquals("Gmail を開いて", r.failedStep)
    }

    @Test fun nothingToMarkIsNotDone() = runBlocking {
        val phone = FakePhone(unread = 0)
        val r = StepRunner(phone).run(AssistantIntent.split("open Gmail and then mark all as read"))
        assertEquals(1, r.done)
    }

    @Test fun todaysNewsIsAnswered() = runBlocking {
        val phone = FakePhone()
        val r = StepRunner(phone).run(AssistantIntent.split("今日のニュース"))
        assertEquals(StepRunner.Result(1, 1, null), r)
        assertEquals(listOf("answer"), phone.spoken)
    }

    @Test fun medicineOfflineIsNotCalledDone() = runBlocking {
        val phone = FakePhone(online = false)
        val r = StepRunner(phone).run(AssistantIntent.split("テグレトールってなーに？"))
        assertEquals(0, r.done) // says it couldn't, never "done"
        assertEquals(listOf("offline"), phone.spoken)
    }

    @Test fun callNeedsYes() = runBlocking {
        val no = FakePhone(userSaysYesToCall = false)
        val r1 = StepRunner(no).run(AssistantIntent.split("ホームに戻ってお母さんに電話して"))
        assertEquals(null, no.dialedNumber)
        assertEquals(1, r1.done)
        val yes = FakePhone(userSaysYesToCall = true)
        val r2 = StepRunner(yes).run(AssistantIntent.split("ホームに戻ってお母さんに電話して"))
        assertEquals(2, r2.done)
    }

    @Test fun searchInsideAnAppRunsAfterOpening() = runBlocking {
        val phone = FakePhone()
        val r = StepRunner(phone).run(AssistantIntent.split("Gmail を開いて Amazon のメールを検索して"))
        assertEquals("open", phone.did.first())
        assertEquals(2, r.done)
    }

    @Test fun homeIsTriedAnotherWayThenStops() = runBlocking {
        val ok = FakePhone(homeWorksOnTry = 2)
        val r1 = StepRunner(ok).run(AssistantIntent.split("ホームに戻って Gmail を開いて既読にしてくれ"))
        assertEquals(listOf("home", "again:GO_HOME", "open", "markRead"), ok.did)
        assertEquals(3, r1.done)
        val never = FakePhone(homeWorksOnTry = 99)
        val r2 = StepRunner(never).run(AssistantIntent.split("ホームに戻って Gmail を開いて既読にしてくれ"))
        assertEquals(listOf("home", "again:GO_HOME", "again:GO_HOME"), never.did) // two other ways at most, then stops
        assertEquals(0, r2.done)
    }

    @Test fun riskyStepsAreNeverRetried() {
        for (k in AssistantIntent.Kind.values()) {
            if (k in StepRunner.RETRYABLE) assert(k == AssistantIntent.Kind.GO_HOME || k == AssistantIntent.Kind.OPEN_APP)
        }
    }

    /** Through the same entry as the assistant (plan, then steps), counting how often each part is called. */
    @Test fun throughTheRealEntryEachPartRunsOnce() = runBlocking {
        val phone = FakePhone()
        val plan = AssistantIntent.plan("ホームに戻って Gmail を開いて既読にしてくれ", lastApp = null, lastTopic = null, answerOnly = false)
        assertEquals(3, plan.steps.size)
        StepRunner(phone).run(plan.steps)
        assertEquals(1, phone.did.count { it == "home" })
        assertEquals(1, phone.did.count { it == "open" })
        assertEquals(1, phone.did.count { it == "markRead" })
        val one = AssistantIntent.plan("テグレトールってなーに？", null, null, answerOnly = false)
        assertEquals(1, one.steps.size)
    }

    /** What crashed 5.15.42: a step that calls itself. The guard stops it instead of running out of stack. */
    @Test fun aStepCallingItselfIsStopped() = runBlocking {
        val guard = ReentryGuard()
        var calls = 0
        lateinit var open: suspend () -> Boolean
        open = { guard.run { calls++; open() } }
        assertEquals(false, open())
        assertEquals(2, calls)
        assertEquals(1, guard.refused)
    }

    @Test fun neverMoreThanSixSteps() = runBlocking {
        val phone = FakePhone()
        val many = (1..10).map { "ホームに戻って" }
        val r = StepRunner(phone).run(many)
        assertEquals(StepRunner.MAX_STEPS, r.total)
        assertEquals(StepRunner.MAX_STEPS, phone.did.count { it == "home" })
    }

    @Test fun aCallEndsTheChain() = runBlocking {
        val phone = FakePhone(userSaysYesToCall = true)
        val r = StepRunner(phone).run(listOf("お母さんに電話して", "Gmail を開いて"))
        assertEquals(listOf("call"), phone.did) // Gmail is not opened during the call
        assertEquals(true, r.stoppedForCall)
        assertEquals(1, r.done)
    }
}
