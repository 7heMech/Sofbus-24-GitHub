# What is measured by this run
import json
DEVICES = [
    {'api': '30', 'scenario': 'trace', 'variants': 'base'},
    {'api': '36', 'scenario': 'trace', 'variants': 'base'},
]
print('variants=' + json.dumps(sorted({v for d in DEVICES for v in d['variants'].split()})))
print('devices=' + json.dumps(DEVICES))
