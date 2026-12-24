package com.kapamilya.serena.launcher

import com.kapamilya.serena.launcher.core.AppEntry
import com.kapamilya.serena.launcher.core.AppListCache
import com.kapamilya.serena.launcher.core.AppSearch
import com.kapamilya.serena.launcher.core.CrashPolicy
import com.kapamilya.serena.launcher.core.FavoriteKeys
import com.kapamilya.serena.launcher.core.LabelText
import com.kapamilya.serena.launcher.core.NotificationTally
import com.kapamilya.serena.launcher.core.Sections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private fun app(label: String, pkg: String = "p." + label.hashCode()) = AppEntry("$pkg/$pkg.Main", 0, label)

    @Test fun kanaWidthCaseAndAccentsDoNotMatter() {
        assertEquals(LabelText.normalize("ガレージ"), LabelText.normalize("がれーじ"))
        assertEquals(LabelText.normalize("ｶﾞﾚｰｼﾞ"), LabelText.normalize("ガレージ"))
        assertEquals("niño".let(LabelText::normalize), "nino")
        assertEquals(LabelText.normalize("Ｇmail "), "gmail")
        assertNull(LabelText.firstLetter("★+"))
    }

    @Test fun sectionsForEveryKindOfName() {
        assertEquals(Sections.Id.Kana('か'), Sections.idFor("ガレージバンド"))
        assertEquals(Sections.Id.Kana('ま'), Sections.idFor("+メッセージ"))
        assertEquals(Sections.Id.Kana('あ'), Sections.idFor("ヴィオラ"))
        assertEquals(Sections.Id.Kana('た'), Sections.idFor("っち"))
        assertEquals(Sections.Id.Kana('や'), Sections.idFor("ょう"))
        assertEquals(Sections.Id.Latin('Y'), Sections.idFor("YouTube"))
        assertEquals(Sections.Id.Latin('N'), Sections.idFor("Ñandú"))
        assertEquals(Sections.Id.Digits, Sections.idFor("7-Eleven"))
        assertEquals(Sections.Id.Kanji, Sections.idFor("設定"))
        assertEquals(Sections.Id.Other, Sections.idFor("★"))
        assertEquals(Sections.Id.Other, Sections.idFor(""))
        assertEquals(Sections.Id.Other, Sections.idFor("한국어"))
        assertEquals(Sections.Id.Kanji, Sections.idFor("𠮷野家"))
    }

    @Test fun orderIsTheSameWhateverTheInputOrder() {
        val names = listOf("設定", "カメラ", "Gmail", "電話", "ガレージ", "Chrome", "1Password", "YouTube", "アラーム", "★")
        val expected = listOf("アラーム", "カメラ", "ガレージ", "設定", "電話", "Chrome", "Gmail", "YouTube", "1Password", "★")
        repeat(20) {
            val got = Sections.build(names.shuffled().map { app(it) }, kanaFirst = true).flatMap { it.apps }.map { it.label }
            assertEquals(expected, got)
        }
        val english = Sections.build(names.map { app(it) }, kanaFirst = false).flatMap { it.apps }.map { it.label }
        assertEquals("Chrome", english.first())
        assertEquals(names.size, english.size)
    }

    @Test fun sameNameTwiceKeepsBoth() {
        val two = listOf(app("Mail", "a.b"), app("Mail", "a.a"))
        assertEquals(listOf("a.a", "a.b"), Sections.build(two, true).single().apps.map { it.packageName })
    }

    @Test fun searchPutsTheBestMatchFirst() {
        val apps = listOf(
            app("Google Chrome", "com.android.chrome"), app("Gmail"), app("カメラ"), app("Kapamilya Serena Mail"),
            app("設定", "com.android.settings"), app("Mail")
        )
        assertEquals("Mail", AppSearch.search(apps, "mail").first().label)
        assertEquals(listOf("Mail", "Kapamilya Serena Mail", "Gmail"), AppSearch.search(apps, "mail").map { it.label })
        assertEquals(listOf("カメラ"), AppSearch.search(apps, "かめ").map { it.label })
        assertEquals(listOf("Google Chrome"), AppSearch.search(apps, "CHROME").map { it.label })
        assertEquals(listOf("設定"), AppSearch.search(apps, "settings").map { it.label })
        assertEquals(apps, AppSearch.search(apps, "  "))
        assertTrue(AppSearch.search(apps, "zzz").isEmpty())
    }

    @Test fun favoritesMoveAmongVisibleOnes() {
        val keys = listOf("a", "gone", "b", "c")
        val seen = setOf("a", "b", "c")
        assertEquals(listOf("b", "a", "gone", "c"), FavoriteKeys.moveUp(keys, "b", seen))
        assertEquals(listOf("gone", "b", "a", "c"), FavoriteKeys.moveDown(keys, "a", seen))
        assertEquals(keys, FavoriteKeys.moveUp(keys, "a", seen))
        assertEquals(keys, FavoriteKeys.moveDown(keys, "c", seen))
        assertEquals(listOf("c", "a", "gone", "b"), FavoriteKeys.moveToTop(keys, "c"))
        assertEquals(keys, FavoriteKeys.moveUp(keys, "unknown", seen))
        assertEquals(keys, FavoriteKeys.decode(FavoriteKeys.encode(keys)))
        assertTrue(FavoriteKeys.decode(null).isEmpty())
        assertEquals(keys, FavoriteKeys.add(keys, "a"))
    }

    @Test fun savedListSurvivesDamage() {
        val apps = listOf(app("カメラ"), AppEntry("w.x/w.x.Y", 10, "Work\tmail\n2", false))
        val text = AppListCache.encode(apps)
        val back = AppListCache.decode(text)
        assertEquals(apps[0], back[0])
        assertEquals("Work mail 2", back[1].label)
        assertEquals(1, AppListCache.decode(text + "broken line\n\t\t\t\nx/y\tnot a number\t1\tz\n").size - 1)
        assertTrue(AppListCache.decode("").isEmpty())
        assertTrue(AppListCache.decode("something else\nx").isEmpty())
        AppListCache.decode(text.dropLast(5)) // a file cut in the middle must not throw
    }

    @Test fun crashesMakeItSimplerThenGiveBack() {
        val now = 1_000_000_000L
        assertEquals(CrashPolicy.Mode.NORMAL, CrashPolicy.mode(listOf(now - 1), now))
        assertEquals(CrashPolicy.Mode.SAFE, CrashPolicy.mode(listOf(now - 9, now - 1), now))
        assertEquals(CrashPolicy.Mode.GIVE_BACK, CrashPolicy.mode(listOf(now - 9, now - 8, now - 7, now - 1), now))
        val old = now - CrashPolicy.WINDOW_MS - 1
        assertEquals(CrashPolicy.Mode.NORMAL, CrashPolicy.mode(listOf(old, old, old, old, now), now))
        assertEquals(CrashPolicy.Mode.NORMAL, CrashPolicy.mode(listOf(now + 5000, now + 6000), now)) // clock set back
        assertEquals(listOf(1L, 2L), CrashPolicy.decode("1, x,2,"))
    }

    @Test fun notificationsAreCountedOncePerNotification() {
        fun n(pkg: String, summary: Boolean = false, group: String? = null, ongoing: Boolean = false) =
            NotificationTally.Item(pkg, summary, group, ongoing)
        val counts = NotificationTally.count(
            listOf(
                n("mail", summary = true, group = "g1"), n("mail", group = "g1"), n("mail", group = "g1"),
                n("chat", summary = true, group = "g2"), n("music", ongoing = true), n("me")
            ), "me"
        )
        assertEquals(mapOf("mail" to 2, "chat" to 1), counts)
    }
}
