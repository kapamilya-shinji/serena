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
        suspend fun other(step: String): Boolean
        fun stillRunning(): Boolean
        fun log(what: String)
    }

    data class Result(val done: Int, val total: Int, val failedStep: String?)

    suspend fun run(steps: List<String>): Result {
        doer.log("request in ${steps.size} steps: ${steps.joinToString(" | ") { AssistantIntent.kind(it).name }}")
        for ((i, step) in steps.withIndex()) {
            if (!doer.stillRunning()) return Result(i, steps.size, null)
            val ok = when (AssistantIntent.kind(step)) {
                AssistantIntent.Kind.GO_HOME -> doer.goHome()
                AssistantIntent.Kind.GO_BACK -> doer.goBack()
                AssistantIntent.Kind.OPEN_APP -> doer.openApp(step)
                AssistantIntent.Kind.MARK_READ -> doer.markRead(step)
                else -> doer.other(step)
            }
            doer.log("step ${i + 1} of ${steps.size}: ${if (ok) "done" else "not done"}")
            if (!ok) return Result(i, steps.size, step)
        }
        return Result(steps.size, steps.size, null)
    }
}
