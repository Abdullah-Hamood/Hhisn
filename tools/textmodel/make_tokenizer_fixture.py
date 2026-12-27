#!/usr/bin/env python3
"""
يسوي نموذج SentencePiece Unigram صغير (من نص عادي) ويطلع نتائجه المتوقعة،
عشان نختبر إن مقسّم حِصن (UnigramTokenizer.kt) يطابق SentencePiece الأصلي.
يحتاج: pip install sentencepiece
الاستخدام: python3 make_tokenizer_fixture.py <مجلد_الإخراج>
"""
import os, sys, tempfile
import sentencepiece as spm

CORPUS = [
    "صباح الخير يا جماعة، كيف الحال اليوم؟",
    "ذهبنا إلى السوق واشترينا خبزًا وتمرًا وقهوة عمانية",
    "المباراة كانت حلوة والفريق فاز بثلاثة أهداف",
    "الطقس في صحم حار والرطوبة عالية في الصيف",
    "قرأت كتابًا جميلًا عن تاريخ عُمان والبحر",
    "the weather today is sunny and warm near the sea",
    "we watched the football match and our team won three goals",
    "reading a good book about history and the ocean",
    "please send me the meeting notes before tomorrow morning",
    "Muscat is the capital of Oman and Sohar is a port city",
    "التطبيق يشتغل على الهاتف بدون إنترنت",
    "machine learning models can run on phones without servers",
]
TESTS = [
    "صباح الخير",
    "كيف الحال اليوم",
    "the weather is warm",
    "football match today",
    "عُمان والبحر",
    "Muscat and Sohar",
    "التطبيق يشتغل بدون إنترنت",
    "reading books about history",
    "مزيج عربي and English معًا",
    "unknownwordzzz كلمةغريبة",
    "123 456",
    "قهوة عمانية please",
]

def main(out):
    os.makedirs(out, exist_ok=True)
    with tempfile.TemporaryDirectory() as d:
        corpus = os.path.join(d, "c.txt")
        with open(corpus, "w", encoding="utf-8") as f:
            for _ in range(30):
                for line in CORPUS:
                    f.write(line + "\n")
        prefix = os.path.join(d, "m")
        spm.SentencePieceTrainer.train(
            input=corpus, model_prefix=prefix, vocab_size=400, model_type="unigram",
            character_coverage=1.0, normalization_rule_name="identity",
            bos_id=0, pad_id=1, eos_id=2, unk_id=3, byte_fallback=False,
            hard_vocab_limit=False, minloglevel=2)
        sp = spm.SentencePieceProcessor(model_file=prefix + ".model")
    with open(os.path.join(out, "vocab.tsv"), "w", encoding="utf-8") as f:
        f.write("#hisn-vocab bos=0 pad=1 eos=2 unk=3\n")
        for i in range(sp.get_piece_size()):
            f.write(f"{sp.id_to_piece(i)}\t{sp.get_score(i)}\n")
    with open(os.path.join(out, "expected.tsv"), "w", encoding="utf-8") as f:
        for t in TESTS:
            ids = [0] + sp.encode(t) + [2]
            f.write(t + "\t" + " ".join(map(str, ids)) + "\n")
    print("pieces:", sp.get_piece_size())

if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "core/src/test/resources/spm")
