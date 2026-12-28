# What is measured by this run
import json
DEVICES = [{'api': api, 'scenario': scenario, 'variants': variants, 'rtt': '50'} for api, scenario, variants in (
    ('36', 'favourite', 'base same tap_keepalive_prefetch'),
    ('36', 'map_outside', 'base same mapnow_maplast_marker'),
    ('30', 'favourite', 'base same tap_keepalive_prefetch'),
    ('36', 'map_inside', 'base same mapnow_maplast_marker'),
    ('36', 'lists', 'base same icon'),
)]
print('variants=' + json.dumps(sorted({v for d in DEVICES for v in d['variants'].split()})))
# The run with the built applications (empty: build them)
print('apks=')
print('devices=' + json.dumps(DEVICES))
