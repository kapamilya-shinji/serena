package com.kapamilya.serena.guide.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Reads the real string files: nothing missing in any language, and nothing that promises safety. */
class PhraseFilesTest {
    private val res = listOf(File("src/main/res"), File("guide-core/src/main/res")).first { it.isDirectory }
    private val folders = listOf("values", "values-en", "values-ja", "values-tl", "values-b+ceb", "values-es")

    private fun read(folder: String): Map<String, String> {
        val d = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings.xml")).documentElement
        val m = LinkedHashMap<String, String>()
        for (tag in listOf("string", "item")) { val l = d.getElementsByTagName(tag); for (i in 0 until l.length) {
            val e = l.item(i) as org.w3c.dom.Element
            m[if (tag == "string") e.getAttribute("name") else (e.parentNode as org.w3c.dom.Element).getAttribute("name") + "#" + i] = e.textContent } }
        return m
    }

    @Test fun allLanguagesAreComplete() {
        val want = read("values")
        for (f in folders) {
            val got = read(f)
            assertEquals(f, want.keys, got.keys)
            for ((k, v) in got) {
                assertTrue("$f $k is empty", v.isNotBlank())
                assertEquals("$f $k", Regex("%\\d\\$[ds]").findAll(want[k]!!).map { it.value }.toSortedSet(), Regex("%\\d\\$[ds]").findAll(v).map { it.value }.toSortedSet())
            }
        }
        for (t in Thing.values()) assertTrue(t.name, want.containsKey("guide_thing_" + t.name.lowercase()))
        assertEquals(Direction.values().size, want.keys.count { it.startsWith("guide_directions#") })
        assertEquals(Nearness.values().size, want.keys.count { it.startsWith("guide_nearness#") })
        assertEquals(ReadingLevel.values().size, want.keys.count { it.startsWith("guide_levels#") })
        assertEquals(Side.values().size, want.keys.count { it.startsWith("guide_sides#") })
    }

    @Test fun neverPromisesAFreeWay() {
        val banned = mapOf(
            "values" to listOf("safe to", "is safe", "clear", "you can go", "you can cross", "nothing there.", "go ahead", "o'clock"),
            "values-ja" to listOf("安全です", "進めます", "進んで", "渡れ", "渡って", "何もありません", "時の方向", "青信号", "赤信号"),
            "values-tl" to listOf("ligtas", "puwede kang", "maaari kang", "malinaw ang daan", "tumawid"),
            "values-b+ceb" to listOf("luwas", "pwede ka", "mahimo kang", "tabok", "hawan ang"),
            "values-es" to listOf("seguro", "puedes", "despejado", "cruzar", "vía libre")
        )
        for ((f, words) in banned) for ((k, v) in read(f)) for (w in words)
            assertFalse("$f $k says \"$w\": $v", v.lowercase().contains(w.lowercase()) && !(k == "guide_safety_note"))
    }

    /** Words that exist in only one of the two languages must not turn up in the other one's file. */
    @Test fun tagalogAndCebuanoAreNotMixed() {
        fun words(f: String) = read(f).values.flatMap { it.lowercase().split(Regex("[^a-zñ]+")) }.toSet()
        val ceb = words("values-b+ceb"); val tl = words("values-tl")
        for (w in listOf("hindi", "nasa", "mga", "ito", "nang", "kapag", "wala", "ngayon", "may", "sasakyan", "kaliwa", "kanan", "likod", "malapit"))
            if (w !in setOf("mga", "wala")) assertFalse("Tagalog \"$w\" in the Cebuano file", w in ceb)
        for (w in listOf("dili", "nga", "kini", "karon", "adunay", "walay", "aron", "og", "ug", "kon", "tuo", "luyo", "atubangan", "duol"))
            assertFalse("Cebuano \"$w\" in the Tagalog file", w in tl)
    }

    @Test fun modelClassesAreAllNamed() {
        assertEquals(86, Thing.DETECTOR.size); assertEquals(133, Thing.SCENE.size)
        assertEquals(Thing.STAIRS, Thing.DETECTOR[80]); assertEquals(Thing.LADDER, Thing.DETECTOR[85]); assertEquals(Thing.TOOTHBRUSH, Thing.DETECTOR[79])
        assertEquals(Thing.REFRIGERATOR, Thing.DETECTOR[72]); assertEquals(Thing.CHAIR, Thing.DETECTOR[56]); assertEquals(Thing.STAIRS, Thing.SCENE[106])
    }
}
