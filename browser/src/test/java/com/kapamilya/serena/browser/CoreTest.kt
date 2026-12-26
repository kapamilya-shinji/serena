package com.kapamilya.serena.browser

import com.kapamilya.serena.browser.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The parts that need no phone. Robolectric is only here for Android's own JSON reader. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoreTest {
    @get:Rule val tmp = TemporaryFolder()

    // ---- Address -----------------------------------------------------------------------------------------

    private fun go(typed: String) = (Address.read(typed) as? Typed.Go)?.url
    private fun search(typed: String) = (Address.read(typed) as? Typed.Search)?.words

    @Test fun `an address is opened in the encrypted way`() {
        assertEquals("https://example.com", go("example.com"))
        assertEquals("https://www.example.co.jp/a?b=1#c", go(" www.example.co.jp/a?b=1#c "))
        assertEquals("http://example.com/", go("http://example.com/"))
        assertEquals("https://example.com:8443/x", go("example.com:8443/x"))
        assertEquals("https://日本語.jp", go("日本語.jp"))
        assertEquals("https://example.com", go("ｅｘａｍｐｌｅ．ｃｏｍ"))
        assertEquals("https://example.com", go("https:example.com"))
    }

    @Test fun `things at home are opened as they are`() {
        assertEquals("http://192.168.1.1", go("192.168.1.1"))
        assertEquals("http://localhost:8080/a", go("localhost:8080/a"))
        assertEquals("https://8.8.8.8", go("8.8.8.8"))
    }

    @Test fun `words are searched`() {
        for (w in listOf("大垣 天気", "天気", "what is 3.5", "C++", "3.5", "note: buy milk", "サイトの名前。", "me@example.com", "http://", "https://a b", "e.g."))
            assertEquals(w, w, search(w))
        assertEquals(Typed.Nothing, Address.read("  "))
    }

    @Test fun `addresses that could run code or read the phone are refused`() {
        for (a in listOf("javascript:alert(1)", "JavaScript:alert(1)", "file:///sdcard/a", "data:text/html,x", "content://a/b", "about:blank", "ｊａｖａｓｃｒｉｐｔ：alert(1)"))
            assertTrue(a, Address.read(a) is Typed.Refused)
    }

    @Test fun `the host is the real one`() {
        assertEquals("evil.example", Address.hostOf("https://google.com@evil.example/x"))
        assertEquals("evil.example", Address.hostOf("https://evil.example\\@google.com/"))
        assertEquals("example.com", Address.hostOf("HTTPS://Example.COM:443/"))
        assertEquals("", Address.hostOf("javascript:1"))
        assertFalse(Address.isLocal("10.example.com")); assertTrue(Address.isLocal("172.20.0.1")); assertFalse(Address.isLocal("172.32.0.1"))
    }

    @Test fun `the search words are encoded and go to the chosen place`() {
        assertEquals("https://duckduckgo.com/?q=a%26b+%E5%A4%A9", SearchPlace.DUCKDUCKGO.url("a&b 天", "ja"))
        assertEquals("https://ceb.wikipedia.org/w/index.php?search=Sugbo", SearchPlace.WIKIPEDIA.url("Sugbo", "ceb"))
        assertEquals("https://tl.wikipedia.org/w/index.php?search=x", SearchPlace.WIKIPEDIA.url("x", "fil"))
    }

    // ---- Names of sites ----------------------------------------------------------------------------------

    @Test fun `says who owns a site`() {
        assertEquals("example.com", SiteName.owner("login.example.com"))
        assertEquals("rakuten.co.jp", SiteName.owner("www.item.rakuten.co.jp"))
        assertEquals("bdo.com.ph", SiteName.owner("online.bdo.com.ph"))
        assertEquals("someone.github.io", SiteName.owner("someone.github.io"))
        assertEquals("192.168.1.1", SiteName.owner("192.168.1.1"))
        assertTrue(SiteName.sameOwner("a.example.com", "b.example.com"))
        assertFalse(SiteName.sameOwner("a.github.io", "b.github.io"))
    }

    @Test fun `a forged name is noticed and an honest foreign one is not`() {
        assertTrue(SiteName.looksForged("p\u0430ypal.com"))
        assertTrue(SiteName.looksForged(java.net.IDN.toASCII("p\u0430ypal.com")))
        assertTrue(SiteName.looksForged("\u0430\u0440\u0440\u04cf\u0435.com"))
        for (h in listOf("paypal.com", "日本語.jp", "総務省.jp", "münchen.de", "пример.рф", "news.yahoo.co.jp")) assertFalse(h, SiteName.looksForged(h))
        assertEquals("日本語.jp", SiteName.shown(java.net.IDN.toASCII("www.日本語.jp")))
        assertTrue(SiteName.shown(java.net.IDN.toASCII("p\u0430ypal.com")).startsWith("xn--"))
    }

    @Test fun `a borrowed name is noticed`() {
        assertEquals("google.com", SiteName.borrowsName("google.com.sign-in.example.net"))
        assertEquals("amazon.co.jp", SiteName.borrowsName("amazon.co.jp.example.top"))
        assertEquals("paypal.com", SiteName.borrowsName("www.paypal.com-login.example.net"))
        for (h in listOf("accounts.google.com", "google.com", "google.com.ph", "mail.example.com", "www.amazon.co.jp")) assertNull(h, SiteName.borrowsName(h))
    }

    // ---- Encryption first --------------------------------------------------------------------------------

    @Test fun `plain links become encrypted, and a site that insists is not asked forever`() {
        val f = HttpsFirst()
        assertEquals("https://a.example/x?y", f.better("http://a.example/x?y"))
        assertTrue(f.wasOurs("https://a.example/x?y"))
        assertNull("sent back to http by the site", f.better("http://a.example/x?y"))
        assertNull(f.better("https://b.example/"))
        assertNull(f.better("http://192.168.0.1/")); assertNull(f.better("http://c.example:8080/"))
        assertEquals("https://d.example/", f.better("http://d.example:80/"))
        f.worked("https://a.example/x")
        assertEquals("https://a.example/z", f.better("http://a.example/z"))
    }

    @Test fun `plain is used only after a yes for that site`() {
        val f = HttpsFirst()
        f.better("http://a.example/"); f.allowPlain("a.example")
        assertNull(f.better("http://a.example/2")); assertFalse(f.wasOurs("https://a.example/"))
        assertNotNull(f.better("http://b.example/"))
    }

    @Test fun `a typed name may fall back to plain, but not past a wrong certificate`() {
        val f = HttpsFirst()
        f.guess("https://old.example"); assertTrue(f.wasOurs("https://old.example/")); assertFalse(f.wasPlain("https://old.example/"))
        f.better("http://link.example/"); assertTrue(f.wasPlain("https://link.example/"))
        f.worked("https://old.example/"); assertFalse(f.wasOurs("https://old.example/"))
        assertFalse(f.wasOurs("https://other.example/"))
    }

    // ---- Adverts -----------------------------------------------------------------------------------------

    @Test fun `adverts from others are left out, a site's own things never`() {
        val b = AdBlock(sequenceOf("# comment", "doubleclick.net", "ads.example.com # theirs", ""))
        assertEquals(2, b.size)
        assertTrue(b.blocks("news.example.org", "https://stats.g.doubleclick.net/x.js"))
        assertFalse(b.blocks("news.example.org", "https://notdoubleclick.net/x.js"))
        assertFalse(b.blocks("www.example.com", "https://ads.example.com/x.js"))
        assertFalse(b.blocks("", "https://doubleclick.net/"))
        assertFalse(b.blocks("a.com", "data:x"))
    }

    @Test fun `the list that ships is sound`() {
        val lines = File("src/main/assets/adhosts.list").takeIf { it.exists() } ?: File("browser/src/main/assets/adhosts.list")
        val hosts = lines.readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
        assertTrue(hosts.size > 80)
        assertEquals(hosts.size, hosts.toSet().size)
        for (h in hosts) assertTrue(h, Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+").matches(h))
        val b = AdBlock(hosts.asSequence())
        for (h in listOf("google.com", "www.google.com", "youtube.com", "fonts.gstatic.com", "www.gstatic.com", "recaptcha.net", "hcaptcha.com", "js.stripe.com", "www.paypal.com", "facebook.com", "yahoo.co.jp", "yimg.jp", "amazon.co.jp", "cloudflare.com", "cdn.jsdelivr.net", "twitter.com", "line.me", "googlevideo.com", "maps.googleapis.com"))
            assertFalse(h, b.listed(h))
    }

    // ---- Names of files ----------------------------------------------------------------------------------

    private fun name(url: String, header: String? = null, mime: String? = null) =
        FileNames.of(url, header, mime) { mapOf("application/pdf" to "pdf", "image/jpeg" to "jpg", "text/html" to "html")[it] }

    @Test fun `gives a file its proper name`() {
        assertEquals("report.pdf", name("https://a.example/x/report.pdf?v=1"))
        assertEquals("請求書.pdf", name("https://a.example/d", "attachment; filename=\"x.pdf\"; filename*=UTF-8''%E8%AB%8B%E6%B1%82%E6%9B%B8.pdf"))
        assertEquals("請求書.pdf", name("https://a.example/d", "attachment; filename=\"" + String("請求書.pdf".toByteArray(), Charsets.ISO_8859_1) + "\""))
        assertEquals("a b.txt", name("https://a.example/d", "attachment; filename=a%20b.txt"))
        assertEquals("get.pdf", name("https://a.example/get.php?id=3", null, "application/pdf"))
        assertEquals("download", name("https://a.example/"))
        assertEquals("download.jpg", name("data:image/jpeg;base64,xx", null, "image/jpeg"))
        assertEquals("C++.pdf", name("https://a.example/C++.pdf"))
    }

    @Test fun `a site cannot hide what a file is or where it goes`() {
        assertEquals("passwd", name("https://a.example/d", "attachment; filename=\"../../etc/passwd\""))
        assertEquals("x.exe", name("https://a.example/d", "attachment; filename=\"C:\\\\temp\\\\x.exe\""))
        assertEquals("photogpj.apk", name("https://a.example/d", "attachment; filename*=UTF-8''photo%E2%80%AEgpj.apk"))
        assertEquals("hidden", name("https://a.example/d", "attachment; filename=\".hidden\""))
        val long = name("https://a.example/" + "a".repeat(300) + ".pdf")
        assertTrue(long.length <= 120 && long.endsWith(".pdf"))
        assertTrue(FileNames.canHarm("a.APK")); assertTrue(FileNames.isApp("a.apk")); assertTrue(FileNames.canHarm("a.pdf.exe")); assertFalse(FileNames.canHarm("a.pdf"))
    }

    // ---- The way back ------------------------------------------------------------------------------------

    @Test fun `going back finds the link that was opened`() {
        val r = ReturnPath()
        r.leaving("https://a.example/list", "http://b.example/1", false)
        r.leaving("https://a.example/list", "https://b.example/1", true)
        r.leaving("https://b.example/1", "https://b.example/2", false)
        assertEquals(listOf("https://b.example/2", "http://b.example/2"), r.backOn("https://b.example/1"))
        assertEquals(listOf("http://b.example/1", "https://b.example/1"), r.backOn("https://a.example/list#x"))
        assertEquals(emptyList<String>(), r.backOn("https://a.example/list"))
        r.leaving("https://a.example/list", "mailto:x@example.com", false)
        assertEquals(emptyList<String>(), r.backOn("https://a.example/list"))
    }

    // ---- The shelf ---------------------------------------------------------------------------------------

    @Test fun `bookmarks and history survive a restart`() {
        val d = tmp.newFolder(); var t = 1_800_000_000_000L
        Shelf(d, { t }).apply {
            mark("https://a.example/", "エー"); mark("https://b.example/", "ビー"); mark("https://a.example/", "エー2"); rename("https://b.example/", "びー")
            visited("https://a.example/1", "一"); t += 1000; visited("https://x.a.example/2", "二"); t += 1000; visited("https://a.example/1", "一回目より後"); visited("javascript:1", "x")
        }
        val s = Shelf(d, { t })
        assertEquals(listOf("びー", "エー2"), s.bookmarks.map { it.title })
        assertEquals(listOf("一回目より後", "二"), s.history.map { it.title })
        assertEquals(listOf("二"), s.suggest("a.example/2").map { it.title })
        s.forgetSite("www.a.example"); assertEquals(0, s.history.size)
        assertTrue(s.isMarked("https://a.example/")); s.unmark("https://a.example/")
        assertEquals(listOf("びー"), Shelf(d, { t }).bookmarks.map { it.title })
    }

    @Test fun `old history goes away by itself`() {
        val d = tmp.newFolder(); var t = 1_800_000_000_000L
        Shelf(d, { t }).visited("https://a.example/", "a")
        t += 91L * 86_400_000
        assertEquals(0, Shelf(d, { t }).history.size)
    }

    @Test fun `a broken file is set aside`() {
        val d = tmp.newFolder(); File(d, "bookmarks.json").writeText("{oops")
        val s = Shelf(d); assertEquals(0, s.bookmarks.size)
        s.mark("https://a.example/", "a")
        assertEquals(1, Shelf(d).bookmarks.size); assertTrue(File(d, "bookmarks.json.unreadable").exists())
    }

    @Test fun `tabs come back`() {
        val d = tmp.newFolder()
        Shelf(d).saveTabs(listOf(Page("https://a.example/", "a", 0), Page("https://b.example/", "b", 0)), 1)
        val (tabs, current) = Shelf(d).openTabs()
        assertEquals(listOf("a", "b"), tabs.map { it.title }); assertEquals(1, current)
        Shelf(d).forgetTabs(); assertEquals(0, Shelf(d).openTabs().first.size)
    }

    // ---- Answers of a page -------------------------------------------------------------------------------

    private fun q(json: String) = org.json.JSONObject.quote(json)

    @Test fun `reads the answer of a page`() {
        val a = PageAnswers.items(q("""{"items":[{"k":"h","v":"3","n":"題","r":0},{"k":"a","n":"リンク","r":1,"u":"https://a.example/"},{"k":"f","v":"text","n":"名","r":2,"s":["required","empty"]},{"k":"zz"}],"whole":false}"""))!!
        assertEquals(3, a.list.size); assertFalse(a.whole)
        assertEquals(3, a.list[0].level); assertEquals("https://a.example/", a.list[1].url); assertTrue("required" in a.list[2].state)
    }

    @Test fun `a lying page gets nowhere`() {
        assertNull(PageAnswers.items(null)); assertNull(PageAnswers.items("null")); assertNull(PageAnswers.items("\"x\"")); assertNull(PageAnswers.items("{}")); assertNull(PageAnswers.items(q("""{"error":"x"}""")))
        assertNull(PageAnswers.items(q("[".repeat(100_000))))
        val a = PageAnswers.items(q("""{"items":[{"k":"a","n":5,"r":"x","u":"javascript:alert(1)"},{"k":"a","n":"${"長".repeat(5000)}","u":"https:///x"},7,null]}"""))!!
        assertEquals("", a.list[0].url); assertEquals("", a.list[1].url); assertEquals(400, a.list[1].name.length)
        val r = PageAnswers.reading(q("""{"title":"t","lang":"ja\"><x","blocks":[{"k":"p","t":"a","l":[{"t":"x","u":"file:///a"},{"t":"y","u":"https://y.example/"}]},{"k":"p","t":""}]}"""))!!
        assertEquals("", r.language); assertEquals(1, r.blocks.size); assertEquals(listOf("y"), r.blocks[0].links.map { it.text })
        assertFalse(PageAnswers.landing("null").ok)
        assertEquals(99_999, PageAnswers.summary(q("""{"h":100000000,"a":-5}"""))!!.headings)
    }
}
