# What is measured by this run
import json
DEVICES = [{'api': api, 'scenario': scenario, 'variants': variants, 'rtt': rtt} for api, scenario, variants, rtt in (
    ('36', 'favourite', 'base same keepalive_prefetch', '150'),
    ('30', 'update', 'base same queue', '50'),
)]
print('variants=' + json.dumps(sorted({v for d in DEVICES for v in d['variants'].split()})))
# The run with the built applications (empty: build them)
print('apks=52388449191')
print('devices=' + json.dumps(DEVICES))
