"""Drives the application on the emulator, one adb call after the other"""
import hashlib, os, re, sqlite3, subprocess, sys, time, urllib.request
PKG = 'bg.znestorov.sofbus24.main'
DATA = '/data/data/' + PKG
OUT = 'device-out'
TOOLS = os.environ.get('ANDROID_HOME', '/usr/local/lib/android/sdk')
os.makedirs(OUT, exist_ok=True)


def run(*args, timeout=90, binary=False, check=False):
    result = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
    if check and result.returncode:
        sys.exit('ERROR: %s: %s' % (args, result.stdout.decode(errors='replace')))
    return result.stdout if binary else result.stdout.decode(errors='replace')


def adb(*args, **more):
    return run(TOOLS + '/platform-tools/adb', *args, **more)


def sh(command, **more):
    return adb('shell', command, **more)


def say(*parts):
    print('[%4d]' % time.monotonic(), *parts, flush=True)


SDK = int(sh('getprop ro.build.version.sdk').strip())


def network(**values):
    """rtt in milliseconds, mbit, version of the online database"""
    urllib.request.urlopen('http://127.0.0.1:8440/?' + '&'.join('%s=%s' % v for v in values.items())).read()


def sign(variants):
    """Each APK is built in its own job, so sign all of them with the same key"""
    if not os.path.exists('key'):
        run('keytool', '-genkeypair', '-keystore', 'key', '-storepass', 'android', '-alias', 'a', '-keyalg', 'RSA', '-dname', 'CN=test', check=True)
    tools = sorted(os.listdir(TOOLS + '/build-tools'), key=lambda v: [int(n) for n in re.findall(r'\d+', v)])[-1]
    for variant in variants:
        run('%s/build-tools/%s/apksigner' % (TOOLS, tools), 'sign', '--ks', 'key', '--ks-pass', 'pass:android', 'apk/%s.apk' % variant, check=True)
        print('SIGNED', variant, re.findall('SHA-256 digest: (.{12})', run('%s/build-tools/%s/apksigner' % (TOOLS, tools), 'verify', '--print-certs', 'apk/%s.apk' % variant))[:1])


def md5(path):
    return hashlib.md5(open(path, 'rb').read()).hexdigest()


def install(variant):
    path = 'apk/%s.apk' % variant
    for _ in range(3):
        answer = adb('install', '-r', path)
        if 'Success' in answer:
            break
        say('install of', variant, 'failed:', answer.strip()[-400:])
        time.sleep(3)
    # Is it really this one?
    installed = sh('md5sum $(pm path %s | cut -d: -f2)' % PKG).split(' ')[0].strip()
    if installed != md5(path):
        sys.exit('ERROR: %s is not installed: %s' % (variant, installed))
    # A used phone has compiled the application, and the results have less noise
    sh('cmd package compile -m speed -f ' + PKG)


def root():
    adb('root')
    time.sleep(2)
    adb('wait-for-device')
    time.sleep(1)
    if sh('id -u').strip() != '0':
        sys.exit('ERROR: no root')


def write(path, content):
    """A file of the stopped application"""
    with open('push.tmp', 'wb') as f:
        f.write(content)
    adb('push', 'push.tmp', '/data/local/tmp/push.tmp')
    full = DATA + '/' + path
    print(sh('mkdir -p $(dirname {0}); cp /data/local/tmp/push.tmp {0}; chown -R $(stat -c %u:%g {1}) $(dirname {0}); restorecon -R $(dirname {0})'.format(full, DATA)), end='')


def preferences(name, *values):
    write('shared_prefs/%s.xml' % name, ("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n%s\n</map>\n" % '\n'.join(values)).encode())


def favourites(stops):
    if os.path.exists('favourites.db'):
        os.remove('favourites.db')
    db = sqlite3.connect('favourites.db')
    db.execute('CREATE TABLE favourites (id INTEGER PRIMARY KEY, name TEXT NOT NULL, latitude TEXT NOT NULL, longitude TEXT NOT NULL, codeo TEXT NOT NULL, date_added TEXT NOT NULL, date_last_access TEXT NOT NULL, usage_count INTEGER NOT NULL, position INTEGER NOT NULL)')
    for i, stop in enumerate(stops):
        db.execute('INSERT INTO favourites VALUES (?,?,?,?,?,?,?,?,?)', (int(stop), 'ЛЮБИМА %s' % stop, '42.7', '23.3', '', '', '', 0, i + 1))
    db.execute('PRAGMA user_version = 3')
    db.commit()
    db.close()
    sh('rm -f %s/databases/favourites.db*' % DATA)
    write('databases/favourites.db', open('favourites.db', 'rb').read())


def updates(checked):
    today = time.strftime('%d.%m.%Y')
    preferences('application_update', *(['<string name="app_last_check">%s</string>' % today, '<string name="db_last_successful_check">%s</string>' % today] if checked else []))


def stop():
    sh('am force-stop ' + PKG)


def device_time():
    # %N needs a newer toybox than the oldest images have, so it is only cut
    return sh('date +%s.%N').strip()[:14]


def log(since):
    """The marks and the opened screens as [(seconds, text)]"""
    lines = []
    for line in adb('logcat', '-d', '-v', 'epoch', '-T', since, '-s', 'PERF:I', 'ActivityTaskManager:I', 'ActivityManager:I').splitlines():
        match = re.match(r'\s*([0-9]+\.[0-9]+)\s+\d+\s+\d+ \w (\w+)\s*: (.*)', line)
        if match and (match.group(2) == 'PERF' or re.search('Displayed|START u0', match.group(3))):
            lines.append((float(match.group(1)), match.group(3)))
    return lines


def wait_log(since, pattern, seconds=20, count=1):
    end = time.monotonic() + seconds
    while True:
        lines = log(since)
        if sum(1 for _, text in lines if re.search(pattern, text)) >= count:
            return lines
        if time.monotonic() > end:
            return None
        time.sleep(0.25)


def screen():
    for _ in range(4):
        sh('rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml')
        ui = sh('cat /data/local/tmp/ui.xml')
        if '<hierarchy' in ui:
            return ui
        time.sleep(1)
    return ''


def nodes(ui, pattern):
    found = []
    for node in re.findall('<node [^>]*>', ui):
        if re.search(pattern, node):
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', node).groups())
            found.append(((x1 + x2) // 2, (y1 + y2) // 2, node))
    return found


def shot(name):
    open('%s/%s.png' % (OUT, name), 'wb').write(adb('exec-out', 'screencap', '-p', binary=True))


def find(pattern, name, seconds=15):
    """Waits for something on the screen. The measurement must not continue without it"""
    end = time.monotonic() + seconds
    while True:
        ui = screen()
        found = nodes(ui, pattern)
        if found:
            return found
        if time.monotonic() > end:
            shot('missing-' + name)
            open('%s/missing-%s.xml' % (OUT, name), 'w').write(ui)
            open('%s/missing-%s.log' % (OUT, name), 'w').write(adb('logcat', '-d'))
            sys.exit('ERROR: not on the screen: %s (%s)' % (name, pattern))
        time.sleep(0.5)


def tap(point):
    sh('input tap %d %d' % (point[0], point[1]))


def back():
    sh('input keyevent 4')


def swipe(x1, y1, x2, y2, ms):
    sh('input swipe %d %d %d %d %d' % (x1, y1, x2, y2, ms))


def pid():
    return sh('pidof ' + PKG).strip()


def frames():
    """The work of the main thread for each frame in milliseconds"""
    result, columns = [], None
    for line in sh('dumpsys gfxinfo %s framestats' % PKG).splitlines():
        if line.startswith('Flags,'):
            columns = line.strip().strip(',').split(',')
        elif columns and re.match(r'\d+,', line):
            values = dict(zip(columns, map(int, line.strip().strip(',').split(','))))
            if values['Flags'] == 0 and values.get('SyncQueued') and values.get('HandleInputStart'):
                result.append((values['HandleInputStart'], (values['SyncQueued'] - values['HandleInputStart']) / 1e6))
    return [ms for _, ms in sorted(set(result))]


def reset_frames():
    sh('dumpsys gfxinfo %s reset' % PKG)


def start_app():
    stop()
    time.sleep(0.7)
    since = device_time()
    sh('am start -n %s/.HomeScreenSelect' % PKG)
    # The system doesn't always write that the screen is displayed, but its rows are always there
    if not wait_log(since, '^row-favourites', 40):
        shot('missing-home')
        sys.exit('ERROR: the application is not opened')
    # The rows are ready before the screen is visible, and an earlier tap is lost
    wait_log(since, r'Displayed .*\.Sofbus24[ :]', 6)
    time.sleep(0.3)
    return since


def setup(variant, stops=('1287', '0012', '6824', '1288', '2327', '0764', '0001', '0400', '1000', '1700')):
    install(variant)
    root()
    for permission in ('ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION'):
        sh('pm grant %s android.permission.%s' % (PKG, permission))
    sh('logcat -G 16M; settings put secure location_mode 3')
    stop()
    preferences('home_screen', '<int name="user_choice" value="0" />')
    updates(True)
    favourites(stops)
    # The first start copies the database
    start_app()
    time.sleep(5)
    find(r'favourites_item_bar"', 'favourites')
    shot('home')


def tab(number, title):
    """Opens one of the three tabs of the home screen and checks its title"""
    for _ in range(4):
        tap((180 + 360 * number, 252))
        time.sleep(1.2)
        if nodes(screen(), 'text="%s"[^>]*action_bar_subtitle' % title):
            return
    shot('missing-tab-%d' % number)
    sys.exit('ERROR: the tab %s is not opened' % title)
