package com.kapamilya.serena.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Japanese for Kokoro. The word lines are what Open JTalk (with the dictionary in assets/jtalk/dic)
 * writes for each sentence; the expected phonemes follow misaki, which Kokoro's Japanese was trained on.
 */
class KokoroJapaneseTest {

    /** Every symbol in tokens.txt of kokoro-multi-lang-v1_0. sherpa-onnx silently drops anything else. */
    private val tokens = (";:,.!?—…\"()“” \u0303ʣʥʦʨᵝꭧAIOQSTWYᵊabcdefhijklmnopqrstuvwxyzɑɐɒæβɔɕçɖðʤəɚɛɜɟɡɥɨɪʝɯɰŋɳɲɴøɸθœɹɾɻʁɽʂʃʈʧʊʋʌɣɤχʎʒʔˈˌːʰʲ↓→↗↘ᵻ").toSet()

    private fun chunks(vararg lines: String) = KokoroJapanese.phonemeChunks(lines.toList(), first = true)

    @Test
    fun numbersCountersAndEndings() {
        assertEquals(
            listOf("ʦɨːʨi ɡa saɴ keɴ aɾʲimaɕita."),
            chunks(
                "通知,名詞,サ変接続,*,*,*,*,通知,ツウチ,ツーチ,0/3,C2,-1",
                "が,助詞,格助詞,一般,*,*,*,が,ガ,ガ,0/1,名詞%F1,1",
                "三,名詞,数,*,*,*,*,三,サン,サン,2/2,C3,0",
                "件,名詞,接尾,助数詞,*,*,*,件,ケン,ゲン,1/2,C3,1",
                "あり,動詞,自立,*,*,五段・ラ行,連用形,ある,アリ,アリ,1/2,*,0",
                "まし,助動詞,*,*,*,特殊・マス,連用形,ます,マシ,マシ’,1/2,動詞%F4@1,1",
                "た,助動詞,*,*,*,特殊・タ,基本形,た,タ,タ,0/1,動詞%F2@1,1",
                "。,記号,句点,*,*,*,*,。,、,、,0/0,*,0"
            )
        )
    }

    @Test
    fun longVowelsAndGlottalStop() {
        assertEquals(
            listOf("seʔteː, botaɴ"),
            chunks(
                "設定,名詞,サ変接続,*,*,*,*,設定,セッテイ,セッテイ,0/4,C2,-1",
                "、,記号,読点,*,*,*,*,、,、,、,0/0,*,0",
                "ボタン,名詞,一般,*,*,*,*,ボタン,ボタン,ボタン,0/3,C2,0"
            )
        )
        assertEquals("ʨokoɾeːto", KokoroJapanese.kanaToIpa("チョコレート"))
        assertEquals("ɸaiɾɯ", KokoroJapanese.kanaToIpa("ファイル"))
        assertEquals("sampo", KokoroJapanese.kanaToIpa("サンポ"))
        assertEquals("teŋkʲi", KokoroJapanese.kanaToIpa("テンキ"))
        assertEquals("ɡᵝa", KokoroJapanese.kanaToIpa("グァ"))
        assertEquals("si", KokoroJapanese.kanaToIpa("スィ"))
    }

    @Test
    fun onlyMarksGiveNothingToSay() {
        assertTrue(chunks("。,記号,句点,*,*,*,*,。,、,、,0/0,*,-1").isEmpty())
        assertTrue(KokoroJapanese.sentences(KokoroJapanese.normalize("😀")).isEmpty())
        assertTrue(chunks("broken line").isEmpty())
    }

    @Test
    fun normalizesTimesDatesUnits() {
        assertEquals("15時30分に集合、9時開始", KokoroJapanese.normalize("15:30に集合、9:00開始"))
        assertEquals("2026年12月24日、マイナス5度、10から20度", KokoroJapanese.normalize("2026/12/24、-5℃、10～20度"))
        assertEquals("300メガバイト", KokoroJapanese.normalize("300MB"))
        assertEquals("ファイブジー接続", KokoroJapanese.normalize("5G接続"))
        assertEquals("090-1234-5678", KokoroJapanese.normalize("090-1234-5678"))
        assertEquals("一行目。二行目", KokoroJapanese.normalize("一行目\n二行目"))
    }

    @Test
    fun cutsSentences() {
        assertEquals(listOf("こんにちは。", "元気？", "はい"), KokoroJapanese.sentences("こんにちは。元気？はい"))
        val long = "あ".repeat(1000)
        assertTrue(KokoroJapanese.sentences(long).all { it.length <= 100 })
        assertEquals(long, KokoroJapanese.sentences(long).joinToString(""))
    }

    /** sherpa-onnx closes the app at 510 phonemes, so no piece may come near that, whatever the text is. */
    @Test
    fun piecesStayShortAndUseOnlyKnownSymbols() {
        val word = "東京,名詞,固有名詞,地域,一般,*,*,東京,トウキョウ,トーキョー,0/4,C3,"
        val oneLongWord = "あ,感動詞,*,*,*,*,*,あ,ア,${"ア".repeat(700)},1/700,*,0"
        for (lines in listOf(List(400) { word + "1" }, List(400) { word + "0" }, listOf(oneLongWord))) {
            val out = KokoroJapanese.phonemeChunks(lines, first = true)
            assertTrue(out.isNotEmpty())
            assertTrue(out.all { it.length <= KokoroJapanese.HARD_LIMIT })
        }
        var c = 'ァ'
        val used = HashSet<Char>()
        while (c <= 'ヺ') {
            used.addAll(KokoroJapanese.kanaToIpa(c.toString()).toList())
            for (small in "ァィゥェォャュョヮン") used.addAll(KokoroJapanese.kanaToIpa("$c$small").toList())
            c++
        }
        assertEquals(emptySet<Char>(), used - tokens)
    }

    @Test
    fun codepointsMatchTheText() {
        val cps = KokoroJapanese.codepoints(listOf("ɕi", "a."))
        assertEquals(listOf(0x255, 0x69), cps[0].toList())
        assertEquals(2, cps[1].size)
    }

    @Test
    fun frequentWordsAreWrittenSoTheyAreReadRight() {
        for ((text, wanted) in listOf(
            "午後から雨が降りそうです" to "午後から雨がふりそうです", "今にも降りそう" to "今にもふりそう",
            "次の駅で降りそうです" to "次の駅で降りそうです", "バスを降りました" to "バスを降りました",
            "今何時ですか" to "今ナンジですか", "何時代" to "何時代", "今日中に返信" to "きょうじゅうに返信",
            "今日も一日元気に" to "今日もイチニチ元気に", "1月1日と十二月一日" to "1月1日と十二月一日", "一日中" to "一日中",
            "他のアプリ" to "ほかのアプリ", "その他の設定" to "その他の設定", "他人の家" to "他人の家",
            "晴れ一時雨" to "晴れ一時、雨", "日本銀行と日本人" to "日本銀行とにほん人", "読み込み中" to "読み込み中",
            "ドアが開いた" to "ドアがあいた", "メニューが開いた" to "メニューが開いた", "録音を録る" to "録音をとる",
            "辛いカレーと辛い経験" to "からいカレーと辛い経験"
        )) assertEquals(wanted, KokoroJapanese.normalize(text))
    }

    @Test
    fun signsAreNotSkipped() {
        assertEquals("25.50ドルと1,000ペソと500円", KokoroJapanese.normalize("$25.50と₱1,000と¥500"))
        assertEquals("ハッシュタグ、セレナ", KokoroJapanese.normalize("#セレナ"))
        assertEquals("ホーム 右矢印 設定", KokoroJapanese.normalize("ホーム→設定"))
        assertEquals("まる か ばつ か、3×4", KokoroJapanese.normalize("○か×か、3×4"))
        assertEquals("2026年", KokoroJapanese.normalize("二〇二六年"))
        assertEquals("高橋さん、山崎さん", KokoroJapanese.normalize("髙橋さん、山﨑さん"))
    }

    @Test
    fun emojiAndRareKanjiGoToTheOtherVoiceInTheirPlace() {
        fun plan(text: String) = KokoroJapanese.plan(text).map { (if (it.byKokoro) "K:" else "G:") + it.text }
        assertEquals(listOf("K:ありがとう。"), plan("ありがとう。"))
        assertEquals(listOf("K:髙橋さんと𠮷野家"), plan("髙橋さんと𠮷野家"))
        assertEquals(listOf("G:👍🏽"), plan("👍🏽"))
        assertEquals(listOf("K:了解です", "G:😀", "K:。では明日！", "G:🎉🎉", "K:楽しみ"), plan("了解です😀。では明日！🎉🎉楽しみ"))
        assertEquals(listOf("K:家族", "G:👨‍👩‍👧", "K:と", "G:❤️"), plan("家族👨‍👩‍👧と❤️"))
        assertEquals(listOf("K:こんにちは。", "G:草彅さんです。", "K:では。"), plan("こんにちは。草彅さんです。では。"))
    }
}
