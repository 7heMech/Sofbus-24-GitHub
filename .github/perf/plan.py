# What is measured by this run
import json
DEVICES = [{'api': api, 'scenario': scenario, 'variants': variants} for api, scenario, variants in (
    ('36', 'favourite', 'base same tap_keepalive_dbsafe'),
    ('30', 'favourite', 'base same tap_keepalive_dbsafe'),
    ('36', 'map_inside', 'base same mapnow_marker'),
    ('36', 'map_outside', 'base same mapnow_marker'),
    ('36', 'lists', 'base same dbsafe_images'),
    ('36', 'update', 'base same queue'),
    ('30', 'lists', 'base same dbsafe_images'),
    ('30', 'map_outside', 'base same mapnow_marker'),
    ('36', 'map_inside', 'base location mapnow_maplast'),
    ('36', 'favourite', 'base keepalive_prefetch'),
    ('36', 'trace_remove', 'removed'),
)]
print('variants=' + json.dumps(sorted({v for d in DEVICES for v in d['variants'].split()})))
# The run with the built applications (empty: build them)
print('apks=52388449191')
print('devices=' + json.dumps(DEVICES))
