# What is measured by this run
import json
DEVICES = [{'api': api, 'scenario': scenario, 'variants': variants, 'rtt': '50'} for api, scenario, variants in (
    ('30', 'favourite', 'base same final'),
    ('36', 'favourite', 'base same final'),
    ('36', 'map_outside', 'base same final'),
    ('36', 'map_inside', 'base same final'),
)]
print('variants=' + json.dumps(sorted({v for d in DEVICES for v in d['variants'].split()})))
# The run with the built applications (empty: build them)
print('apks=')
print('devices=' + json.dumps(DEVICES))
