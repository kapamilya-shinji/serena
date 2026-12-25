package com.kapamilya.serena.ai.local

/**
 * 5.15.42: runs a request's steps in order and stops at the first one that wasn't done, saying how far it got.
 * What each step does on the phone is given by [Doer], so the order, the checks and the stop can be tested with a
 * fake phone. Every step reports whether it was really done (the screen changed, the app came to the front, the
 * job finished), never just that it was tried.
 */
class StepRunner(private val doer: Doer) {
    interface Doer {
        suspend fun goHome(): Boolean
        suspend fun goBack(): Boolean
        suspend fun openApp(step: String): Boolean
        suspend fun markRead(step: String): Boolean
        /** A phone call: asks who and which number and calls only on the user's yes; true when it was placed. */
        suspend fun call(step: String): Boolean = other(step)
        /**
         * 5.15.43: one more, different try for a step that is safe to repeat (going home, opening an app): e.g. press
         * home again, or open the app from the app list. Never used for steps that could send, buy or delete.
         */
        suspend fun tryAnotherWay(step: String, kind: AssistantIntent.Kind, attempt: Int): Boolean = false
        suspend fun other(step: String): Boolean
        fun stillRunning(): Boolean
        fun log(what: String)
    }

    companion object {
        /** Steps that change nothing outside the phone's screen, so a second try can't send, buy or delete twice. */
        val RETRYABLE = setOf(AssistantIntent.Kind.GO_HOME, AssistantIntent.Kind.OPEN_APP)
        const val MAX_OTHER_WAYS = 2
    }

    data class Result(val done: Int, val total: Int, val failedStep: String?)

    suspend fun run(steps: List<String>): Result {
        doer.log("request in ${steps.size} steps: ${steps.joinToString(" | ") { AssistantIntent.kind(it).name }}")
        for ((i, step) in steps.withIndex()) {
            if (!doer.stillRunning()) return Result(i, steps.size, null)
            val kind = AssistantIntent.kind(step)
            var ok = when (kind) {
                AssistantIntent.Kind.GO_HOME -> doer.goHome()
                AssistantIntent.Kind.GO_BACK -> doer.goBack()
                AssistantIntent.Kind.OPEN_APP -> doer.openApp(step)
                AssistantIntent.Kind.MARK_READ -> doer.markRead(step)
                AssistantIntent.Kind.CALL -> doer.call(step)
                else -> doer.other(step)
            }
            if (!ok && kind in RETRYABLE) {
                for (attempt in 1..MAX_OTHER_WAYS) {
                    if (!doer.stillRunning()) break
                    doer.log("step ${i + 1}: trying another way ($attempt)")
                    ok = doer.tryAnotherWay(step, kind, attempt)
                    if (ok) break
                }
            }
            doer.log("step ${i + 1} of ${steps.size}: ${if (ok) "done" else "not done"}")
            if (!ok) return Result(i, steps.size, step)
        }
        return Result(steps.size, steps.size, null)
    }
}
