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
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from namesound import key as sound_key

# الخدمة الرسمية أول، وQLever (نسخة من نفس بيانات Wikidata) لو الرسمية مقيّدة أو واقفة.
ENDPOINTS = ["https://query.wikidata.org/sparql", "https://qlever.cs.uni-freiburg.de/api/wikidata"]
PREFIXES = """PREFIX wd: <http://www.wikidata.org/entity/>
PREFIX wdt: <http://www.wikidata.org/prop/direct/>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
PREFIX wikibase: <http://wikiba.se/ontology#>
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


def fetch_one(endpoint, q, hops=3):
    body = urllib.parse.urlencode({"query": PREFIXES + q, "format": "json"}).encode()
    req = urllib.request.Request(endpoint, data=body, headers={
        "User-Agent": UA, "Accept": "application/sparql-results+json",
        "Content-Type": "application/x-www-form-urlencoded"})
    try:
        with urllib.request.urlopen(req, timeout=300) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        # QLever نقل عنوانه (308): نعيد نفس الطلب على العنوان الجديد، بس لو على https
        loc = e.headers.get("Location")
        if e.code in (301, 302, 307, 308) and loc and hops > 0:
            loc = urllib.parse.urljoin(endpoint, loc)
            if loc.startswith("https://"):
                print("redirect", loc, flush=True)
                return fetch_one(loc, q, hops - 1)
        raise


def fetch(q, endpoints=None):
    last = None
    for endpoint in endpoints or ENDPOINTS:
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


# أسماء أولى شائعة: لو كل كلمات الاسم منها (مثل Mary Jane أو Lisa Marie) يصير «weak» (تحذير بس)
COMMON_FIRST = set("""
aaron adam adrian alex alexander alexandra alexis alice alicia alison amanda amber amy ana andrea andrew angel angela
angelina anita ann anna anne annie anthony april ashley audrey austin ava barbara becky ben benjamin beth betty bianca
bill billy bob bobby bonnie brad brandon brenda brian britney brittany brooke bruce bryan caitlin cameron carl carla
carmen carol caroline carrie casey cassandra catherine charles charlie chelsea cheryl chloe chris christian christina
christine christopher cindy claire clara claudia cody colin connie courtney craig crystal cynthia daisy dakota dan
dana daniel daniela danielle danny david dawn dean debbie deborah denise dennis diana diane dominic donald donna doug
dylan eddie edward elena elizabeth ella ellen emily emma eric erica erin eva evan eve faith frank gabriel gabriela gary
george gina grace greg hannah harry heather heidi helen holly hope ian isabel isabella jack jackie jacob jade jake james
jamie jane janet jasmine jason jay jean jeff jenna jennifer jenny jeremy jesse jessica jill jim jimmy joan joe joel john
johnny jordan jose joseph josh joy joyce juan julia julie justin karen kate katherine kathy katie kay kayla keith kelly
ken kevin kim kimberly kristen kyle laura lauren leah lee lena leo leslie lily linda lisa liz lola lori louis lucy luis
luke lynn madison maggie mandy marc marcus maria marie marina mark martin mary matt matthew max megan melanie melissa
mia michael michelle mike molly monica morgan nancy natalie nathan nick nicole nina noah olivia pam pamela patricia
patrick paul paula peter philip rachel ray rebecca richard rick rita rob robert robin rose ruby ryan sally sam samantha
sandra sara sarah scott sean sharon sophia sophie stacy stella stephanie steve steven sue summer susan tammy tara taylor
teresa terry thomas tiffany tim tina todd tom tony tracy tyler valerie vanessa victoria vincent violet wendy william
zoe
""".split())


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
    # الأسماء البديلة: نقبلها بس لو تشارك كلمة مع الاسم الأساسي (تهجئة ثانية مثل Monika Moore)،
    # عشان ما ندخل أسماء حقيقية قانونية أو أسماء عادية جدًا (مثل John Smith)
    for p, l in rows(datasets["aliases"], "p", "l"):
        n = clean(l)
        if not n or p not in people:
            continue
        base = {w.lower().strip(".'") for x in people[p]["names"] for w in re.split(r"[ \-]", x) if len(w) >= 3}
        words = {w.lower().strip(".'") for w in re.split(r"[ \-]", n) if len(w) >= 3}
        if ARABIC.search(n) or base & words:
            people[p]["names"].append(n)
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
        lines.append((p, forms[:8]))
    return lines, mainstream


def finish(entries, mainstream, collide):
    """collide: أسماء (مضغوطة) لأشخاص في Wikidata مو ممثلين إباحيين. نشيلها عشان ما نحجب البحث عنهم."""
    out = []
    dropped = 0
    for p, forms in entries:
        keep = [f for f in forms if compact(f) not in collide]
        dropped += len(forms) - len(keep)
        names = [f for f in keep if " " in f]
        if not names:
            continue
        first_only = all(all(w.lower() in COMMON_FIRST for w in n.split()) for n in names if not ARABIC.search(n))
        level = "weak" if (p in mainstream or first_only) else "search"
        out.append(f"{level}\t" + " ; ".join(keep))
    print(f"collisions dropped: {dropped}", flush=True)
    return out


def collisions(entries, chunk=4000):
    """يسأل Wikidata: أي من هالأسماء اسم لشخص ثاني (مو ممثل إباحي)؟"""
    def lit(n):
        lang = "ar" if ARABIC.search(n) else "en"
        return '"' + n.replace("\\", "\\\\").replace('"', '\\"') + '"@' + lang
    names = sorted({f for _, forms in entries for f in forms if " " in f})
    hit = set()
    for i in range(0, len(names), chunk):
        part = names[i:i + chunk]
        q = ("SELECT DISTINCT ?l WHERE { VALUES ?l { " + " ".join(lit(n) for n in part) + " } "
             "?h rdfs:label ?l . ?h wdt:P31 wd:Q5 . "
             f"FILTER NOT EXISTS {{ ?h wdt:P106 ?o . ?o wdt:P279* {PORN_ACTOR} . }} }}")
        for (l,) in rows(fetch(q), "l"):
            hit.add(compact(l))
    return hit


FAMOUS_Q = f"""SELECT ?l WHERE {{ ?h wdt:P31 wd:Q5 ; wikibase:sitelinks ?s . FILTER(?s >= 15)
  ?h rdfs:label ?l . FILTER(LANG(?l) IN ("en","ar"))
  FILTER NOT EXISTS {{ ?h wdt:P106 ?o . ?o wdt:P279* {PORN_ACTOR} . }} }}"""


def famous_section(lines, data):
    """مشاهير (مو ممثلين إباحيين) ينطقون مثل اسم في القائمة، عشان التطبيق ما يطابقهم بالنطق
    (مثل «توم كروز» و Tom Cruiso). نحفظ بس اللي فعلًا يتشابهون."""
    keys = set()
    for l in lines:
        for f in l.split("\t", 1)[1].split(" ; "):
            k = sound_key(f)
            if k: keys.add(k)
    out = set()
    for (l,) in rows(data, "l"):
        k = sound_key(l)
        if k and k in keys and ";" not in l and "\t" not in l and "[" not in l:
            out.add(l.strip())
    return sorted(out)


def old_famous(path):
    if not os.path.exists(path):
        return []
    out, on = [], False
    for line in open(path, encoding="utf-8"):
        line = line.rstrip("\n")
        if line == "[famous]": on = True; continue
        if on and line and not line.startswith("#"): out.append(line)
    return out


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
    entries, mainstream = build(datasets, curated, exclude)
    if "--from-json" in sys.argv:
        cf = os.path.join(sys.argv[sys.argv.index("--from-json") + 1], "collide.json")
        collide = {compact(l) for (l,) in rows(json.load(open(cf)), "l")} if os.path.exists(cf) else set()
    else:
        collide = collisions(entries)
    lines = finish(entries, mainstream, collide)
    if len(lines) < int(os.environ.get("HISN_NAMES_MIN", "1000")):
        raise SystemExit(f"too few names: {len(lines)}")
    if "--from-json" in sys.argv:
        ff = os.path.join(sys.argv[sys.argv.index("--from-json") + 1], "famous.json")
        famous = famous_section(lines, json.load(open(ff))) if os.path.exists(ff) else []
    else:
        try:
            famous = famous_section(lines, fetch(FAMOUS_Q, endpoints=list(reversed(ENDPOINTS))))  # QLever أسرع لهالسؤال الكبير
        except SystemExit as e:  # لو فشل نخلي القائمة القديمة
            print("famous failed, keeping old:", e, flush=True)
            famous = old_famous(out)
    print(f"famous sound-alikes: {len(famous)}", flush=True)
    with open(out, "w", encoding="utf-8") as f:
        f.write(f"#!names {time.strftime('%Y-%m-%d')} wikidata count={len(lines)}\n")
        f.write("# المصدر: Wikidata (CC0)، مهنة «ممثل إباحي». يتحدث تلقائيًا كل أسبوع. لا تعدّله يدويًا،\n")
        f.write("# وأي اسم ينحجب بالغلط أضفه في tools/names/exclude.txt.\n")
        f.write("\n".join(lines) + "\n")
        f.write("\n[famous]\n# مشاهير ينطقون مثل اسم فوق: البحث بأسمائهم بالعربي ما ينمسح\n")
        f.write("\n".join(famous) + ("\n" if famous else ""))
    print(f"names: {len(lines)}")


if __name__ == "__main__":
    main()
