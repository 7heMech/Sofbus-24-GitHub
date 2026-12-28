import os, re, statistics, subprocess, sys, time
from device import *
scenario, variants = sys.argv[1], sys.argv[2:]
TIME = r'us=(\d+)'


def first(lines, pattern, after=0):
    for at, text in lines:
        if at >= after and re.search(pattern, text):
            return at
    return None


def values(lines, name):
    return [int(re.search(TIME, text).group(1)) / 1000 for _, text in lines if text.startswith(name + ' ')]


def trace(name, action):
    """Where the main thread spends the time during one action"""
    path = '/data/local/tmp/%s.trace' % name
    print(sh('am profile start --sampling 500 %s %s' % (pid(), path)), end='')
    time.sleep(1)
    since = device_time()
    action()
    sh('am profile stop ' + pid())
    time.sleep(3)
    adb('pull', path, '%s/%s.trace' % (OUT, name))
    lines = log(since)
    say('=== %s' % name)
    for at, text in lines:
        print('   %7.0f ms  %s' % ((at - lines[0][0]) * 1000, text))
    print(run('python3', '-I', '.github/perf/trace.py', '%s/%s.trace' % (OUT, name)))
    shot('trace-' + name)
    return lines


def scenario_trace():
    setup('base')
    network(rtt=50, mbit=20)
    # The map needs a position
    adb('emu', 'geo', 'fix', '23.326011', '42.696492')
    start_app()
    time.sleep(3)
    row = find(r'favourites_item_bar"', 'favourite')[0]

    def favourite():
        since = device_time()
        tap(row)
        wait_log(since, r'Displayed .*VirtualBoardsTime') or sys.exit('ERROR: no arrivals')
        time.sleep(2)
    trace('favourite-first', favourite)
    refresh = find(r'action_vb_time_refresh"', 'refresh')[0]
    trace('refresh', lambda: (tap(refresh), time.sleep(2)))
    reset_frames()
    trace('arrivals-scroll', lambda: [swipe(500, 1900, 500, 900, 250) or time.sleep(0.7) or swipe(500, 900, 500, 1900, 250) or time.sleep(0.7) for _ in range(3)])
    print('FRAMES arrivals', [round(f, 1) for f in frames()])
    trace('back', lambda: (back(), time.sleep(2)))
    trace('favourite-second', favourite)


def trace_start():
    setup(variants[0])
    network(rtt=50, mbit=20)
    adb('emu', 'geo', 'fix', '23.326011', '42.696492')
    start_app()
    time.sleep(3)


def scenario_trace_search():
    trace_start()
    tab(1, 'Търсене')
    field = find(r'resource-id="[^"]*vb_search"', 'search')[0]
    tap(field)
    sh('input text mladost')
    time.sleep(0.5)
    trace('search', lambda: (sh('input keyevent 66'), time.sleep(3)))
    find(r'vb_item_station_name"', 'found')
    reset_frames()
    trace('search-scroll', lambda: [swipe(500, 1900, 500, 700, 250) or time.sleep(0.8) for _ in range(5)])
    print('FRAMES search', [round(f, 1) for f in frames()])

    sh('input keyevent 111')
    tab(2, 'Разписание')
    shot('schedule')
    line = find(r'text="[^"]*\d+[^"]*" resource-id="[^"]*schedule', 'line')[1]
    print(line)
    trace('schedule-line', lambda: (tap(line), time.sleep(3)))
    back()
    time.sleep(1)
    shot('schedule-back')


def scenario_trace_map():
    trace_start()
    button = find(r'action_closest_stations_map"', 'map')[0]

    def closest():
        since = device_time()
        tap(button)
        wait_log(since, r'map-stops', 25, 2)
        time.sleep(3)
    trace('map', closest)
    trace('map-second-press', lambda: (tap((540, 1200)), time.sleep(4)))


def scenario_trace_remove():
    trace_start()
    row = find(r'favourites_item_bar"', 'favourite')[0]

    def favourite():
        since = device_time()
        tap(row)
        wait_log(since, r'Displayed .*VirtualBoardsTime') or sys.exit('ERROR: no arrivals')
        time.sleep(1)
    print('files before', sh('ls /proc/%s/fd | wc -l; ls -l /proc/%s/fd | grep -c sofbus24.db' % (pid(), pid())).split())
    tap(find(r'favourites_item_settings"', 'settings')[5])
    tap(find('text="Премахни"', 'remove')[0])
    yes = find('text="(Да|ДА)"', 'yes')[0]
    trace('remove', lambda: (tap(yes), time.sleep(3)))
    print('files after', sh('ls /proc/%s/fd | wc -l; ls -l /proc/%s/fd | grep -c sofbus24.db' % (pid(), pid())).split())
    for i in range(4):
        favourite()
        back()
        time.sleep(1.5)
        print('files after', i + 1, 'arrivals', sh('ls /proc/%s/fd | wc -l; ls -l /proc/%s/fd | grep -c sofbus24.db' % (pid(), pid())).split())
    print('LEAKED', len(re.findall('was leaked', adb('logcat', '-d'))))

    # Closed screens that stay in the memory
    start_app()
    time.sleep(3)
    for i in range(3):
        for _ in range(5):
            favourite()
            back()
            time.sleep(1)
        sh('kill -10 %s; sleep 1; kill -10 %s; sleep 1' % (pid(), pid()))
        memory = sh('dumpsys meminfo ' + PKG)
        print('MEMORY after', 5 * (i + 1), re.findall(r'(Activities|Views|ViewRootImpl):\s+(\d+)', memory), re.findall(r'TOTAL(?: PSS)?:?\s+(\d+)', memory)[:1])


# ---- The comparisons: the variants one after the other on the same emulator

ROUNDS = int(os.environ.get('ROUNDS', 8))
samples = {}


def add(variant, metric, value):
    samples.setdefault(metric, {}).setdefault(variant, []).append(value)
    with open(OUT + '/samples.txt', 'a') as f:
        print(metric, variant, '%.2f' % value, file=f)


def report():
    import random
    random.seed(1)
    for metric, by in samples.items():
        base = by.get('base') or list(by.values())[0]
        middle = statistics.median(base)
        for variant, times in by.items():
            q = statistics.quantiles(times, n=4) if len(times) > 1 else [times[0]] * 3
            half = statistics.median(times)
            # How sure is the difference of the medians
            tries = sorted(statistics.median(random.choices(times, k=len(times))) - statistics.median(random.choices(base, k=len(base))) for _ in range(2000))
            print('RESULT %-24s %-22s n=%-3d median=%8.1f (middle half %7.1f-%7.1f) change=%+7.1f %+4.0f%% [95%%: %+.1f..%+.1f]' % (
                metric, variant, len(times), half, q[0], q[2], half - middle, 100 * (half / middle - 1) if middle else 0, tries[50], tries[1949]))


def check_indexes(variant):
    import sqlite3
    if os.path.exists('pulled.db'):
        os.remove('pulled.db')
    adb('pull', DATA + '/databases/sofbus24.db', 'pulled.db')
    db = sqlite3.connect('pulled.db')
    count = db.execute("SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name LIKE 'IDX_%'").fetchone()[0]
    stops = db.execute('SELECT count(*) FROM SOF_STAT').fetchone()[0]
    db.close()
    print('INDEXES', variant, count, 'stops', stops, 'bytes', os.path.getsize('pulled.db'))
    if count != (3 if variant == 'index' else 0) or stops < 2000:
        sys.exit('ERROR: %s has %d indexes' % (variant, count))


def compare(prepare, sample):
    """sample(variant, counted) is one measurement. The first round only warms up"""
    sign(variants)
    # Different applications, or the comparison means nothing
    # (only the control "same" has to be the same)
    files = {variant: md5('apk/%s.apk' % variant) for variant in variants if variant != 'same'}
    if len(set(files.values())) != len(files) or 'base' not in files:
        sys.exit('ERROR: the applications are the same: %s' % files)
    print('APPLICATIONS', files)
    setup('base')
    prepare()
    for number in range(ROUNDS):
        # Each round starts with another variant
        order = variants[number % len(variants):] + variants[:number % len(variants)]
        for variant in order:
            install(variant)
            if 'index' in variants:
                # The database stays after an install, so each application has to make its own
                stop()
                sh('rm -f %s/databases/sofbus24.db*' % DATA)
            start_app()
            if 'index' in variants:
                time.sleep(2)
                check_indexes(variant)
            sample(variant, number > 0)
        say('round %d of %d' % (number + 1, ROUNDS))
    report()


def opened(since, screen, mark, seconds=20):
    """Waits for a screen. Without its line in the log there is nothing to measure"""
    lines = wait_log(since, mark, seconds) and wait_log(since, 'Displayed .*' + screen, 5)
    if lines:
        return lines
    if not first(log(since), mark):
        shot('missing-' + screen)
        print(log(since))
        sys.exit('ERROR: %s is not opened' % screen)
    say('SKIPPED: %s is opened, but the system has not written when' % screen)
    return None


def ms(lines, start, end, after=0):
    begin = first(lines, start, after)
    finish = first(lines, end, begin or 0)
    if begin is None or finish is None:
        shot('missing-mark')
        print(lines)
        sys.exit('ERROR: no mark %s or %s' % (start, end))
    return (finish - begin) * 1000


def scenario_favourite():
    """The first arrivals after the start, the next ones, and the return to the list"""
    rtt, starts = int(os.environ.get('RTT', 50)), int(os.environ.get('STARTS', 3))
    place = {}

    def prepare():
        network(rtt=rtt, mbit=20)
        place['row'] = find(r'favourites_item_bar"', 'favourite')[0]

    def arrivals(kind, variant, counted):
        since = device_time()
        tap(place['row'])
        lines = opened(since, 'VirtualBoardsTime', '^row-arrivals')
        if lines and counted:
            add(variant, kind + ' tap-to-arrivals', ms(lines, '^tap', 'Displayed .*VirtualBoardsTime'))
            add(variant, kind + ' request', ms(lines, '^request', '^answer'))
            add(variant, kind + ' read-answer', ms(lines, '^answer', '^parsed'))
            add(variant, kind + ' open-screen', ms(lines, '^result', 'Displayed .*VirtualBoardsTime'))
            add(variant, kind + ' before-request', ms(lines, '^tap', '^request'))
        time.sleep(0.8)
        since = device_time()
        back()
        lines = wait_log(since, '^favourites-load')
        if not lines:
            sys.exit('ERROR: the favourites are not loaded again')
        if counted:
            add(variant, 'back favourites-load', values(lines, 'favourites-load')[0])
        time.sleep(0.8)

    def sample(variant, counted):
        for i in range(starts):
            if i:
                start_app()
            time.sleep(1.5)
            arrivals('first', variant, counted)
            arrivals('next', variant, counted)
        shot('end-' + variant)
    compare(prepare, sample)


def scenario_lists():
    """The rows of the found stops and of the arrivals, and removing a favourite"""
    place = {}

    def prepare():
        network(rtt=20, mbit=100)
        place['row'] = find(r'favourites_item_bar"', 'favourite')[0]

    def scroll(variant, counted, metric):
        reset_frames()
        since = device_time()
        for _ in range(4):
            swipe(500, 1900, 500, 700, 250)
            time.sleep(0.6)
        for _ in range(4):
            swipe(500, 700, 500, 1900, 250)
            time.sleep(0.6)
        lines, work = log(since), frames()
        rows = values(lines, 'row-' + metric)
        if not rows or not work:
            shot('missing-scroll')
            sys.exit('ERROR: nothing is scrolled in %s' % metric)
        if counted:
            add(variant, metric + ' row', statistics.median(rows))
            add(variant, metric + ' frame-median', statistics.median(work))
            add(variant, metric + ' frame-95%', sorted(work)[int(len(work) * 0.95)])
            add(variant, metric + ' frames>16ms %', 100 * sum(f > 16.7 for f in work) / len(work))

    def sample(variant, counted):
        for i in range(3):
            if i:
                start_app()
            time.sleep(1.5)
            since = device_time()
            tap(place['row'])
            wait_log(since, '^row-arrivals') or sys.exit('ERROR: no arrivals')
            time.sleep(2)
            scroll(variant, counted, 'arrivals')
            back()
            time.sleep(1.2)
            tab(1, 'Търсене')
            if 'field' not in place:
                place['field'] = find(r'resource-id="[^"]*vb_search"', 'search')[0]
            tap(place['field'])
            sh('input text mladost')
            time.sleep(0.3)
            since = device_time()
            # The magnifier at the beginning of the field
            tap((72, place['field'][1]))
            wait_log(since, '^row-search') or shot('missing-found') or sys.exit('ERROR: nothing is found')
            time.sleep(1.5)
            lines = log(since)
            if sum(text == 'retrieve' for _, text in lines) != 1:
                sys.exit('ERROR: not one search: %s' % lines)
            if counted:
                add(variant, 'search first-screen', sum(values(lines, 'row-search')))
            scroll(variant, counted, 'search')
        shot('end-' + variant)
    compare(prepare, sample)



def scenario_map_outside():
    compare_map(['outside'])


def scenario_map_inside():
    compare_map(['inside'])


def compare_map(kinds):
    """From the button to the map with the closest stops. With a signal of the satellites, and
    inside a building with only the position of the network"""
    place = {}

    def outside():
        for provider in ('gps', 'network'):
            sh('cmd location providers remove-test-provider %s' % provider)
        adb('emu', 'geo', 'fix', '23.326011', '42.696492')

    def inside():
        # A provider that only the test controls: the satellites give nothing, and the network
        # gives the same position each second, because the user doesn't move
        for provider in ('gps', 'network'):
            print(sh('cmd location providers add-test-provider {0}; cmd location providers set-test-provider-enabled {0} true'.format(provider)), end='')

    def prepare():
        network(rtt=50, mbit=20)
        sh('appops set com.android.shell android:mock_location allow; appops set 0 android:mock_location allow; appops set 2000 android:mock_location allow')
        adb('emu', 'geo', 'fix', '23.326011', '42.696492')
        place['button'] = find(r'action_closest_stations_map"', 'map')[0]
        print(sh('dumpsys location | grep -iE "provider( \\[|:)|last location" | head -20'))

    def sample(variant, counted):
        for kind in kinds:
            {'outside': outside, 'inside': inside}[kind]()
            for i in range(int(os.environ.get('STARTS', 3))):
                start_app()
                time.sleep(1.5)
                since = device_time()
                still = subprocess.Popen([TOOLS + '/platform-tools/adb', 'shell',
                                          'for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do cmd location providers set-test-provider-location network --location 42.696492,23.326011; sleep 0.8; done'],
                                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL) if kind == 'inside' else None
                tap(place['button'])
                lines = wait_log(since, '^map-stops', 30, 2)
                if still:
                    still.kill()
                if not lines:
                    shot('missing-map-%s-%s' % (kind, variant))
                    print(log(since))
                    sys.exit('ERROR: no stops on the map')
                if counted:
                    if first(lines, 'Displayed .*ClosestStationsMap'):
                        add(variant, kind + ' tap-to-map', ms(lines, '^map-tap', 'Displayed .*ClosestStationsMap'))
                    stops = [at for at, text in lines if text.startswith('map-stops')]
                    add(variant, kind + ' tap-to-stops', (stops[1] - first(lines, '^map-tap')) * 1000)
                    add(variant, kind + ' stops main-thread', values(lines, 'map-stops')[1])
                    add(variant, kind + ' stops database', values(lines, 'map-database')[1])
            time.sleep(1)
            shot('map-%s-%s' % (kind, variant))
    compare(prepare, sample)



def scenario_update():
    """The first arrivals while the application looks for updates (6 days of the month) and while it
    downloads the new database of the stops"""
    place = {}

    def prepare():
        place['row'] = find(r'favourites_item_bar"', 'favourite')[0]

    def sample(variant, counted):
        for kind, version in (('no-update', None), ('only-check', 0), ('download', 162)):
            for _ in range(int(os.environ.get('STARTS', 3))):
                stop()
                updates(version is None)
                network(rtt=50, mbit=4, version=version or 0)
                start_app()
                since = device_time()
                # A tap is lost while the first screen is still opening. The time counts from the
                # mark of the application, so the lost ones change nothing
                for _ in range(10):
                    tap(place['row'])
                    if wait_log(since, '^tap', 1):
                        break
                lines = opened(since, 'VirtualBoardsTime', '^row-arrivals', 40)
                if lines and counted:
                    add(variant, kind + ' tap-to-arrivals', ms(lines, '^tap', 'Displayed .*VirtualBoardsTime'))
                    add(variant, kind + ' waits-in-queue', ms(lines, '^retrieve', '^background'))
        shot('end-' + variant)
    compare(prepare, sample)


globals()['scenario_' + scenario]()
