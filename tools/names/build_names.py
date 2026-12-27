#!/usr/bin/env python3
"""
يبني قائمة أسماء الممثلات والممثلين الإباحيين من Wikidata (البيانات ترخيصها CC0، يعني ملكية عامة
وتتوافق مع GPL-3.0). يشتغل في GitHub Actions مرة بالأسبوع ويحدّث app/src/main/assets/text/names.txt.

الحماية من الحجب الغلط:
- أسماء كاملة بس (كلمتين أو أكثر). ما فيه اسم أول لحاله.
- كل الأسماء بمستوى «search»: لحالها تمسح البحث، وفي المنشورات تحتاج سياق إباحي ثاني.
- اللي لهم شهرة ثانية (سياسي، مغني، رياضي، كاتب...) بمستوى «weak»: تحذير بس.
- الحسابات (@) بس لو طولها 8 حروف أو أكثر.
- exclude.txt: أسماء نستثنيها يدويًا.

الاستخدام: build_names.py OUT [--from-json DIR]  (--from-json للاختبار بدون إنترنت)
"""
import json, os, re, sys, time, unicodedata, urllib.error, urllib.parse, urllib.request

# الخدمة الرسمية أول، وQLever (نسخة من نفس بيانات Wikidata) لو الرسمية مقيّدة أو واقفة.
ENDPOINTS = ["https://query.wikidata.org/sparql", "https://qlever.cs.uni-freiburg.de/api/wikidata"]
PREFIXES = """PREFIX wd: <http://www.wikidata.org/entity/>
PREFIX wdt: <http://www.wikidata.org/prop/direct/>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
"""
UA = "HisnNamesBuilder/1.0 (open-source on-device content filter; GPL-3.0)"
PORN_ACTOR = "wd:Q488111"  # pornographic actor (يشمل الممثلات والممثلين)
OCC = f"?p wdt:P106 ?occ . ?occ wdt:P279* {PORN_ACTOR} . ?p wdt:P31 wd:Q5 ."
MAINSTREAM = ["Q82955", "Q177220", "Q639669", "Q2066131", "Q937857", "Q43845", "Q947873",
              "Q36180", "Q1930187", "Q3665646", "Q10833314", "Q11774891", "Q488205", "Q753110"]

QUERIES = {
    "labels": f"""SELECT ?p ?l WHERE {{ {OCC} ?p rdfs:label ?l . FILTER(LANG(?l) IN ("en","ar","mul")) }}""",
    "aliases": f"""SELECT ?p ?l WHERE {{ {OCC} ?p skos:altLabel ?l . FILTER(LANG(?l) IN ("en","ar","mul")) }}""",
    "handles": f"""SELECT ?p ?h WHERE {{ {OCC} {{ ?p wdt:P2002 ?h }} UNION {{ ?p wdt:P2003 ?h }} }}""",
    "mainstream": f"""SELECT DISTINCT ?p WHERE {{ {OCC} ?p wdt:P106 ?o . VALUES ?o {{ {' '.join('wd:'+q for q in MAINSTREAM)} }} }}""",
}


def fetch_one(endpoint, q):
    url = endpoint + "?" + urllib.parse.urlencode({"query": PREFIXES + q, "format": "json"})
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/sparql-results+json"})
    with urllib.request.urlopen(req, timeout=180) as r:
        return json.load(r)


def fetch(q):
    last = None
    for endpoint in ENDPOINTS:
        for attempt in range(4):
            try:
                data = fetch_one(endpoint, q)
                print(f"ok {endpoint}: {len(data['results']['bindings'])} rows", flush=True)
                time.sleep(65)  # الخدمة أحيانًا تسمح بطلب واحد بالدقيقة
                return data
            except urllib.error.HTTPError as e:
                last = f"{endpoint}: {e}"
                print("retry", last, flush=True)
                if e.code in (429, 503, 502, 504):
                    time.sleep(int(e.headers.get("Retry-After") or 0) or 70)
                    continue
                break
            except Exception as e:
                last = f"{endpoint}: {e}"
                print("retry", last, flush=True)
                time.sleep(20)
    raise SystemExit(f"wikidata failed: {last}")


def rows(data, *keys):
    for b in data["results"]["bindings"]:
        if all(k in b for k in keys):
            yield tuple(b[k]["value"] for k in keys)


ARABIC = re.compile(r"[\u0600-\u06FF]")
LATIN_OK = re.compile(r"^[A-Za-z][A-Za-z.'\- ]*[A-Za-z.]$")


def clean(name):
    name = unicodedata.normalize("NFC", name)
    name = re.sub(r"\s*\(.*?\)\s*", " ", name)          # «(actress)»
    name = re.sub(r"\s+", " ", name).strip().strip(",")
    if not name or ";" in name or "\t" in name or any(ch.isdigit() for ch in name):
        return None
    if ARABIC.search(name):
        if len(name.split()) < 2 or len(name.replace(" ", "")) < 5:
            return None
        return name
    # الإنجليزي: حروف لاتينية بس (نحول الحروف بعلامات مثل é إلى e عشان تطابق الكتابة العادية)
    plain = unicodedata.normalize("NFKD", name).encode("ascii", "ignore").decode()
    plain = re.sub(r"\s+", " ", plain).strip()
    if not LATIN_OK.match(plain):
        return None
    words = [w for w in re.split(r"[ \-]", plain) if w]
    if len(words) < 2 or sum(len(w.strip(".'")) for w in words) < 6:
        return None
    if any(len(w.strip(".'")) < 2 for w in words):        # «Danny D» و «J. Perez»: الحروف المفردة تطابق ناس كثير
        return None
    if sum(1 for w in words if len(w.strip(".'")) >= 3) < 2:
        return None
    return plain


def compact(s):
    return re.sub(r"[^a-z0-9\u0600-\u06FF]", "", s.lower())


def handle(h):
    h = h.strip().lstrip("@").lower()
    if not re.fullmatch(r"[a-z0-9_.]{8,30}", h):
        return None
    return h


def build(datasets, curated, exclude):
    people = {}
    def person(p):
        return people.setdefault(p, {"names": [], "handles": []})
    for p, l in rows(datasets["labels"], "p", "l"):
        n = clean(l)
        if n: person(p)["names"].append(n)
    for p, l in rows(datasets["aliases"], "p", "l"):
        n = clean(l)
        if n and p in people: person(p)["names"].append(n)
    for p, h in rows(datasets["handles"], "p", "h"):
        h2 = handle(h)
        if h2 and p in people: person(p)["handles"].append(h2)
    mainstream = {p for (p,) in rows(datasets["mainstream"], "p")}

    seen = set(curated) | set(exclude)
    lines = []
    for p in sorted(people, key=lambda x: int(re.sub(r"\D", "", x) or 0)):
        d = people[p]
        forms = []
        for n in d["names"]:
            c = compact(n)
            if c in seen or c in {compact(f) for f in forms}:
                continue
            forms.append(n)
        if not forms:
            continue
        for n in forms:
            seen.add(compact(n))
        for h in d["handles"]:
            if h.replace("_", "").replace(".", "") not in seen:
                forms.append(h); seen.add(h.replace("_", "").replace(".", ""))
        level = "weak" if p in mainstream else "search"
        lines.append(f"{level}\t" + " ; ".join(forms[:8]))
    return lines


def curated_names(lists_path):
    out, section = set(), ""
    for line in open(lists_path, encoding="utf-8"):
        line = line.strip()
        if line.startswith("[") and line.endswith("]"):
            section = line.strip("[]"); continue
        if section == "names" and "\t" in line and not line.startswith("#"):
            for f in line.split("\t", 1)[1].split(";"):
                out.add(compact(f))
    return out


def main():
    out = sys.argv[1]
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.dirname(os.path.dirname(here))
    if "--from-json" in sys.argv:
        d = sys.argv[sys.argv.index("--from-json") + 1]
        datasets = {k: json.load(open(os.path.join(d, k + ".json"))) for k in QUERIES}
    else:
        datasets = {k: fetch(q) for k, q in QUERIES.items()}
    curated = curated_names(os.path.join(root, "app/src/main/assets/text/lists.txt"))
    exclude = {compact(l) for l in open(os.path.join(here, "exclude.txt"), encoding="utf-8")
               if l.strip() and not l.startswith("#")}
    lines = build(datasets, curated, exclude)
    if len(lines) < int(os.environ.get("HISN_NAMES_MIN", "1000")):
        raise SystemExit(f"too few names: {len(lines)}")
    with open(out, "w", encoding="utf-8") as f:
        f.write(f"#!names {time.strftime('%Y-%m-%d')} wikidata count={len(lines)}\n")
        f.write("# المصدر: Wikidata (CC0)، مهنة «ممثل إباحي». يتحدث تلقائيًا كل أسبوع. لا تعدّله يدويًا،\n")
        f.write("# وأي اسم ينحجب بالغلط أضفه في tools/names/exclude.txt.\n")
        f.write("\n".join(lines) + "\n")
    print(f"names: {len(lines)}")


if __name__ == "__main__":
    main()
