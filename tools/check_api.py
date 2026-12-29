"""Lists Android methods, fields and classes the app uses that are newer than a given API level.
usage: python3 tools/check_api.py CLASSES_DIR ANDROID_SDK/platforms/android-30/data/api-versions.xml 28"""
import re, subprocess, sys, glob, os, xml.etree.ElementTree as ET
classes, versions, low = sys.argv[1], sys.argv[2], int(sys.argv[3])
api = {}
for c in ET.parse(versions).getroot().iter('class'):
    base = int(c.get('since', 1))
    api[c.get('name')] = (base, {m.get('name'): int(m.get('since', base)) for m in c if m.tag in ('method', 'field')}, [m.get('name') for m in c if m.tag in ('extends', 'implements')])
def since(cls, member):
    if cls not in api: return 0
    base, members, up = api[cls]
    if member in members: return members[member]
    return next((s for s in (since(u, member) for u in up) if s), 0)
bad = set()
files = glob.glob(classes + '/**/*.class', recursive=True)
out = subprocess.run([os.environ.get('JAVA_HOME', '') + '/bin/javap' if os.environ.get('JAVA_HOME') else 'javap', '-v', '-p', *files], capture_output=True, text=True).stdout
me = ''
for line in out.splitlines():
    m = re.match(r'Classfile .*/([^/]+)\.class', line)
    if m: me = m[1]
    m = re.search(r'= (?:Interface)?(Methodref|Fieldref)\s+\S+\s+// (\S+?)\."?([^":]+)"?:(\S+)', line)
    if m and m[2].startswith('android/'):
        s = since(m[2].replace('$', '$'), m[3] + m[4] if m[1] == 'Methodref' else m[3])
        if s > low: bad.add((s, me, m[2] + '.' + m[3]))
    m = re.search(r'= Class\s+\S+\s+// (android/\S+)', line)
    if m and api.get(m[1], (0,))[0] > low: bad.add((api[m[1]][0], me, m[1]))
for b in sorted(bad): print('API %d  in %s: %s' % b)
print(len(files), 'classes checked,', len(bad), 'newer than API', low)
