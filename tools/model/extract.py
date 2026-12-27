import sys, re, json, base64, json5, os
src, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
m = open(os.path.join(src,'model.min.js')).read()
import re as _re
i = [x.end() for x in _re.finditer(r'\b\w\.exports=', m)][-1]
j = m.rindex('},{}]},{},[1])(1)});')
lit = m[i:j]
lit = re.sub(r'(?<![\w"])!0(?![\w])', 'true', lit)
lit = re.sub(r'(?<![\w"])!1(?![\w])', 'false', lit)
obj = json5.loads(lit)
shards = []
for g in obj['weightsManifest']:
    for p in g['paths']:
        base = p.replace('.bin','')
        cand = [f for f in os.listdir(src) if f.startswith(os.path.basename(base))]
        s = open(os.path.join(src, cand[0])).read()
        k = [x.end() for x in _re.finditer(r'\b\w\.exports="', s)][-1]
        e = s.index('"', k)
        shards.append(base64.b64decode(s[k:e]))
        open(os.path.join(out, os.path.basename(p)), 'wb').write(shards[-1])
json.dump(obj, open(os.path.join(out,'model.json'),'w'))
print('paths', [p for g in obj['weightsManifest'] for p in g['paths']], [len(x) for x in shards])
