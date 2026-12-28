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
    back()
    time.sleep(1)

    # The second tab is the search
    swipe(900, 1500, 100, 1500, 200)
    time.sleep(1.5)
    field = find(r'resource-id="[^"]*vb_search"', 'search')[0]
    tap(field)
    sh('input text mladost')
    time.sleep(0.5)
    trace('search', lambda: (sh('input keyevent 66'), time.sleep(3)))
    find(r'vb_item_station_name"', 'found')
    reset_frames()
    trace('search-scroll', lambda: [swipe(500, 1900, 500, 700, 250) or time.sleep(0.8) for _ in range(5)])
    print('FRAMES search', [round(f, 1) for f in frames()])

    swipe(900, 1500, 100, 1500, 200)
    time.sleep(1.5)
    shot('schedule')
    line = find(r'text="[^"]*\d+[^"]*" resource-id="[^"]*schedule', 'line')[1]
    print(line)
    trace('schedule-line', lambda: (tap(line), time.sleep(3)))
    back()
    time.sleep(1)
    shot('schedule-back')

    start_app()
    time.sleep(3)
    button = find(r'action_closest_stations_map"', 'map')[0]

    def closest():
        since = device_time()
        tap(button)
        wait_log(since, r'map-stops', 25, 2)
        time.sleep(3)
    trace('map', closest)
    trace('map-second-press', lambda: (tap((540, 1200)), time.sleep(4)))

    # A favourite is removed
    start_app()
    time.sleep(3)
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


globals()['scenario_' + scenario]()
