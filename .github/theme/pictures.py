"""Compares the pictures of the old and the new version pixel by pixel, without any tolerance.
There are two kinds: "screen.png" is the real screen, drawn by the graphics card, and "screen@1.png" is a window drawn
without it. The real screen of the same version is sometimes a little different (the edges of the texts, an icon that
appears later), so a screen is taken again until exactly the same picture is seen in both versions."""
import collections, glob, hashlib, os, re, sys
from PIL import Image, ImageChops
theme, attempt, *runs = sys.argv[1:]; attempt = int(attempt)
OLD = [r for r in runs if r in (runs[0], 'again')] if len(runs) > 1 else []; NEW = [r for r in runs if r not in OLD]
folder = lambda t, run: 'out/%d/%s/%s/' % (t, run, theme)
read = lambda path: open(path, encoding='utf-8').read() if os.path.exists(path) else ''
# The program writes the names of all screens at the start, so a crash or a missing picture is always seen
wanted, unfinished = set(), 0
for run in runs:
    log = read(folder(attempt, run) + 'log.txt')
    unfinished += not re.search(r'^ERRORS \d+$', log, re.M)
    for names in re.findall(r'^SCREENS (\S+)$', log, re.M): wanted |= set(names.split(','))
if unfinished: print('  the program did not finish in %d runs' % unfinished)

pictures = collections.defaultdict(lambda: collections.defaultdict(dict))  # file -> run -> try -> pixels
for t in range(1, attempt + 1):
    for run in runs:
        for path in glob.glob(folder(t, run) + '*.png'):
            name = os.path.basename(path)[:-4]
            if name.split('@')[0] in wanted:
                image = Image.open(path).convert('RGB'); pictures[name][run][t] = hashlib.sha1(repr(image.size).encode() + image.tobytes()).hexdigest()

def explain(name):
    old, new = (Image.open('%s%s.png' % (folder(attempt, r), name)).convert('RGB') for r in (OLD[0], NEW[0]))
    if old.size != new.size: return 'another size'
    difference = ImageChops.difference(old, new); box = difference.getbbox()
    if not box: return 'the same in this try'
    mask = difference.crop(box).convert('RGB').split(); count = sum(1 for p in zip(*(m.tobytes() for m in mask)) if any(p))
    sheet = Image.new('RGB', (old.width * 3 + 20, old.height), 'magenta')
    for i, part in enumerate((old, new, difference.point(lambda v: min(255, v * 8)))): sheet.paste(part, (i * (old.width + 10), 0))
    os.makedirs('out/differences', exist_ok=True); sheet.save('out/differences/%s-%s-try%d.png' % (theme, name, attempt))
    return '%d pixels in %s, biggest %d' % (count, box, max(m for _, m in difference.getextrema()))

left, compared = set(), 0
for screen in sorted(wanted):
    names = sorted(n for n in pictures if n.split('@')[0] == screen)
    if screen not in names or screen + '@0' not in names: left.add(screen); print('  MISSING %s' % screen); continue
    for name in names:
        missing = [r for r in runs if attempt not in pictures[name][r]]
        if missing: left.add(screen); print('  MISSING %s in %s' % (name, ' '.join(missing))); continue
        if not OLD or not NEW: continue
        compared += 1
        old = {h for r in OLD for h in pictures[name][r].values()}; new = {h for r in NEW for h in pictures[name][r].values()}
        if not old & new: left.add(screen); print('  DIFFERENT %s: %s (%d old and %d new pictures)' % (name, explain(name), len(old), len(new)))
if attempt == 1 and len(OLD) == 2 and NEW:
    for kind, test in (('screens', lambda n: '@' not in n), ('windows without the graphics card', lambda n: '@' in n)):
        files = [n for n in pictures if test(n)]; same = lambda a, b: sum(pictures[n][a].get(1) == pictures[n][b].get(1) for n in files)
        print('First try, %d %s: %d the same in old and old, %d in old and new' % (len(files), kind, same(*OLD), same(OLD[0], NEW[0])))
print('%s %s, try %d: %d of %d screens are done (%d pictures compared)' % ('LEFT' if left or unfinished or not wanted else 'PASS', theme, attempt, len(wanted - left), len(wanted), compared))
open('left.txt', 'w').write(','.join(sorted(left)) or ('all' if unfinished or not wanted else ''))
if 'mutated' in runs:
    print('The other colors are not noticed on %d screens: %s' % (len(wanted - left), ' '.join(sorted(wanted - left))))
    open('unnoticed.txt', 'w').write('0' if len(wanted) > 50 and len(left) > len(wanted) / 2 and not unfinished else '1')
