"""Puts the TV list and the app's address and checksum into setup.html: python3 tools/build_setup.py [APK]"""
import hashlib, json, os, sys
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
apk = sys.argv[1] if len(sys.argv) > 1 else root + '/app/build/jarvis-tv.apk'
v = open(root + '/VERSION').read().strip()
s = open(root + '/tools/setup.template.html').read()
tvs = json.dumps(json.load(open(root + '/tools/tvs.json')), ensure_ascii=False, separators=(',', ':')).replace('<', '\\u003c')
for mark, new in (("/*TVS*/[]", tvs), ("/*APK*/{ url: '', sha: '' }", json.dumps(dict(url='https://github.com/vneculcea/jarvis-tv/releases/download/v%s/jarvis-tv.apk' % v, sha=hashlib.sha256(open(apk, 'rb').read()).hexdigest())))):
    assert s.count(mark) == 1, mark; s = s.replace(mark, new)
open(root + '/setup.html', 'w').write(s); print('setup.html', len(s) // 1024, 'KB for version', v)
