#!/usr/bin/env python3
"""
يجهّز نموذج «المعنى» حق حِصن (فحص النصوص، المرحلة 3) ويحطه في
app/src/main/assets/models/text/ :
  model.onnx   النموذج بعد التصغير (int8)
  vocab.tsv    القطع (العربي والإنجليزي بس) لمقسّم حِصن
  meta.json    أسماء المدخلات والمقاسات والرخصة
  LICENSE-text-model.txt

النموذج الافتراضي: sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2
(متعدد اللغات ويشمل العربي، رخصته Apache-2.0 حسب صفحته — تأكد منها).

التصغير:
  1) نشيل قطع اللغات الثانية (صيني، روسي، …) ونخلي العربي + الإنجليزي (ASCII) بس.
     القطع الإنجليزية نخلي أكثرها استخدامًا (--ascii-cap)، والحروف المفردة دائمًا.
  2) int8 (dynamic quantization) بـ onnxruntime.
  الحجم يصير تقريبًا 35-50 ميجا بدل ~470.

يحتاج إنترنت (Hugging Face) أول مرة:
  pip install huggingface_hub onnx onnxruntime numpy "tokenizers<1"
  python3 tools/textmodel/build_text_model.py

بدون إنترنت (ملفات عندك):  --local-dir مجلد فيه tokenizer.json و onnx/model.onnx
"""
import argparse, json, os, shutil, sys, tempfile, unicodedata

import numpy as np
import onnx
from onnx import numpy_helper

DEFAULT_MODEL = "sentence-transformers/paraphrase-multilingual-MiniLM-L12-v2"
OUT_DEFAULT = os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "main", "assets", "models", "text")
SPECIALS = ["<s>", "<pad>", "</s>", "<unk>"]

CHECK_SENTENCES = [
    "صباح الخير، كيف الحال؟",
    "المباراة اليوم كانت حلوة",
    "the weather is nice today",
    "machine learning on the phone",
    "مقال طبي عن الصحة",
]


def is_arabic(c):
    o = ord(c)
    return 0x0600 <= o <= 0x06FF or 0x0750 <= o <= 0x077F or 0xFB50 <= o <= 0xFDFF or 0xFE70 <= o <= 0xFEFF


def piece_kind(p):
    """'ar' أو 'ascii' أو None (نشيلها)."""
    if "\t" in p or "\n" in p:
        return None
    body = p.replace("\u2581", "")
    if body == "":
        return "ascii"
    if all(32 <= ord(c) < 127 for c in body):
        return "ascii"
    if any(is_arabic(c) for c in body) and all(is_arabic(c) or c.isdigit() or unicodedata.category(c)[0] in "PZM" or 32 <= ord(c) < 127 for c in body):
        return "ar"
    return None


def fetch(repo, local_dir):
    if local_dir:
        tok = os.path.join(local_dir, "tokenizer.json")
        mdl = os.path.join(local_dir, "onnx", "model.onnx")
        if not os.path.exists(mdl):
            mdl = os.path.join(local_dir, "model.onnx")
        return tok, mdl, None
    from huggingface_hub import hf_hub_download, model_info
    tok = hf_hub_download(repo, "tokenizer.json")
    try:
        mdl = hf_hub_download(repo, "onnx/model.onnx")
    except Exception as e:
        sys.exit("ما لقيت onnx/model.onnx في المستودع. صدّره بنفسك:\n"
                 "  pip install optimum[exporters]\n"
                 f"  optimum-cli export onnx --model {repo} --task feature-extraction onnx_out\n"
                 "ثم شغّل هالسكربت مع --local-dir onnx_out\n(" + str(e) + ")")
    lic = None
    try:
        lic = getattr(model_info(repo).card_data, "license", None)
    except Exception:
        pass
    return tok, mdl, lic


def load_unigram(path):
    j = json.load(open(path, encoding="utf-8"))
    m = j["model"]
    if m.get("type") != "Unigram":
        sys.exit("المقسّم مو Unigram: هالسكربت يدعم نماذج XLM-R/SentencePiece بس")
    vocab = [(p, float(s)) for p, s in m["vocab"]]
    special = {}
    for t in j.get("added_tokens", []):
        special[t["content"]] = t["id"]
    for name in SPECIALS:
        if name not in special:
            for i, (p, _) in enumerate(vocab):
                if p == name:
                    special[name] = i
    missing = [n for n in SPECIALS if n not in special]
    if missing:
        sys.exit(f"ما لقيت الرموز الخاصة: {missing}")
    return vocab, special


def select(vocab, special, ascii_cap):
    keep = set(special[n] for n in SPECIALS)
    ascii_ids = []
    for i, (p, s) in enumerate(vocab):
        if i in keep:
            continue
        k = piece_kind(p)
        if k == "ar":
            keep.add(i)
        elif k == "ascii":
            body = p.replace("\u2581", "")
            if len(body) <= 1:
                keep.add(i)  # الحروف المفردة دائمًا (عشان أي كلمة تتقسم)
            else:
                ascii_ids.append((s, i))
    ascii_ids.sort(reverse=True)
    for _, i in ascii_ids[:ascii_cap]:
        keep.add(i)
    return sorted(keep)


def find_embedding(model):
    g = model.graph
    names = [i.name for i in g.input]
    if "input_ids" not in names:
        sys.exit(f"النموذج ما فيه input_ids (فيه {names})")
    inits = {i.name: i for i in g.initializer}
    for n in g.node:
        if n.op_type == "Gather" and len(n.input) == 2 and n.input[1] == "input_ids" and n.input[0] in inits:
            return inits[n.input[0]]
    sys.exit("ما لقيت جدول الكلمات (Gather على input_ids)")


def prune_model(src, dst, keep):
    m = onnx.load(src)
    emb = find_embedding(m)
    arr = numpy_helper.to_array(emb)
    new = arr[np.array(keep)]
    emb.CopyFrom(numpy_helper.from_array(new.astype(arr.dtype), emb.name))
    onnx.save(m, dst)
    return arr.shape, new.shape


def quantize(src, dst):
    from onnxruntime.quantization import quantize_dynamic, QuantType
    quantize_dynamic(src, dst, weight_type=QuantType.QInt8, op_types_to_quantize=["MatMul", "Gather"])


def pooled(sess, ids):
    feeds = {}
    names = [i.name for i in sess.get_inputs()]
    a = np.array([ids], dtype=np.int64)
    feeds["input_ids"] = a
    if "attention_mask" in names:
        feeds["attention_mask"] = np.ones_like(a)
    if "token_type_ids" in names:
        feeds["token_type_ids"] = np.zeros_like(a)
    out = sess.run(None, feeds)[0][0]  # [seq, dim]
    v = out.mean(axis=0)
    return v / (np.linalg.norm(v) + 1e-9)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", default=DEFAULT_MODEL)
    ap.add_argument("--local-dir", default=None)
    ap.add_argument("--out", default=OUT_DEFAULT)
    ap.add_argument("--ascii-cap", type=int, default=30000)
    ap.add_argument("--max-tokens", type=int, default=128)
    ap.add_argument("--no-quant", action="store_true")
    args = ap.parse_args()

    import onnxruntime as ort
    tok_path, model_path, lic = fetch(args.model, args.local_dir)
    vocab, special = load_unigram(tok_path)
    keep = select(vocab, special, args.ascii_cap)
    remap = {old: new for new, old in enumerate(keep)}
    print(f"القطع: {len(vocab)} → {len(keep)}")

    os.makedirs(args.out, exist_ok=True)
    with tempfile.TemporaryDirectory() as d:
        pruned = os.path.join(d, "pruned.onnx")
        before, after = prune_model(model_path, pruned, keep)
        print(f"جدول الكلمات: {before} → {after}")
        final = os.path.join(args.out, "model.onnx")
        if args.no_quant:
            shutil.copy(pruned, final)
        else:
            quantize(pruned, final)
        print(f"الحجم: {os.path.getsize(final) / 1e6:.1f} ميجا")

        # تحقق: نفس الجمل في الأصلي والمصغّر (بنفس التقسيم الأصلي)
        sess_o = ort.InferenceSession(model_path, providers=["CPUExecutionProvider"])
        sess_n = ort.InferenceSession(final, providers=["CPUExecutionProvider"])
        dim = sess_o.get_outputs()[0].shape[-1]
        try:
            from tokenizers import Tokenizer
            hf = Tokenizer.from_file(tok_path)
            if not hasattr(hf, "encode"):
                raise ImportError("tokenizers>=1 changed its API; pip install 'tokenizers<1'")
            sims = []
            lost = 0
            for s in CHECK_SENTENCES:
                ids = hf.encode(s).ids[: args.max_tokens]
                new_ids = [remap.get(i, remap[special["<unk>"]]) for i in ids]
                lost += sum(1 for i in ids if i not in remap)
                sims.append(float(np.dot(pooled(sess_o, ids), pooled(sess_n, new_ids))))
            print(f"تشابه الأصلي والمصغّر: أقل {min(sims):.3f} متوسط {np.mean(sims):.3f} (قطع ضايعة: {lost})")
            if min(sims) < 0.9:
                print("تحذير: الفرق كبير، جرّب --ascii-cap أكبر أو --no-quant")
        except Exception as e:
            print("(تخطيت التحقق:", e, ")")

    with open(os.path.join(args.out, "vocab.tsv"), "w", encoding="utf-8") as f:
        f.write(f"#hisn-vocab bos={remap[special['<s>']]} pad={remap[special['<pad>']]} "
                f"eos={remap[special['</s>']]} unk={remap[special['<unk>']]}\n")
        for old in keep:
            p, s = vocab[old]
            f.write(f"{p}\t{s}\n")
    sess = ort.InferenceSession(os.path.join(args.out, "model.onnx"), providers=["CPUExecutionProvider"])
    meta = {
        "source": args.model,
        "license": lic or "Apache-2.0 (حسب صفحة النموذج، غير مؤكد)",
        "dim": int(sess.get_outputs()[0].shape[-1]) if isinstance(sess.get_outputs()[0].shape[-1], int) else None,
        "max_tokens": args.max_tokens,
        "inputs": [i.name for i in sess.get_inputs()],
        "output": sess.get_outputs()[0].name,
        "pooling": "mean",
        "vocab_size": len(keep),
    }
    json.dump(meta, open(os.path.join(args.out, "meta.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    with open(os.path.join(args.out, "LICENSE-text-model.txt"), "w", encoding="utf-8") as f:
        f.write(f"Model: {args.model}\nLicense: {meta['license']}\n"
                f"Modified by Hisn: vocabulary pruned to Arabic + ASCII pieces, int8 dynamic quantization.\n"
                f"See https://huggingface.co/{args.model} for the original model card and license text.\n")
    print("تم:", os.path.abspath(args.out))


if __name__ == "__main__":
    main()
