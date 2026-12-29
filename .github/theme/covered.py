"""Lists the layouts that no screen of the test shows"""
import glob, os, re
seen = set()
for path in glob.glob('sofbus24/build/theme-colors/after/*/screens.txt'):
    seen |= set(re.findall(r'^\S* \S+ ((?:activity|arrivals)_\w+)', open(path, encoding='utf-8').read(), re.M))
every = {os.path.basename(p)[:-4] for p in glob.glob('sofbus24/src/main/res/layout*/*.xml')}
print(len(every & seen), 'of', len(every), 'layouts are on some screen; not:', *sorted(every - seen))
