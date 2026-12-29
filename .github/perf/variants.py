# Changes the sources of a test build: the marks and the local servers in every variant, and one
# experiment in the chosen one. Only to measure, not for a pull request
import re, shutil, os, sys
P = 'sofbus24/src/main/java/bg/znestorov/sofbus24/'
R = 'sofbus24/src/main/res/'
MARK = 'android.util.Log.i("PERF", %s);'
variant = sys.argv[1]
GROUPS = {'base': [], 'same': []}
parts = GROUPS.get(variant, variant.split('_'))


def edit(path, *changes):
    text = open(path, encoding='utf-8').read()
    for old, new in changes:
        count = text.count(old)
        assert count == 1, (path, count, old)
        text = text.replace(old, new)
    open(path, 'w', encoding='utf-8').write(text)


def mark(text):
    return MARK % ('"%s"' % text)


# The experiments, before the marks
import experiments
for part in parts:
    getattr(experiments, part)(edit, P, R)

# Like the released application, but with a profiler
edit('sofbus24/build.gradle', ('    buildTypes {', '    buildTypes {\n        debug {\n            debuggable false\n            profileable true\n        }'))

# The local servers (see mock.py)
os.makedirs(R + 'raw', exist_ok=True)
shutil.copy('.github/perf/data/mock.pem', R + 'raw/perf_ca.pem')
edit(R + 'xml/network_security_config.xml', ('<network-security-config>', '''<network-security-config>
    <base-config cleartextTrafficPermitted="true">
        <trust-anchors>
            <certificates src="system" />
            <certificates src="@raw/perf_ca" />
        </trust-anchors>
    </base-config>'''))
text = open(P + 'utils/Constants.java', encoding='utf-8').read()
for name, url in {
    'CONFIGURATION_URL': 'https://10.0.2.2:8445/configuration.xml',
    'CONFIGURATION_SOFBUS_24_DB_URL': 'https://10.0.2.2:8445/sofbus24.db',
    'FAVOURITES_IMAGE_URL': 'https://10.0.2.2:8444/cbk?ll=%s,%s',
    'VB_URL_COOKIES_API': 'https://10.0.2.2:8443/bg/get-envs',
    'VB_URL_VIRTUAL_TABLE_API': 'https://10.0.2.2:8443/bg/trip/getVirtualTable',
}.items():
    text, count = re.subn(r'(String %s = )"[^"]*"' % name, lambda m: m.group(1) + '"%s"' % url, text)
    assert count == 1, name
open(P + 'utils/Constants.java', 'w', encoding='utf-8').write(text)

# The marks
edit(P + 'virtualboards/RetrieveVirtualBoardsApi.java',
     ('    public void getSumcInformation() {\n', '    public void getSumcInformation() {\n        %s\n' % mark('retrieve')),
     ('        protected List<StationEntity> doInBackground(Void... params) {\n',
      '        protected List<StationEntity> doInBackground(Void... params) {\n            %s\n' % mark('background')),
     ('            String jsonResult = Utils.readVirtualBoardsUrl(station);\n',
      '            %s\n            String jsonResult = Utils.readVirtualBoardsUrl(station);\n            %s\n' % (mark('request'), mark('answer'))),
     ('            return (VirtualBoardsStationEntity) vbTimeStation;',
      '            %s\n            return (VirtualBoardsStationEntity) vbTimeStation;' % mark('parsed')),
     ('    private void processJsonResult(List<StationEntity> stations) {\n',
      '    private void processJsonResult(List<StationEntity> stations) {\n        %s\n' % mark('result')))
cookies = open(P + 'utils/SkgtCookiesCacheUtils.java', encoding='utf-8').read()
cookies, count = re.subn(r'( {12}(?:int code = )?connection\.getResponseCode\(\);\n)', lambda m: '            %s\n%s            %s\n' % (mark('cookies'), m.group(1), mark('cookies-end')), cookies)
assert count == 1, count
open(P + 'utils/SkgtCookiesCacheUtils.java', 'w', encoding='utf-8').write(cookies)
edit(P + 'favorites/FavouritesStationAdapter.java',
     ('        barView.setOnClickListener(new OnClickListener() {\n            @Override\n            public void onClick(View v) {\n',
      '        barView.setOnClickListener(new OnClickListener() {\n            @Override\n            public void onClick(View v) {\n                %s\n' % mark('tap')),
     ('    private void onChooseStation(StationEntity station) {\n', '    private void onChooseStation(StationEntity station) {\n        %s\n' % mark('choose')))


def timed(path, signature, call, name, value='void'):
    """Renames a method and calls it from a new one, which measures the time"""
    inner = signature.replace(call.split('(')[0] + '(', call.split('(')[0] + 'Perf(').replace('public ', 'private ')
    result = '' if value == 'void' else value + ' perfResult = '
    end = '' if value == 'void' else '        return perfResult;\n'
    edit(path, (signature, signature + '\n        long perf = System.nanoTime();\n        %s%s;\n        %s\n%s    }\n\n    %s' % (
        result, call.replace('(', 'Perf(', 1), MARK % ('"%s us=" + (System.nanoTime() - perf) / 1000' % name), end, inner)))


timed(P + 'favorites/FavouritesStationFragment.java', 'private List<StationEntity> loadFavouritesList(String searchText) {', 'loadFavouritesList(searchText)', 'favourites-load', 'List<StationEntity>')
timed(P + 'favorites/FavouritesStationFragment.java', 'public void onRemoveFavouritesClicked(StationEntity station) {', 'onRemoveFavouritesClicked(station)', 'favourite-remove')
timed(P + 'main/ClosestStationsMap.java', 'public void onMapReady(GoogleMap map) {', 'onMapReady(map)', 'map-ready')
timed(P + 'main/ClosestStationsMap.java', 'protected void onPostExecute(List<StationEntity> stationsList) {', 'onPostExecute(stationsList)', 'map-stops')
timed(P + 'main/ClosestStationsMap.java', 'protected List<StationEntity> doInBackground(Void... params) {', 'doInBackground(params)', 'map-database', 'List<StationEntity>')
edit(P + 'utils/activity/ActivityUtils.java',
     ('                                               FragmentManager fragmentManager, boolean isDirectStart) {\n',
      '                                               FragmentManager fragmentManager, boolean isDirectStart) {\n        %s\n' % mark('map-tap')))
for path, name in (('virtualboards/VirtualBoardsAdapter', 'search'), ('closest/stations/list/ClosestStationsListAdapter', 'closest'),
                   ('virtualboards/VirtualBoardsTimeAdapter', 'arrivals'), ('favorites/FavouritesStationAdapter', 'favourites'),
                   ('schedule/ScheduleVehicleAdapter', 'schedule'), ('metro/MetroStationAdapter', 'metro')):
    timed(P + path + '.java', 'public View getView(int position, View convertView, ViewGroup parent) {',
          'getView(position, convertView, parent)', 'row-%s' % name, 'View')
