"""Makes tools/tvs.json and SUPPORTED-TVS.md from the device catalog of dumbtv (MIT):
    git clone https://github.com/humblemuzzu/dumbtv && python3 tools/make_tvs.py dumbtv COMMIT"""
import glob, json, os, re, sys
src, commit = sys.argv[1], sys.argv[2]
BASE = 'https://github.com/humblemuzzu/dumbtv/blob/' + commit + '/catalog/devices/'
def parse(path):
    d, key = {}, None
    for line in open(path):
        line = line.rstrip()
        m = re.match(r'([a-z_]+):\s*(.*)$', line)
        if m:
            key, v = m[1], m[2]
            d[key] = '' if v in ('>-', '>', '|', '|-') else [] if v == '' else v
            if isinstance(d[key], str) and v[:1] == '"': d[key] = json.loads(v[:v.rindex('"') + 1])
        elif key and line.startswith('  ') and not line.strip().startswith('#'):
            t = line.strip()
            if isinstance(d[key], list):
                if t.startswith('- ') and line.startswith('  - '): d[key].append(t[2:].strip('"'))
            else: d[key] = (d[key] + ' ' + t).strip().strip('"')
    return d
out = [dict(id='author', title='TCL 65Q550F Fire TV (AFTDEC012E)', fw='Fire OS 8.1.8.6, RS8186/3975 (Android 11)', os='Fire OS 8', level='full', by=[],
            menu='Settings > My Fire TV > About > press the TV\'s name 7 times, then back > Developer Options > ADB Debugging: ON', ip='Settings > My Fire TV > About > Network', url='', models='')]
for f in sorted(glob.glob(src + '/catalog/devices/*.yaml')):
    d = parse(f); name = os.path.basename(f)
    if name.startswith('_'): continue
    fw, title = d.get('tested_on') or '', d.get('title') or name
    fire = d['platform'] == 'fireos'
    if not fire: system = 'Google TV / Android TV'
    elif re.search(r'NS6\d{3}|Fire OS 6', fw): system = 'Fire OS 6'
    elif re.search(r'PS7\d{3}|Fire OS 7', fw): system = 'Fire OS 7'
    elif re.search(r'RS8\d{3}|Fire OS 8', fw): system = 'Fire OS 8'
    elif 'Android 14' in fw or 'Fire OS 14' in fw: system = 'Fire OS 14'
    else: system = 'Fire OS'
    status = d.get('status', '')
    level = 'no' if system == 'Fire OS 6' or 'cannot be reached' in title else 'hand' if not fire else 'likely' if status == 'tested' else 'maybe'
    out.append(dict(id=d.get('id', name[:-5]), title=title, fw=fw, os=system, level=level, by=[c for c in d.get('contributors') or [] if isinstance(c, str)],
                    menu=d.get('developer_mode') or '', ip=d.get('ip_location') or '', url=BASE + name, models=' '.join(d.get('models') or [])))
here = os.path.dirname(os.path.abspath(__file__))
json.dump(out, open(here + '/tvs.json', 'w'), ensure_ascii=False, indent=0)
NAMES = dict(full='Tested with Jarvis TV', likely='Should work', maybe='Might work', hand='By hand', no='Does not work')
WHAT = dict(full="Every feature in this project was made and run on this TV.",
    likely="Not tried with Jarvis TV yet. Somebody replaced the home screen on this model with dumbtv, whose HOME-button method Jarvis TV uses.",
    maybe="Not tried with Jarvis TV yet. dumbtv's report for this model is only partly confirmed.",
    hand="Not tried with Jarvis TV yet. The app can be opened from its icon; the HOME button needs the by-hand steps in [dumbtv's guide](https://github.com/humblemuzzu/dumbtv/blob/" + commit + "/docs/OTHER-TVS.md#android-tv-and-google-tv).",
    no="Fire OS 6 is older than this app allows, or the TV refuses the connection. [dumbtv](https://github.com/humblemuzzu/dumbtv) has its own home screen for Fire OS 6.")
esc = lambda s: s.replace('|', '\\|').replace('\n', ' ')
md = ['# Supported TVs and firmware', '', "Only one TV has been tested with Jarvis TV itself. The rest of this list comes from **[dumbtv](https://github.com/humblemuzzu/dumbtv)** (MIT), "
      "whose community worked out how to replace the home screen on each model. Every model links to its report, with the steps and quirks for that TV, and names the people who tested it. "
      "Please thank them, and send new unlock reports to dumbtv.", '',
      'A firmware update can change any of this. Check your version in **Settings > My Fire TV > About** (or **Device & Software > About**).', '']
for level in ('full', 'likely', 'maybe', 'hand', 'no'):
    rows = [t for t in out if t['level'] == level]
    md += ['## %s (%d)' % (NAMES[level], len(rows)), '', WHAT[level], '', '| TV | System | Firmware tested | Unlocked by |', '|---|---|---|---|']
    md += ['| %s | %s | %s | %s |' % ('[%s](%s)' % (esc(t['title']), t['url']) if t['url'] else esc(t['title']), t['os'], esc(t['fw']) or '-',
           ', '.join('[%s](https://github.com/%s)' % (b, b) for b in t['by']) or ('this project' if level == 'full' else 'dumbtv')) for t in rows] + ['']
md += ['## TVs that cannot run it', '', 'Samsung (Tizen), LG (webOS), Roku TV, Hisense VIDAA, Vizio SmartCast, Panasonic My Home Screen, Philips Saphi and Fire OS 5 do not let their owner install a home screen. '
       'Plugging a Fire TV or Google TV stick from the lists above into one of them is the way around it. Details: [dumbtv, which TVs this works on](https://github.com/humblemuzzu/dumbtv/blob/' + commit + '/docs/OTHER-TVS.md).', '']
open(os.path.dirname(here) + '/SUPPORTED-TVS.md', 'w').write('\n'.join(md))
print({l: sum(t['level'] == l for t in out) for l in NAMES}, len(out), 'reports;', sum(not t['menu'] for t in out), 'without a menu path')
