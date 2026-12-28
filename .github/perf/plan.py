# What is measured by this run
import json
DEVICES = [{'api': api, 'scenario': scenario, 'variants': variants, 'rtt': '50'} for api, scenario, variants in (
    ('30', 'lists', 'base same icon'),
)]
print('variants=' + json.dumps(sorted({v for d in DEVICES for v in d['variants'].split()})))
# The run with the built applications (empty: build them)
print('apks=52398915451')
print('devices=' + json.dumps(DEVICES))
