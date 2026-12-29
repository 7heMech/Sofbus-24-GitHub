"""Checks that every attribute of the themes is seen on some screen by the test"""
import glob, json, re, sys
colors = json.load(open('mutants.json')); missed = 0
def screens(theme):
    found = {}
    for path in sorted(glob.glob('sofbus24/build/theme-colors/mutated/*-%s/screens.txt' % theme)):
        device = path.split('/')[-2].rsplit('-', 1)[0]; name = ''
        for line in open(path, encoding='utf-8'):
            if line.startswith('== '): name = line[3:].strip()
            else:
                for color in set(re.findall(r'\b[0-9a-f]{8}\b', line)): found.setdefault(color, {}).setdefault(name, set()).add(device)
    return found
light, dark = screens('light'), screens('dark')
for key, color in colors.items():
    theme, name = key.split()
    if theme == 'AppThemeLauncher' and name not in ('appThemeText', 'appThemeLauncherBackground', 'appThemeLauncherPanel'): continue
    if theme != 'AppThemeLauncher' and name.startswith('appThemeLauncher'): continue
    # The borders are only on tablets
    if name == 'appThemeGridBorder' and not glob.glob('sofbus24/build/theme-colors/mutated/tablet*'): continue
    seen = (dark if theme == 'AppThemeDark' else light).get(color, {})
    missed += not seen
    print('%-4s %-16s %-30s %s' % ('OK' if seen else 'MISS', theme, name, ', '.join(sorted(seen))[:260]))
print('not seen:', missed); sys.exit(missed > 0)
