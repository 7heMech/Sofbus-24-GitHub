"""Drives the application as a user does and saves screenshots. A step that did not happen is an error."""
import os, re, shutil, sqlite3, subprocess, sys, time, traceback
import xml.etree.ElementTree as ET

PKG = 'bg.znestorov.sofbus24.main'
DATA = '/data/data/' + PKG
DB = DATA + '/databases/sofbus24.db'
OUT = 'device-out'
API = int(os.environ['API'])
os.makedirs(OUT, exist_ok=True)
PREFIX = 'before-' if os.environ['GROUP'].startswith('before') else ''


def adb(*args, check=False, timeout=90, binary=False):
    p = subprocess.run(['adb', *args], capture_output=True, timeout=timeout)
    if check and p.returncode:
        raise AssertionError('adb %s: %s' % (args, p.stderr.decode()))
    return p.stdout if binary else p.stdout.decode(errors='replace')


def sh(command, **kw):
    return adb('shell', command, **kw)


def shot(name):
    with open('%s/%s%s.png' % (OUT, PREFIX, name), 'wb') as f:
        f.write(adb('exec-out', 'screencap', '-p', binary=True))


def nodes():
    for _ in range(6):
        sh('rm -f /sdcard/w.xml; uiautomator dump /sdcard/w.xml')
        text = adb('exec-out', 'cat', '/sdcard/w.xml')
        if text.startswith('<?xml'):
            return [dict(n.attrib) for n in ET.fromstring(text).iter('node')]
        time.sleep(1)
    return []


def matches(n, text, id):
    return (text is None or text.lower() == n['text'].lower()) and (id is None or n['resource-id'].endswith('/' + id))


def find(text=None, id=None, wait=20):
    end = time.time() + wait
    while True:
        seen = nodes()
        for n in seen:
            if matches(n, text, id):
                return n
        if time.time() > end:
            raise AssertionError('not on the screen: %s %s, but %s' % (text, id, [n['text'] or n['content-desc'] for n in seen if n['text'] or n['content-desc']]))
        time.sleep(0.5)


def missing(text=None, id=None):
    assert not any(matches(n, text, id) for n in nodes()), 'is on the screen: %s %s' % (text, id)


def tap(text=None, id=None, wait=20):
    n = find(text, id, wait)
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', n['bounds']))
    sh('input tap %d %d' % ((x1 + x2) // 2, (y1 + y2) // 2))
    time.sleep(0.7)


def activity():
    m = re.search(r'(?:topResumedActivity|mResumedActivity|ResumedActivity)[=:] *ActivityRecord\{\S+ \S+ (\S+)', sh('dumpsys activity activities'))
    return m.group(1) if m else ''


def wait_activity(name, wait=25):
    end = time.time() + wait
    while time.time() < end:
        current = activity()
        if current == PKG + '/.' + name:
            return time.sleep(1.5)
        time.sleep(0.3)
    shot('wrong-' + name)
    raise AssertionError('%s is not opened, but %s' % (name, activity()))


def wait_closed(wait=15):
    end = time.time() + wait
    while time.time() < end:
        if PKG not in activity():
            return
        time.sleep(0.3)
    raise AssertionError('still open: ' + activity())


def stop():
    sh('am force-stop ' + PKG)
    time.sleep(1)


def start():
    sh('am start -n %s/.HomeScreenSelect -a android.intent.action.MAIN -c android.intent.category.LAUNCHER' % PKG)


def write(path, text, mode='w'):
    with open('tmp-file', mode) as f:
        f.write(text)
    adb('push', 'tmp-file', '/data/local/tmp/f', check=True)
    sh('mkdir -p $(dirname {0}); cp /data/local/tmp/f {0}; U=$(stat -c %u {1}); for D in shared_prefs databases files; do chown -R $U:$U {1}/$D 2>/dev/null; done; restorecon -R {1}'.format(path, DATA))


def prefs(theme='sofbusThemeLight', language='bg'):
    write(DATA + '/shared_prefs/%s_preferences.xml' % PKG,
          "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <string name=\"sofbusTheme\">%s</string>\n    <string name=\"appLanguage\">%s</string>\n</map>\n" % (theme, language))


def home(choice):
    write(DATA + '/shared_prefs/home_screen.xml', "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <int name=\"user_choice\" value=\"%d\" />\n</map>\n" % choice)


def record(name, action, seconds=6):
    """A video of the action"""
    p = subprocess.Popen(['adb', 'shell', 'screenrecord --bit-rate 12000000 --size 540x1170 --time-limit %d /sdcard/v.mp4' % seconds])
    time.sleep(1.5)
    action()
    name = PREFIX + name
    p.wait(timeout=60)
    time.sleep(1)
    adb('pull', '/sdcard/v.mp4', '%s/%s.mp4' % (OUT, name), check=True)


def open_menu():
    # The icon in the corner of the action bar
    seen = nodes()
    for n in seen:
        if n['content-desc'] in ('Отвори навигационен панел', 'Open navigation drawer') or n['resource-id'] in ('android:id/up', 'android:id/home'):
            x1, y1, x2, y2 = map(int, re.findall(r'\d+', n['bounds']))
            sh('input tap %d %d' % ((x1 + x2) // 2, (y1 + y2) // 2))
            return time.sleep(1.5)
    raise AssertionError('no menu icon: %s' % [(n['content-desc'], n['resource-id']) for n in seen])


def question():
    sh('pm clear ' + PKG)
    start()
    find('Стандартен')
    find('Карта')
    find('Коли на СКГТ')
    missing(id='sofbus24_loading')
    missing(id='sofbus24_home_screen_select_btn')
    time.sleep(1)
    shot('question')
    tap('Стандартен')
    shot('question-answered')
    record('question-to-home', lambda: tap(id='sofbus24_home_screen_select_btn'), 9)
    wait_activity('Sofbus24')
    shot('home-first')
    stop()
    start()
    wait_activity('Sofbus24')


def question_other_answers():
    for text, name in ('Коли на СКГТ', 'DroidTrans'), ('Карта', 'ClosestStationsMap'):
        sh('pm clear ' + PKG)
        grant()
        start()
        tap(text)
        tap(id='sofbus24_home_screen_select_btn')
        wait_activity(name)


def grant():
    for p in ('ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION'):
        sh('pm grant %s android.permission.%s' % (PKG, p))


def no_google_services():
    sh('pm clear ' + PKG)
    sh('pm disable-user --user 0 com.google.android.gms', check=True)
    try:
        assert 'com.google.android.gms' in sh('pm list packages -d')
        time.sleep(3)
        start()
        tap('Карта')
        tap(id='sofbus24_home_screen_select_btn')
        find('По-късно')
        shot('no-google-question')
        tap('По-късно')
        tap('Стандартен')
        tap(id='sofbus24_home_screen_select_btn')
        wait_activity('Sofbus24')
        open_menu()
        tap('Карта')
        find('По-късно')
        shot('no-google-menu')
        assert activity().endswith('.Sofbus24')
    finally:
        sh('pm enable com.google.android.gms')
        time.sleep(10)


def light_and_dark():
    for name in 'light', 'dark':
        stop()
        home(0)
        prefs('sofbusTheme' + name.title())
        record('start-' + name, start)
        wait_activity('Sofbus24')
        shot('home-' + name)


def language_and_theme():
    stop()
    home(0)
    prefs()
    start()
    wait_activity('Sofbus24')
    open_menu()
    tap('Настройки')
    wait_activity('Preferences')
    tap('Език')
    tap('English')
    tap('Тема')
    tap('Тъмна (сива)')
    sh('input keyevent BACK')
    find('Да')
    record('restart-language-dark', lambda: tap('Да'), 9)
    wait_activity('Sofbus24')
    shot('home-english-dark')
    open_menu()
    find('Standard')
    find('SKGT vehicles')
    shot('menu-english-dark')
    tap('Options' if any(n['text'] == 'Options' for n in nodes()) else 'Settings')
    wait_activity('Preferences')
    tap('Theme')
    tap('Light')
    tap('Language')
    tap('Български')
    sh('input keyevent BACK')
    tap('Yes')
    wait_activity('Sofbus24')
    open_menu()
    find('Стандартен')
    shot('menu-bulgarian-light')


def tap_droidtrans():
    for n in nodes():
        if n['content-desc'] == 'Коли на СКГТ' or n['resource-id'].endswith('/action_droidtrans'):
            x1, y1, x2, y2 = map(int, re.findall(r'\d+', n['bounds']))
            sh('input tap %d %d' % ((x1 + x2) // 2, (y1 + y2) // 2))
            break
    else:
        raise AssertionError('no button for DroidTrans: %s' % [n['content-desc'] for n in nodes()])
    wait_activity('DroidTrans')
    time.sleep(3)


def pid():
    return sh('pidof ' + PKG).strip()


def change_home_screen():
    """The old vehicles are already loaded once, and the application is not closed in the meantime"""
    stop()
    home(0)
    prefs()
    grant()
    start()
    wait_activity('Sofbus24')
    process = pid()
    tap_droidtrans()
    shot('droidtrans-old')
    sh('input keyevent BACK')
    wait_activity('Sofbus24')
    # An update of the database, as if it is just downloaded: each bus has a star
    shutil.copy('sofbus24/src/main/assets/sofbus24.db', 'update.db')
    db = sqlite3.connect('update.db')
    assert db.execute("UPDATE SOF_VEHI SET VEHI_NUMBER = VEHI_NUMBER || '*' WHERE VEHI_TYPE = 'BUS'").rowcount > 50
    db.commit()
    db.close()
    write(DATA + '/files/sofbus24.db', open('update.db', 'rb').read(), 'wb')
    open_menu()
    record('change-home-screen', lambda: tap('Коли на СКГТ'), 9)
    wait_activity('DroidTrans')
    time.sleep(3)
    shot('droidtrans-changed')
    assert process and pid() == process, 'the application was closed in the meantime'
    assert 'value="2"' in sh('cat %s/shared_prefs/home_screen.xml' % DATA), 'the home screen is not changed'
    assert 'sofbus24.db' not in sh('ls %s/files' % DATA).split(), 'the update of the database is not installed'
    stop()
    record('start-droidtrans', start)
    wait_activity('DroidTrans')
    time.sleep(4)
    shot('droidtrans-started')
    sh('input keyevent BACK')
    wait_closed()
    start()
    wait_activity('DroidTrans')
    # The map
    stop()
    home(1)
    start()
    wait_activity('ClosestStationsMap')
    time.sleep(5)
    shot('map-started')


def droidtrans_from_home():
    """It is not the home screen, so its information is loaded when it is opened"""
    stop()
    home(0)
    prefs()
    grant()
    start()
    wait_activity('Sofbus24')
    tap_droidtrans()
    shot('droidtrans-from-home')
    sh('input keyevent BACK')
    wait_activity('Sofbus24')


def db_size():
    size = sh('stat -c %%s %s' % DB).strip()
    return int(size) if size.isdigit() else -1


def broken_database():
    stop()
    home(0)
    prefs()
    for what in 'garbage', 'missing', 'empty':
        stop()
        if what == 'garbage':
            write(DB, b'this is not a database ' * 5000, 'wb')
        elif what == 'missing':
            sh('rm -rf %s*' % DB)
        else:
            write(DB, b'', 'wb')
        assert db_size() < 1500000, what
        start()
        wait_activity('Sofbus24')
        assert db_size() > 1500000, '%s: the database is not created again (%d)' % (what, db_size())
    # It can't be created at all
    stop()
    sh('rm -rf %s*; mkdir -p %s/x; chmod 755 %s; U=$(stat -c %%u %s); chown -R $U:$U %s; restorecon -R %s' % (DB, DB, DB, DATA, DB, DATA))
    record('start-broken-database', start, 9)
    find('Рестарт')
    shot('broken-database')
    assert activity().endswith('.HomeScreenSelect'), activity()
    tap('Рестарт')
    time.sleep(3)
    find('Рестарт')
    sh('rm -rf %s*' % DB)
    tap('Рестарт')
    wait_activity('Sofbus24')


def back_and_process_death():
    stop()
    home(0)
    prefs()
    start()
    wait_activity('Sofbus24')
    sh('input keyevent BACK')
    wait_closed()
    record('start-again-after-back', start)
    wait_activity('Sofbus24')
    sh('input keyevent HOME')
    time.sleep(2)
    old = sh('pidof ' + PKG).strip()
    assert old, 'no process'
    for _ in range(15):
        # The system does it only when nothing in the application is running anymore
        sh('am kill ' + PKG)
        time.sleep(1)
        if not sh('pidof ' + PKG).strip():
            break
    else:
        raise AssertionError('the process is not stopped')
    start()
    wait_activity('Sofbus24')
    find('Софбус 24')
    shot('after-process-death')
    record('back-after-process-death', lambda: sh('input keyevent BACK'))
    wait_closed()
    start()
    wait_activity('Sofbus24')
    # Back, while the data is still loading
    for delay in 0.1, 0.3, 0.6, 1.0:
        stop()
        start()
        time.sleep(delay)
        sh('input keyevent BACK')
        time.sleep(3)
        start()
        wait_activity('Sofbus24')


def rotation():
    stop()
    home(0)
    prefs()
    sh('settings put system accelerometer_rotation 0')
    try:
        for i, delay in enumerate((0, 0.2, 0.4, 0.7, 1.0)):
            stop()
            sh('settings put system user_rotation 0')
            time.sleep(1.5)
            start()
            time.sleep(delay)
            sh('settings put system user_rotation 1')
            wait_activity('Sofbus24')
            time.sleep(1)
            if i == 1:
                shot('rotated-while-loading')
            sh('settings put system user_rotation 0')
            wait_activity('Sofbus24')
        # The question
        sh('pm clear ' + PKG)
        start()
        tap('Стандартен')
        sh('settings put system user_rotation 1')
        time.sleep(3)
        find('Карта')
        shot('question-rotated')
        tap(id='sofbus24_home_screen_select_btn')
        wait_activity('Sofbus24')
    finally:
        sh('settings put system user_rotation 0')
        time.sleep(2)


def tablet():
    sh('wm size 1600x2560; wm density 320')
    try:
        time.sleep(5)
        sh('pm clear ' + PKG)
        start()
        find('Стандартен')
        find('Карта')
        missing('Коли на СКГТ')
        shot('tablet-question')
        tap('Стандартен')
        tap(id='sofbus24_home_screen_select_btn')
        wait_activity('Sofbus24')
        shot('tablet-home')
        stop()
        start()
        wait_activity('Sofbus24')
    finally:
        sh('wm size reset; wm density reset')
        time.sleep(5)


def install(variant):
    adb('install', '-r', '-d', 'apk/%s.apk' % variant, check=True, timeout=300)
    installed = sh("md5sum $(pm path %s | cut -d: -f2)" % PKG).split()[0]
    local = subprocess.run(['md5sum', 'apk/%s.apk' % variant], capture_output=True, text=True).stdout.split()[0]
    assert installed == local, 'another application is installed'


def main():
    adb('root')
    time.sleep(3)
    adb('wait-for-device')
    sh('settings put global window_animation_scale 1; settings put global transition_animation_scale 1; settings put global animator_duration_scale 1')
    if API >= 33:
        sh('pm grant %s android.permission.POST_NOTIFICATIONS' % PKG)
    failed = []
    steps = PLAN
    installed = None
    for variant, step in steps:
        name = '%s-%s' % (variant, step.__name__)
        try:
            if installed != variant:
                adb('uninstall', PKG)
                install(variant)
                installed = variant
            sh('logcat -c')
            step()
            log = adb('logcat', '-d')
            crash = re.search(r'FATAL EXCEPTION.*\n(?:.*\n){0,2}.*Process: %s.*(?:\n.*){0,25}' % re.escape(PKG), log) or re.search(r'ANR in %s.*(?:\n.*){0,10}' % re.escape(PKG), log)
            assert not crash, crash.group(0)
            print('OK    ', name, flush=True)
        except Exception:
            print('FAILED', name, flush=True)
            traceback.print_exc(file=sys.stdout)
            shot('failed-' + name)
            open('%s/failed-%s.log' % (OUT, name), 'w').write(adb('logcat', '-d'))
            failed.append(name)
    print('RESULT %d of %d steps are OK' % (len(steps) - len(failed), len(steps)), 'FAILED: %s' % failed if failed else '')
    sys.exit(1 if failed or not steps else 0)


# Each group has its own emulator, so all of them run at the same time
GROUPS = {
    'before': ('base', (light_and_dark, language_and_theme)),
    'before-screens': ('base', (change_home_screen,)),
    'start': ('final', (question, light_and_dark, language_and_theme)),
    'screens': ('final', (change_home_screen, droidtrans_from_home)),
    'database': ('final', (broken_database, question_other_answers)),
    'return': ('final', (back_and_process_death,)),
    'rotation': ('final', (rotation, tablet)),
    'no-google': ('final', (no_google_services,)),
}
variant, group = GROUPS[os.environ['GROUP']]
PLAN = [(variant, step) for step in group]
main()
