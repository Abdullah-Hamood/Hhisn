package om.hisn.core.text

import java.io.File
import kotlin.test.*

class TokenizerTest {
    private fun tok(vararg pieces: Pair<String, Float>): UnigramTokenizer {
        val all = listOf("<s>" to 0f, "<pad>" to 0f, "</s>" to 0f, "<unk>" to 0f) + pieces.toList()
        return UnigramTokenizer(all, 0, 1, 2, 3)
    }

    @Test fun viterbiPicksBestSplit() {
        // ▁hello كقطعة وحدة أفضل من ▁he + llo
        val t = tok("▁" to -2f, "▁he" to -3f, "llo" to -3f, "▁hello" to -4f, "h" to -5f, "e" to -5f, "l" to -5f, "o" to -5f)
        assertContentEquals(intArrayOf(0, 7, 2), t.encode("hello"))
        // بدون ▁hello: ▁he + llo
        val t2 = tok("▁" to -2f, "▁he" to -3f, "llo" to -3f, "h" to -5f, "e" to -5f, "l" to -5f, "o" to -5f)
        assertContentEquals(intArrayOf(0, 5, 6, 2), t2.encode("hello"))
    }

    @Test fun unknownCharsFuse() {
        val t = tok("▁" to -2f, "▁a" to -1f, "a" to -2f)
        // ▁a ثم حرفين مجهولين (ينضمون لمجهول واحد)
        assertContentEquals(intArrayOf(0, 5, 3, 2), t.encode("a€€"))
        assertContentEquals(intArrayOf(0, 2), t.encode("   "))
    }

    @Test fun truncatesKeepingEos() {
        val t = tok("▁" to -2f, "▁a" to -1f)
        val ids = t.encode((1..50).joinToString(" ") { "a" }, maxTokens = 10)
        assertEquals(10, ids.size)
        assertEquals(0, ids.first()); assertEquals(2, ids.last())
    }

    @Test fun parsesVocabFile() {
        val t = UnigramTokenizer.parse("#hisn-vocab bos=0 pad=1 eos=2 unk=3\n<s>\t0\n<pad>\t0\n</s>\t0\n<unk>\t0\n▁سلام\t-3.5\n▁\t-2\n")
        assertEquals(6, t.vocabSize)
        assertContentEquals(intArrayOf(0, 4, 2), t.encode("سلام"))
    }

    /**
     * مقارنة مع SentencePiece الأصلي: النموذج الصغير والنتائج المتوقعة طلّعها
     * tools/textmodel/make_tokenizer_fixture.py (نموذج Unigram تدرّب على نص عربي وإنجليزي عادي).
     */
    @Test fun matchesSentencePieceReference() {
        val dir = listOf("src/test/resources/spm", "core/src/test/resources/spm").map(::File).firstOrNull { it.isDirectory } ?: return
        val t = UnigramTokenizer.parse(File(dir, "vocab.tsv").readText())
        var n = 0
        for (line in File(dir, "expected.tsv").readLines()) {
            if (line.isBlank()) continue
            val (text, ids) = line.split('\t')
            val want = ids.split(' ').map { it.toInt() }.toIntArray()
            assertContentEquals(want, t.encode(text, 256), "text: $text")
            n++
        }
        assertTrue(n >= 10)
    }
}
