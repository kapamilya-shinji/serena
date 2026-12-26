package com.kapamilya.serena.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserFocusSyncTest {
    private val b = BrowserFocusSync.BROWSER_PACKAGE

    @Test fun followsOnceRightAfterHisAction() {
        assertTrue(BrowserFocusSync.shouldFollow(b, true, 1000L, 1300L, 0L))
        // The same action never moves it a second time.
        assertFalse(BrowserFocusSync.shouldFollow(b, true, 1000L, 1400L, 1000L))
    }

    @Test fun neverWithoutHisAction() {
        assertFalse(BrowserFocusSync.shouldFollow(b, true, 0L, 5000L, 0L))
        assertFalse(BrowserFocusSync.shouldFollow(b, true, 1000L, 1000L + BrowserFocusSync.WINDOW_MS + 1, 0L))
    }

    @Test fun onlySerenaBrowserAndOnlyInputFocus() {
        assertFalse(BrowserFocusSync.shouldFollow("com.google.android.youtube", true, 1000L, 1200L, 0L))
        assertFalse(BrowserFocusSync.shouldFollow(null, true, 1000L, 1200L, 0L))
        assertFalse(BrowserFocusSync.shouldFollow(b, false, 1000L, 1200L, 0L))
    }

    @Test fun aBurstOfPageEventsCannotMakeItRun() {
        // The page sends 20 focus events after one flick: only the first is followed.
        var synced = 0L; var follows = 0
        for (i in 0 until 20) {
            if (BrowserFocusSync.shouldFollow(b, true, 1000L, 1050L + i * 50L, synced)) { follows++; synced = 1000L }
        }
        assertTrue(follows == 1)
    }

    @Test fun aNewActionMayFollowAgain() {
        assertTrue(BrowserFocusSync.shouldFollow(b, true, 3000L, 3100L, 1000L))
    }
}
