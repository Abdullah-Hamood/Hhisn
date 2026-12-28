"""نسخة بايثون من NameSound.kt (لازم تطلع نفس النتيجة). الاختبار: tools/names/test_namesound.py"""
import re

AR_NORM = {'أ': 'ا', 'إ': 'ا', 'آ': 'ا', 'ٱ': 'ا', 'ة': 'ه', 'ى': 'ي', 'ئ': 'ي', 'ی': 'ي', 'ؤ': 'و',
           'ک': 'ك', 'ڪ': 'ك', 'ڤ': 'ف', 'گ': 'ك'}


def is_ar(c):
    return '\u0600' <= c <= '\u06FF' or '\u0750' <= c <= '\u077F'


def latin(word):
    w = "".join(c for c in word.lower() if 'a' <= c <= 'z')
    out = []
    def at(k): return w[k] if k < len(w) else ' '
    i = 0
    while i < len(w):
        c, n = w[i], at(i + 1)
        adv, o = 1, None
        if c == 's' and n == 'c' and at(i + 2) == 'h': adv, o = 3, 'X'
        elif c in 'sc' and n == 'h': adv, o = 2, 'X'
        elif c == 't' and n == 'h': adv, o = 2, 'T'
        elif c == 'p' and n == 'h': adv, o = 2, 'F'
        elif c == 'k' and n == 'h': adv, o = 2, 'K'
        elif c == 'g' and n == 'h': adv, o = 2, ('J' if i == 0 else None)
        elif c == 'c' and n == 'k': adv, o = 2, 'K'
        elif c == 'q' and n == 'u': adv, o = 2, 'K'
        elif c == 'x':
            out.append('K') if not out or out[-1] != 'K' else None
            o = 'S'
        elif c == 'c': o = 'S' if n in 'eiy' else 'K'
        elif c in 'kq': o = 'K'
        elif c in 'gj': o = 'J'
        elif c in 'sz': o = 'S'
        elif c == 't': o = 'T'
        elif c == 'd': o = 'D'
        elif c in 'fv': o = 'F'
        elif c in 'bp': o = 'B'
        elif c in 'mnlr': o = c.upper()
        elif c == 'h': o = 'H' if i == 0 else None
        elif c == 'w': o = 'W' if i == 0 else None
        elif c == 'y': o = ('Y' if n in 'aeiou' else None) if i == 0 else None
        if o is not None and (not out or out[-1] != o):
            out.append(o)
        i += adv
    return "".join(out)


AR_MAP = {'ط': 'T', 'ث': 'T', 'ذ': 'T', 'د': 'D', 'ض': 'D', 'ظ': 'D', 'ش': 'X', 'چ': 'X', 'س': 'S', 'ص': 'S',
          'ز': 'S', 'ك': 'K', 'ق': 'K', 'خ': 'K', 'ج': 'J', 'غ': 'J', 'ف': 'F', 'ڤ': 'F', 'ب': 'B', 'پ': 'B',
          'م': 'M', 'ن': 'N', 'ل': 'L', 'ر': 'R'}


def arabic(word):
    w = "".join(AR_NORM.get(c, c) for c in word if is_ar(c))
    out = []
    i = 0
    while i < len(w):
        c = w[i]; n = w[i + 1] if i + 1 < len(w) else ' '
        adv, o = 1, None
        if c == 'ت':
            if n == 'ش': adv, o = 2, 'X'
            else: o = 'T'
        elif c in AR_MAP: o = AR_MAP[c]
        elif c in 'هح': o = 'H' if i == 0 else None
        elif c == 'و': o = 'W' if i == 0 else None
        elif c == 'ي': o = 'Y' if i == 0 else None
        if o is not None and (not out or out[-1] != o):
            out.append(o)
        i += adv
    return "".join(out)


def word(w):
    return arabic(w) if any(is_ar(c) for c in w) else latin(w)


def key(name):
    words = [w for w in re.split(r"[\s\-]+", name.strip()) if w]
    if not 2 <= len(words) <= 3:
        return None
    parts = [word(w) for w in words]
    if any(not p for p in parts) or sum(len(p) for p in parts) < 5:
        return None
    return " ".join(parts)
