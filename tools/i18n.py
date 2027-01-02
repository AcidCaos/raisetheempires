"""Game text translation pipeline (en_US.xml -> per-language override mods).

Work files live in i18n-work/ (gitignored); the results are rte-patch/mods/<mod>/assets/29oct2012/en_US.xml.

  python tools/i18n.py extract <lang>        cut the texts still to translate into i18n-work/<lang>/src/NNN.tsv
  python tools/i18n.py status <lang>         which chunks are done / missing
  python tools/i18n.py check <lang> [NNN..]  validate translated chunks (i18n-work/<lang>/out/NNN.tsv)
  python tools/i18n.py build <lang>          write the mod's en_US.xml
  python tools/i18n.py audit <lang>          placeholder/tag check of an existing mod file against English
  python tools/i18n.py refine id             cut "<id>\t<English>\t<current Indonesian>" chunks into i18n-work/id-refine/src;
                                             i18n-work/id-refine/out/NNN.tsv then holds ONLY the improved lines
                                             ("<id> <new text>"); check/status/build work with lang "id-refine"

Chunk format: one text per line, "<id>\t<text>", with newline written as \\n and backslash as \\\\.
A translation chunk has the same ids, in any order. {placeholders}, <tags> and \\n counts must match.
Texts of the Feeds package (Facebook wall posts) are not extracted; they still pick up a translation when the
same English text is used elsewhere.
"""
import collections
import json
import os
import re
import shutil
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GAME = os.environ.get("RTE_DIR", os.path.join(ROOT, "..", "raisetheempires"))
EN = os.path.join(GAME, "assets", "29oct2012", "en_US.xml")
WORK = os.path.join(ROOT, "i18n-work")
MODS = os.path.join(ROOT, "rte-patch", "mods")
CHUNK_CHARS = 24000
SKIP_PKGS = {"Feeds"}

LANGS = {
    "id": ("lang-id", "Bahasa Indonesia"),
    "es": ("lang-es", "Español"),
    "it": ("lang-it", "Italiano"),
    "pt": ("lang-pt", "Português"),
    "nl": ("lang-nl", "Nederlands"),
    "de": ("lang-de", "Deutsch"),
    "fr": ("lang-fr", "Français"),
    "tr": ("lang-tr", "Türkçe"),
}
# The game's Futura fonts have no ğ ş İ Ğ Ş (ı is there), so Turkish is written without them.
FONT_FIX = {"tr": str.maketrans({"ğ": "g", "ş": "s", "İ": "I", "Ğ": "G", "Ş": "S"})}

TOKEN = re.compile(r"\{[^{}]*\}|</?[a-zA-Z][^>]*>")


def job_dir(lang):
    return os.path.join(WORK, lang)


def mod_file(lang):
    return os.path.join(MODS, LANGS[lang][0], "assets", "29oct2012", "en_US.xml")


def entries(path):
    """[(pkg, element)] for every original/variation text, in file order."""
    tree = ET.parse(path)
    out = []
    for pk in tree.getroot().findall("pkg"):
        for s in pk.iter("string"):
            for e in s:
                if e.tag in ("original", "variation"):
                    out.append((pk.get("name"), s.get("key"), e.tag, e.get("index"), e))
    return tree, out


def key(t):
    return t[:4]


def esc(s):
    return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")


def unesc(s):
    return re.sub(r"\\(.)", lambda m: {"n": "\n", "r": "\r", "t": "\t", "\\": "\\"}.get(m.group(1), "\\" + m.group(1)), s)


def needs_words(text):
    return re.search(r"[A-Za-z]{2,}", TOKEN.sub("", text)) is not None


def read_tsv(path):
    d = {}
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            line = line.rstrip("\r\n")
            if not line.strip():
                continue
            m = re.match(r"(\d+)[\t ](.*)$", line)
            if not m:
                raise ValueError(f"{path}:{n}: expected '<id><tab or space><text>'")
            d[int(m.group(1))] = unesc(m.group(2))
    return d


def tokens(s):
    return collections.Counter(TOKEN.findall(s))


def problems(src, dst):
    p = []
    if tokens(src) != tokens(dst):
        a, b = tokens(src), tokens(dst)
        p.append(f"tokens differ: missing {dict(a - b)} extra {dict(b - a)}")
    if src.count("\n") != dst.count("\n"):
        p.append("newline count differs")
    if not dst.strip():
        p.append("empty")
    return p


def extract(lang):
    _, en = entries(EN)
    texts = []  # unique English texts to translate, in first-use order
    seen = set()
    have = {}
    if lang == "id":  # only the texts the Indonesian mod left in English
        _, idn = entries(mod_file(lang))
        idmap = {key(t): t[4].text or "" for t in idn}
        for t in en:  # an English text translated under one key is reused for the others
            src, dst = t[4].text or "", idmap.get(key(t), "")
            if dst and dst != src:
                have.setdefault(src, dst)
        todo = {t[4].text or "" for t in en if idmap.get(key(t)) == (t[4].text or "") and (t[4].text or "") not in have}
    for t in en:
        text = t[4].text or ""
        if t[0] in SKIP_PKGS or text in seen or not text.strip() or not needs_words(text):
            continue
        if lang == "id" and text not in todo:
            continue
        seen.add(text)
        texts.append((t[0], text))
    d = os.path.join(WORK, lang, "src")
    os.makedirs(d, exist_ok=True)
    for f in os.listdir(d):
        os.remove(os.path.join(d, f))
    ids = {}
    chunk, size, n = [], 0, 0

    def flush():
        nonlocal chunk, size, n
        if chunk:
            with open(os.path.join(d, f"{n:03d}.tsv"), "w", encoding="utf-8", newline="\n") as f:
                f.write("".join(chunk))
            n += 1
            chunk, size = [], 0

    for i, (pkg, text) in enumerate(texts):
        ids[i] = text
        line = f"{i}\t{esc(text)}\n"
        if size + len(line) > CHUNK_CHARS:
            flush()
        chunk.append(line)
        size += len(line)
    flush()
    with open(os.path.join(WORK, lang, "ids.json"), "w", encoding="utf-8") as f:
        json.dump(ids, f, ensure_ascii=False)
    if lang == "id":
        with open(os.path.join(WORK, lang, "reuse.json"), "w", encoding="utf-8") as f:
            json.dump(have, f, ensure_ascii=False)
    print(f"{lang}: {len(texts)} texts, {sum(len(t) for _, t in texts)} chars, {n} chunks -> {d}")


def refine(lang):
    """Side-by-side review chunks of an existing translation (one line per unique English text)."""
    _, en = entries(EN)
    _, cur = entries(mod_file(lang))
    curmap = {key(t): t[4].text or "" for t in cur}
    votes = collections.defaultdict(collections.Counter)
    order = []
    for t in en:
        text = t[4].text or ""
        if t[0] in SKIP_PKGS or not text.strip() or not needs_words(text):
            continue
        if text not in votes:
            order.append(text)
        votes[text][curmap.get(key(t), text)] += 1
    d = os.path.join(WORK, lang + "-refine", "src")
    os.makedirs(d, exist_ok=True)
    for f in os.listdir(d):
        os.remove(os.path.join(d, f))
    ids, chunk, size, n = {}, [], 0, 0
    for i, text in enumerate(order):
        ids[i] = text
        line = f"{i}\t{esc(text)}\t{esc(votes[text].most_common(1)[0][0])}\n"
        if size + len(line) > CHUNK_CHARS and chunk:
            with open(os.path.join(d, f"{n:03d}.tsv"), "w", encoding="utf-8", newline="\n") as f:
                f.write("".join(chunk))
            n, chunk, size = n + 1, [], 0
        chunk.append(line)
        size += len(line)
    if chunk:
        with open(os.path.join(d, f"{n:03d}.tsv"), "w", encoding="utf-8", newline="\n") as f:
            f.write("".join(chunk))
        n += 1
    with open(os.path.join(WORK, lang + "-refine", "ids.json"), "w", encoding="utf-8") as f:
        json.dump(ids, f, ensure_ascii=False)
    print(f"{lang}-refine: {len(order)} texts, {n} chunks -> {d}")


def is_refine(lang):
    return lang.endswith("-refine")


def read_src(lang, c):
    p = os.path.join(WORK, lang, "src", c + ".tsv")
    if not is_refine(lang):
        return read_tsv(p)
    d = {}
    with open(p, encoding="utf-8") as f:
        for line in f:
            i, en, _ = line.rstrip("\n").split("\t")
            d[int(i)] = unesc(en)
    return d


def chunk_names(lang):
    return sorted(f[:-4] for f in os.listdir(os.path.join(WORK, lang, "src")) if f.endswith(".tsv"))


def status(lang):
    out = os.path.join(WORK, lang, "out")
    names = chunk_names(lang)
    done = [c for c in names if os.path.exists(os.path.join(out, c + ".tsv"))]
    todo = [c for c in names if c not in done]
    print(f"{lang}: {len(done)}/{len(names)} chunks done; next: {todo[:5]}")


def check(lang, which=None):
    names = which or chunk_names(lang)
    bad = 0
    for c in names:
        srcp = os.path.join(WORK, lang, "src", c + ".tsv")
        outp = os.path.join(WORK, lang, "out", c + ".tsv")
        if not os.path.exists(outp):
            if which:
                print(f"{c}: not written")
                bad += 1
            continue
        src = read_src(lang, c)
        try:
            dst = read_tsv(outp)
        except ValueError as e:
            print(e)
            bad += 1
            continue
        for i in sorted(set(src) - set(dst)) if not is_refine(lang) else []:
            print(f"{c}: {i} missing")
            bad += 1
        for i in sorted(set(dst) - set(src)):
            print(f"{c}: {i} not in this chunk")
            bad += 1
        for i in sorted(set(src) & set(dst)):
            for p in problems(src[i], dst[i]):
                print(f"{c}: {i} {p}\n    en: {esc(src[i])}\n    tr: {esc(dst[i])}")
                bad += 1
    print(f"{lang}: {bad} problem(s) in {len(names)} chunk(s)")
    return bad


def translations(lang):
    ids = {int(k): v for k, v in json.load(open(os.path.join(WORK, lang, "ids.json"), encoding="utf-8")).items()}
    tr = {}
    out = os.path.join(WORK, lang, "out")
    for c in chunk_names(lang):
        p = os.path.join(out, c + ".tsv")
        if os.path.exists(p):
            for i, text in read_tsv(p).items():
                if i in ids and not problems(ids[i], text):
                    tr[ids[i]] = text
    return ids, tr


def build(lang):
    ids, tr = translations(lang)
    fix = FONT_FIX.get(lang)
    if lang == "id":
        tree, items = entries(mod_file(lang))
        _, en = entries(EN)
        enmap = {key(t): t[4].text or "" for t in en}
        tr.update(json.load(open(os.path.join(WORK, lang, "reuse.json"), encoding="utf-8")))
        n = 0
        for t in items:
            src = enmap.get(key(t))
            if src is not None and (t[4].text or "") == src and src in tr:
                t[4].text = tr[src]
                n += 1
        if os.path.isdir(os.path.join(WORK, "id-refine", "src")):  # reviewed lines replace every use
            _, better = translations("id-refine")
            r = 0
            for t in items:
                src = enmap.get(key(t))
                if src in better and t[4].text != better[src]:
                    t[4].text = better[src]
                    r += 1
            print(f"id-refine: {len(better)} improved texts, {r} entries changed")
    else:
        tree, items = entries(EN)
        n = 0
        for t in items:
            src = t[4].text or ""
            if src in tr:
                t[4].text = tr[src].translate(fix) if fix else tr[src]
                n += 1
    path = mod_file(lang)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tree.write(path, encoding="UTF-8", xml_declaration=True)
    flash = os.path.join(ROOT, "..", "EmpiresAlliesFlash", "rte-patch", "mods")
    if os.path.isdir(flash):  # the Flash app's copy of the mods
        copy = os.path.join(flash, os.path.relpath(path, MODS))
        os.makedirs(os.path.dirname(copy), exist_ok=True)
        shutil.copyfile(path, copy)
    print(f"{lang}: {len(tr)}/{len(ids)} unique texts translated, {n} entries replaced -> {path}")


def audit(lang):
    _, en = entries(EN)
    _, tr = entries(mod_file(lang))
    enmap = {key(t): t[4].text or "" for t in en}
    bad = 0
    for t in tr:
        src, dst = enmap.get(key(t)), t[4].text or ""
        if src is None:
            continue
        for p in problems(src, dst) if src.strip() else []:
            bad += 1
            if bad <= 60:
                print(f"{t[0]}/{t[1]}/{t[2]}{t[3] or ''}: {p}\n    en: {esc(src)}\n    tr: {esc(dst)}")
    print(f"{lang}: {bad} problem(s)")


if __name__ == "__main__":
    cmd, lang = sys.argv[1], sys.argv[2]
    if lang not in LANGS and not (is_refine(lang) and lang[:-7] in LANGS):
        sys.exit(f"unknown language {lang}; one of {', '.join(LANGS)}")
    {"extract": lambda: extract(lang), "status": lambda: status(lang), "build": lambda: build(lang),
     "audit": lambda: audit(lang), "refine": lambda: refine(lang), "check": lambda: check(lang, sys.argv[3:] or None)}[cmd]()
