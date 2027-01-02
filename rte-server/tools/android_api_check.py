"""Check that compiled classes only use JDK APIs that exist on a given Android API level.

usage: python3 android_api_check.py <classes_dir> <android.jar>
Scans `javap -c -p` of every class for references to java.*/javax.* methods/fields/classes
and reports those missing from android.jar (also lists the API level jar used).
"""
import os, re, subprocess, sys, zipfile, collections

classes_dir, android_jar = sys.argv[1], sys.argv[2]
files = [os.path.join(r, f) for r, _, fs in os.walk(classes_dir) for f in fs if f.endswith('.class')]
refs = collections.defaultdict(set)
pat = re.compile(r'// (Method|InterfaceMethod|Field|class) ((?:java|javax)/[\w/$]+)(?:\.([\w<>$"]+):(\S+))?')
for i in range(0, len(files), 200):
    out = subprocess.run(['javap', '-c', '-p'] + files[i:i + 200], capture_output=True, text=True).stdout
    for kind, cls, name, desc in pat.findall(out):
        refs[cls].add((kind, name.strip('"'), desc))

z = zipfile.ZipFile(android_jar)
names = set(z.namelist())
missing = []
cache = {}
def members(cls):
    if cls in cache: return cache[cls]
    tmp = os.path.join('/tmp/apichk_cls', os.path.basename(os.path.dirname(os.path.abspath(android_jar))), cls + '.class')
    if not os.path.exists(tmp):
        os.makedirs(os.path.dirname(tmp), exist_ok=True)
        open(tmp, 'wb').write(z.read(cls + '.class'))
    p = subprocess.run(['javap', '-p', '-s', tmp], capture_output=True, text=True)
    txt = p.stdout
    ms = set()
    lines = txt.splitlines()
    for j, l in enumerate(lines):
        m = re.search(r'descriptor: (\S+)', l)
        if m and j > 0:
            decl = lines[j - 1]
            nm = re.search(r'([\w$<>]+)\(', decl)
            if nm:
                ms.add((nm.group(1) if nm.group(1) != cls.split('/')[-1].split('$')[-1] else '<init>', m.group(1)))
            else:
                fm = re.search(r'([\w$]+);\s*$', decl)
                if fm: ms.add((fm.group(1), m.group(1)))
    # supertypes
    sup = re.search(r'(?:class|interface) \S+(?: extends ([\w.$<>, ?]+?))?(?: implements ([\w.$<>, ?]+))? ?\{', txt)
    supers = []
    if sup:
        for g in sup.groups():
            if g:
                supers += [s.strip().split('<')[0].replace('.', '/') for s in re.split(r',(?![^<]*>)', g)]
    cache[cls] = (ms, supers)
    return cache[cls]

def has(cls, name, desc, depth=0):
    if cls + '.class' not in names or depth > 8:
        return False
    ms, supers = members(cls)
    if (name, desc) in ms:
        return True
    return any(has(s, name, desc, depth + 1) for s in supers + (['java/lang/Object'] if cls != 'java/lang/Object' else []))

for cls, items in sorted(refs.items()):
    if cls + '.class' not in names:
        missing.append(f'class {cls}')
        continue
    for kind, name, desc in sorted(items):
        if kind == 'class' or not name:
            continue
        if not has(cls, name, desc):
            missing.append(f'{kind} {cls}.{name}{desc}')
print(f'{len(files)} classes scanned against {android_jar}')
print('\n'.join(missing) if missing else 'OK: no missing APIs')
