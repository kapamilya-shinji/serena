package com.kapamilya.serena.speech

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KokoroEnglishTest {

    // A few lines in the form of Kokoro's lexicon-us-en.txt.
    private val lexicon = KokoroEnglish.Lexicon(
        ByteBuffer.wrap(
            """
            open ˈ O p ᵊ n
            settings s ˈ ɛ ɾ ɪ ŋ z
            menu m ˈ ɛ n j ˌ u
            notification n ˌ O ɾ ə f ə k ˈ A ʃ ə n
            message m ˈ ɛ s ɪ ʤ
            chat ʧ ˈ æ t
            mute m j ˈ u t
            finish f ˈ ɪ n ə ʃ
            tap t ˈ æ p
            you j u
            have h æ v
            the ð i
            folder f ˈ O l d ə ɹ
            and æ n d
            a A
            b b ˈ i
            c s ˈ i
            m ˈ ɛ m
            g ʤ ˈ i
            k k ˈ A
            x ˈ ɛ k s
            two t ˈ u
            three θ ɹ ˈ i
            five f ˈ I v
            twelve t w ˈ ɛ l v
            twenty t w ˈ ɛ n t i
            hundred h ˈ ʌ n d ɹ ə d
            thousand θ ˈ W z ᵊ n d
            point p ˈ Y n t
            percent p ə ɹ s ˈ ɛ n t
            """.trimIndent().toByteArray(Charsets.UTF_8)
        )
    )

    private fun spoken(text: String): String {
        val parts = KokoroEnglish.plan(text, lexicon)
        assertTrue("$text needs another voice", parts.all { it.byKokoro })
        return parts.flatMap { it.phonemes!! }.joinToString(" ")
    }

    @Test
    fun textKokoroKnowsStaysAsItIs() {
        for (text in listOf("Open settings", "Open the folder, tap menu.", "“ ”", "")) {
            assertEquals(listOf(KokoroEnglish.Part(text, true)), KokoroEnglish.plan(text, lexicon))
            assertNull(KokoroEnglish.phonemesWithSpelling(text, lexicon))
        }
    }

    @Test
    fun namesAndInflectedWordsAreSpoken() {
        assertEquals("kˌɑpəmˈiljə mˈɛnjˌu", spoken("Kapamilya menu"))
        assertEquals("ʤˈimˌAl", spoken("Gmail"))
        assertEquals("nˌOɾəfəkˈAʃənz", spoken("Notifications"))
        assertEquals("mˈɛsɪʤᵻz", spoken("messages"))
        assertEquals("ʧˈæts", spoken("chats"))
        assertEquals("fˈɪnəʃt", spoken("finished"))
        assertEquals("mjˈuɾᵻd", spoken("muted"))
        assertEquals("tˈæpɪŋ", spoken("tapping"))
        assertEquals("ˈOpᵊn ðə fˈOldəɹz", spoken("Open the folders"))
        assertEquals("ˈOpᵊn sˈɛɾɪŋz.", spoken("\"Open settings\"."))
    }

    @Test
    fun numbersAndAbbreviationsAreSpoken() {
        assertEquals("ju hæv twˈɛlv mˈɛsɪʤᵻz", spoken("You have 12 messages"))
        assertEquals("twˈɛnti fˈIv pəɹsˈɛnt", spoken("25%"))
        assertEquals("θɹˈi pˈYnt fˈIv ʤˌibˈi", spoken("3.5 GB"))
        assertEquals("tˈu θˈWzᵊnd θɹˈi hˈʌndɹəd", spoken("2,300"))
        assertEquals("fˈIv ʤˈi", spoken("5G"))
    }

    @Test
    fun aSentenceWithAnUnknownWordGoesToTheOtherVoiceInItsPlace() {
        val parts = KokoroEnglish.plan("Open settings. Kubernetes menu. You have 2 messages. Tap!", lexicon)
        assertEquals(listOf(true, false, true), parts.map { it.byKokoro })
        assertEquals(listOf("Open settings.", "Kubernetes menu.", "You have 2 messages. Tap!"), parts.map { it.text })
    }

    @Test
    fun nothingIsLost() {
        for (text in listOf(
            "Call 090-1234-5678", "Total $25.00", "user@example.com", "Open → menu", "5 × 3", "Zxqy! Open menu. Zxqy? Tap 3 chats."
        )) {
            val parts = KokoroEnglish.plan(text, lexicon)
            assertTrue(text, parts.any { !it.byKokoro })
            assertEquals(text, parts.joinToString(" ") { it.text })
        }
    }

    @Test
    fun withoutAnotherVoiceUnknownWordsAreSpelled() {
        assertEquals(listOf("ˈOpᵊn ˈɛks bˈi sˈi"), KokoroEnglish.phonemesWithSpelling("Open xbc", lexicon))
    }

    @Test
    fun piecesStayBelowSherpasLimit() {
        val long = "You have 2 messages and ".repeat(60) + "GB".repeat(200)
        val pieces = KokoroEnglish.phonemesWithSpelling(long, lexicon)!!
        assertTrue(pieces.all { it.length <= KokoroJapanese.HARD_LIMIT + 2 })
        assertFalse(pieces.any { it.isBlank() })
    }

    @Test
    fun joinedNamesAreCutIntoWords() {
        assertEquals("Colombian Cupid", KokoroEnglish.splitJoined("ColombianCupid"))
        assertEquals("Discord", KokoroEnglish.splitJoined("Discord"))
        assertEquals("DISCORD", KokoroEnglish.splitJoined("DISCORD"))
        assertEquals("Open Settings", KokoroEnglish.splitJoined("OpenSettings"))
        assertEquals("Dating.com", KokoroEnglish.splitJoined("Dating.com"))
    }

    @Test
    fun englishInJapaneseIsSaidAsWords() {
        // "OpenSettings" must come out as the two words, not letter by letter.
        val ph = KokoroEnglish.wordsInJapanese("OpenSettings", lexicon)!!.joinToString(" ")
        assertTrue(ph, ph.contains("ˈOpᵊn") && ph.contains("sˈɛɾɪŋz"))
        val caps = KokoroEnglish.wordsInJapanese("MENU", lexicon)!!.joinToString(" ")
        assertTrue(caps, caps.contains("mˈɛnjˌu"))
    }
}
