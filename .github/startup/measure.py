"""Compares the cold start of two versions, installed next to each other: every start of the one is followed by a start of the other"""
import os, queue, random, re, sqlite3, statistics as st, subprocess, sys, threading, time

A, B = os.environ['VARIANTS'].split()
PAIRS = int(os.environ.get('PAIRS', 32))
MAIN = 'bg.znestorov.sofbus24.main'
PKG = {A: MAIN, B: MAIN + '.two'}
os.makedirs('device-out', exist_ok=True)


def adb(*args, check=True):
    p = subprocess.run(['adb', *args], capture_output=True, timeout=300)
    if check and p.returncode:
        sys.exit('ERROR: adb %s: %s' % (args, (p.stderr + p.stdout).decode()[:500]))
    return p.stdout


def sh(command, check=False):
    return adb('shell', command, check=check).decode(errors='replace')


lines = queue.Queue()


def read_log():
    p = subprocess.Popen(['adb', 'logcat', '-v', 'epoch', '-T', '1', '-s', 'ActivityTaskManager:I', 'STARTED:I'], stdout=subprocess.PIPE)
    for line in p.stdout:
        lines.put(line.decode(errors='replace'))


def start(name, parts=None):
    """Milliseconds from the tap to the first frame of the home screen"""
    for package in PKG.values():
        sh('am force-stop ' + package)
    time.sleep(1)
    while not lines.empty():
        lines.get()
    sh('am start -n %s/%s.HomeScreenSelect' % (PKG[name], MAIN), check=True)
    began, end = None, time.time() + 30
    while time.time() < end:
        try:
            line = lines.get(timeout=1)
        except queue.Empty:
            continue
        m = re.match(r'\s*(\d+\.\d+)', line)
        if not m:
            continue
        if 'START u0' in line and 'cmp=%s/' % PKG[name] in line and 'HomeScreenSelect' in line and began is None:
            began = float(m.group(1))
        part = re.search(r'STARTED *: (\w+) ([\d.]+)', line)
        if part and parts is not None:
            parts.setdefault(part.group(1), []).append(float(part.group(2)))
        if re.search(r'STARTED *: home', line) and began:
            took = (float(m.group(1)) - began) * 1000
            time.sleep(1.2)
            return took
    sys.exit('ERROR: %s has not started' % name)


for name in A, B:
    adb('install', '-r', 'apk/%s.apk' % name)
adb('root'); time.sleep(3); adb('wait-for-device')
db = sqlite3.connect('favourites.db')
db.execute('CREATE TABLE favourites (id INTEGER PRIMARY KEY, name TEXT NOT NULL, latitude TEXT NOT NULL, longitude TEXT NOT NULL, codeo TEXT NOT NULL, date_added TEXT NOT NULL, date_last_access TEXT NOT NULL, usage_count INTEGER NOT NULL, position INTEGER NOT NULL)')
for i, stop in enumerate(['1287', '0012', '6824', '1288', '2327', '0764', '0001', '0400', '1000', '1700']):
    db.execute('INSERT INTO favourites VALUES (?,?,?,?,?,?,?,?,?)', (int(stop), 'ЛЮБИМА %s' % stop, '42.7', '23.3', '', '', '', 0, i + 1))
db.execute('PRAGMA user_version = 3')
db.commit()
open('home_screen.xml', 'w').write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <int name=\"user_choice\" value=\"0\" />\n</map>\n")
adb('push', 'favourites.db', 'home_screen.xml', '/data/local/tmp/')
threading.Thread(target=read_log, daemon=True).start()
for name, package in PKG.items():
    sh('D=/data/data/{0}; mkdir -p $D/shared_prefs $D/databases; cp /data/local/tmp/home_screen.xml $D/shared_prefs/; cp /data/local/tmp/favourites.db $D/databases/; '
       'U=$(stat -c %u $D); chown -R $U:$U $D/shared_prefs $D/databases; restorecon -R $D; for p in FINE COARSE; do pm grant {0} android.permission.ACCESS_${{p}}_LOCATION; done'.format(package))
    # The first start copies the database and looks for updates
    start(name)
    time.sleep(12)
    open('device-out/%s.png' % name, 'wb').write(adb('exec-out', 'screencap', '-p'))
for _ in range(4):
    start(A), start(B)

times, parts = {A: [], B: []}, {}
for i in range(PAIRS):
    for name in (A, B) if i % 2 == 0 else (B, A):
        times[name].append(start(name, parts if name == B else None))
open('device-out/times.txt', 'w').write('%s\n%s\n' % (times[A], times[B]))
differences = [b - a for a, b in zip(times[A], times[B])]
random.seed(1)
middles = sorted(st.median(random.choices(differences, k=len(differences))) for _ in range(5000))
print('RESULT %s %.0f ms, %s %.0f ms, difference %+.0f ms (95%%: %+.0f to %+.0f), n=%d pairs' % (
    A, st.median(times[A]), B, st.median(times[B]), st.median(differences), middles[125], middles[4875], PAIRS))
for part, took in parts.items():
    print('RESULT part %s: median %.1f ms, middle half %s' % (part, st.median(took), ['%.1f' % q for q in st.quantiles(took, n=4)]))
