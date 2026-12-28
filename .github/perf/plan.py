# What is measured by this run
import json
DEVICES = [{'api': api, 'scenario': scenario, 'variants': variants} for api, scenario, variants in (
    ('36', 'favourite', 'base same tap_keepalive_dbsafe'),
    ('30', 'favourite', 'base same tap_keepalive_dbsafe'),
    ('36', 'trace_search', 'base'),
    ('36', 'trace_map', 'base'),
    ('36', 'trace_remove', 'base'),
    ('30', 'trace_search', 'base'),
    ('30', 'trace_map', 'base'),
    ('30', 'trace_remove', 'base'),
)]
print('variants=' + json.dumps(sorted({v for d in DEVICES for v in d['variants'].split()})))
print('devices=' + json.dumps(DEVICES))
