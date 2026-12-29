"""Gives every attribute of the themes its own color, so we can see on which screens the test notices it"""
import json, re
STYLES = 'sofbus24/src/main/res/values-v14/styles.xml'
names = re.findall(r'<attr name="(appTheme\w+)"', open('sofbus24/src/main/res/values/attrs.xml', encoding='utf-8').read())
text = open(STYLES, encoding='utf-8').read()
colors, resources = {}, []
for t, theme in enumerate(('AppThemeLight', 'AppThemeDark', 'AppThemeLauncher')):
    start = text.index('<style name="%s"' % theme); end = text.index('</style>', start)
    body = re.sub(r'\s*<item name="appTheme\w+">[^<]*</item>', '', text[start:end])
    for i, name in enumerate(names):
        color = '%02x%02x%02x' % (0x51 + 0x20 * t, 0x13 + 9 * i, 0xf3 - 9 * i)
        colors['%s %s' % (theme, name)] = 'ff' + color
        resources.append('    <color name="mutant_%d_%s">#%s</color>' % (t, name.lower(), color))
        body += '\n        <item name="%s">@color/mutant_%d_%s</item>' % (name, t, name.lower())
    text = text[:start] + body + '\n    ' + text[end:]
open(STYLES, 'w', encoding='utf-8').write(text)
open('sofbus24/src/main/res/values/mutants.xml', 'w').write('<resources>\n%s\n</resources>\n' % '\n'.join(resources))
json.dump(colors, open('mutants.json', 'w'))
print(len(names), 'attributes')
