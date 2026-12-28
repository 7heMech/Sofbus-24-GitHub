# Instruments upstream/master with non-invasive SystemClock.elapsedRealtimeNanos timing logs.
import os
import re
import sys

P = 'sofbus24/src/main/java/bg/znestorov/sofbus24/'
mode = sys.argv[1]  # 'live' or 'local'
assert mode in ('live', 'local'), mode


def edit(path, *changes):
    text = open(path, encoding='utf-8').read()
    for old, new in changes:
        text, count = re.subn(old, lambda m: new, text, flags=re.S)
        assert count >= 1, (path, old)
    open(path, 'w', encoding='utf-8').write(text)


# Release-like ART compilation + profileable for am profile
edit('sofbus24/build.gradle',
     (r'    buildTypes \{',
      '    buildTypes {\n        debug {\n            debuggable false\n            profileable true\n        }'))

# Add PerfLog helper
open(P + 'utils/PerfLog.java', 'w', encoding='utf-8').write("""package bg.znestorov.sofbus24.utils;

import android.os.SystemClock;
import android.util.Log;

import java.util.Locale;

public final class PerfLog {
    public static volatile long tapNs;
    public static volatile long submitNs;
    public static volatile long refreshTapNs;

    public static long now() {
        return SystemClock.elapsedRealtimeNanos();
    }

    public static void log(String tag, long startNs, String extra) {
        double ms = (now() - startNs) / 1e6;
        if (extra == null || extra.isEmpty()) {
            Log.i("PERF", String.format(Locale.US, "%s ms=%.3f", tag, ms));
        } else {
            Log.i("PERF", String.format(Locale.US, "%s ms=%.3f %s", tag, ms, extra));
        }
    }

    public static void val(String tag, String extra) {
        Log.i("PERF", tag + " " + extra);
    }
}
""")

if mode == 'local':
    edit('sofbus24/src/main/res/xml/network_security_config.xml',
         (r'</network-security-config>',
          '    <domain-config cleartextTrafficPermitted="true">\n'
          '        <domain includeSubdomains="false">127.0.0.1</domain>\n'
          '    </domain-config>\n'
          '</network-security-config>'))
    edit(P + 'utils/Constants.java',
         (r'https://www\.sofiatraffic\.bg/bg/get-envs', 'http://127.0.0.1:18080/bg/get-envs'),
         (r'https://www\.sofiatraffic\.bg/bg/trip/getVirtualTable', 'http://127.0.0.1:18080/bg/trip/getVirtualTable'),
         (r'https://raw\.githubusercontent\.com/zdravko-nestorov/Sofbus-24/master/HoloDesign-ver\.3/ConfigData/ConfigurationDetails/configuration\.xml',
          'http://127.0.0.1:18080/configuration.xml'),
         (r'https://geo0\.ggpht\.com/cbk\?cb_client=maps_sv\.tactile&output=thumbnail&thumb=2&w=500&h=165&yaw=1&pitch=1&ll=%s,%s',
          'http://127.0.0.1:18080/sv?ll=%s,%s'),
         (r'https://geo0\.ggpht\.com/cbk\?cb_client=maps_sv\.tactile&output=thumbnail&thumb=2&w=500&h=165&yaw=8&pitch=-15&ll=%s,%s',
          'http://127.0.0.1:18080/sv?high=1&ll=%s,%s'))

# 1. FavouritesStationAdapter: barView tap delay + onChooseStation updateFavouritesStationInfo
edit(P + 'favorites/FavouritesStationAdapter.java',
     (r'        barView\.setOnClickListener\(new OnClickListener\(\) \{\n            @Override\n            public void onClick\(View v\) \{',
      '        barView.setOnClickListener(new OnClickListener() {\n            @Override\n            public void onClick(View v) {\n'
      '                bg.znestorov.sofbus24.utils.PerfLog.tapNs = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'        // Update the station info in the Favourites DB\n        ActivityUtils\.updateFavouritesStationInfo\(context, station\);',
      '        if (bg.znestorov.sofbus24.utils.PerfLog.tapNs > 0) {\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("fav_bar_to_choose", bg.znestorov.sofbus24.utils.PerfLog.tapNs, "stop=" + station.getNumber());\n'
      '        }\n'
      '        long _tFavUpd = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        ActivityUtils.updateFavouritesStationInfo(context, station);\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.log("fav_update_info", _tFavUpd, "stop=" + station.getNumber());'))

# 2. RetrieveVirtualBoardsApi: main-thread getStation, AsyncTask queue wait, HTTP vs parse, retries, history write
edit(P + 'virtualboards/RetrieveVirtualBoardsApi.java',
     (r'            try \{\n                stationsDatasource\.open\(\);\n                dbStation = stationsDatasource\.getStation\(station\);\n                stationsDatasource\.close\(\);',
      '            long _tMainSt = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '            try {\n                stationsDatasource.open();\n                dbStation = stationsDatasource.getStation(station);\n                stationsDatasource.close();\n'
      '                bg.znestorov.sofbus24.utils.PerfLog.log("vb_main_getStation", _tMainSt, "req=" + htmlRequestCode + " stop=" + station.getNumber());'),
     (r'        retrieveSumcInformation\.execute\(\);',
      '        bg.znestorov.sofbus24.utils.PerfLog.submitNs = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        retrieveSumcInformation.execute();'),
     (r'        protected List<StationEntity> doInBackground\(Void\.\.\. params\) \{',
      '        protected List<StationEntity> doInBackground(Void... params) {\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("vb_queue_wait", bg.znestorov.sofbus24.utils.PerfLog.submitNs, "req=" + htmlRequestCode);'),
     (r'            } catch \(Exception e\) \{\n                SkgtCookiesCacheUtils\.clearCookiesCache\(\);',
      '            } catch (Exception e) {\n'
      '                bg.znestorov.sofbus24.utils.PerfLog.val("vb_retry", "ex=" + e.getClass().getSimpleName() + " msg=" + e.getMessage());\n'
      '                SkgtCookiesCacheUtils.clearCookiesCache();'),
     (r'        private VirtualBoardsStationEntity readArrivals\(\) throws Exception \{\n            String jsonResult = Utils\.readVirtualBoardsUrl\(station\);',
      '        private VirtualBoardsStationEntity readArrivals() throws Exception {\n'
      '            long _tHttp = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '            String jsonResult = Utils.readVirtualBoardsUrl(station);\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("vb_http_post", _tHttp, "stop=" + station.getNumber() + " bytes=" + (jsonResult == null ? 0 : jsonResult.length()));'),
     (r'            StationEntity vbTimeStation = new ProcessVirtualBoardsApi\(\n                    context, station, vehicle, jsonResult\)\.getStationVehiclesFromJson\(\);',
      '            long _tParse = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '            StationEntity vbTimeStation = new ProcessVirtualBoardsApi(\n                    context, station, vehicle, jsonResult).getStationVehiclesFromJson();\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("vb_parse_total", _tParse, "stop=" + station.getNumber() + " lines=" + (vbTimeStation == null ? -1 : ((VirtualBoardsStationEntity) vbTimeStation).getVehiclesList().size()));'),
     (r'                // Add the search into the history\n                Utils\.addStationInHistory\(context, vbTimeStation\);',
      '                long _tHist = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '                Utils.addStationInHistory(context, vbTimeStation);\n'
      '                bg.znestorov.sofbus24.utils.PerfLog.log("vb_add_history", _tHist, "req=" + htmlRequestCode);'),
     (r'                        context\.startActivity\(vbTimeIntent\);',
      '                        if (bg.znestorov.sofbus24.utils.PerfLog.tapNs > 0) {\n'
      '                            bg.znestorov.sofbus24.utils.PerfLog.log("vb_tap_to_startActivity", bg.znestorov.sofbus24.utils.PerfLog.tapNs, "stop=" + vbTimeStation.getNumber());\n'
      '                        }\n'
      '                        context.startActivity(vbTimeIntent);'))

# 3. SkgtCookiesCacheUtils: log hit/miss and fetch time
edit(P + 'utils/SkgtCookiesCacheUtils.java',
     (r'        if \(isCookieValid\(xsrfToken\)\) \{\n            return xsrfToken;\n        \}',
      '        if (isCookieValid(xsrfToken)) {\n            bg.znestorov.sofbus24.utils.PerfLog.val("cookies_cache", "hit=true");\n            return xsrfToken;\n        }\n        bg.znestorov.sofbus24.utils.PerfLog.val("cookies_cache", "hit=false");'),
     (r'        // Create a new URL connection to download the cookies\n        HttpURLConnection connection = Utils\.openConnection\(String\.format\(VB_URL_COOKIES_API, params\)\);',
      '        long _tCook = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        HttpURLConnection connection = Utils.openConnection(String.format(VB_URL_COOKIES_API, params));'),
     (r'            connection\.getResponseCode\(\);',
      '            int _code = connection.getResponseCode();\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("cookies_fetch", _tCook, "code=" + _code + " contentLen=" + connection.getContentLength());'))

# 4. ProcessVirtualBoardsApi: per-step breakdown inside getStationVehicles
edit(P + 'virtualboards/ProcessVirtualBoardsApi.java',
     (r'    private final String language;',
      '    private final String language;\n    private long _statDbNs, _vehiDbNs, _infoNs;'),
     (r'        ArrayList<VehicleEntity> stationVehicles = new ArrayList<>\(\);',
      '        ArrayList<VehicleEntity> stationVehicles = new ArrayList<>();\n        long _tLoop = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'                setVehicleInfo\(vehicle, vehicleJsonObject\);',
      '                long _tInfo = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '                setVehicleInfo(vehicle, vehicleJsonObject);\n'
      '                _infoNs += (bg.znestorov.sofbus24.utils.PerfLog.now() - _tInfo);'),
     (r'        return stationVehicles;\n    \}',
      '        bg.znestorov.sofbus24.utils.PerfLog.log("vb_parse_breakdown", _tLoop, String.format(java.util.Locale.US, "lines=%d statDbMs=%.3f vehiDbMs=%.3f infoMs=%.3f", stationVehicles.size(), _statDbNs / 1e6, _vehiDbNs / 1e6, _infoNs / 1e6));\n'
      '        return stationVehicles;\n    }'),
     (r'        // Retrieve the correct direction name\n        stationsDataSource\.open\(\);\n        StationEntity dbStation = stationsDataSource\.getStationViaExtId\(lastStopExtId\);\n        direction = dbStation != null \? "⮕ " \+ dbStation\.getName\(\) : direction;\n        stationsDataSource\.close\(\);',
      '        long _tSt = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        stationsDataSource.open();\n'
      '        StationEntity dbStation = stationsDataSource.getStationViaExtId(lastStopExtId);\n'
      '        direction = dbStation != null ? "⮕ " + dbStation.getName() : direction;\n'
      '        stationsDataSource.close();\n'
      '        _statDbNs += (bg.znestorov.sofbus24.utils.PerfLog.now() - _tSt);'),
     (r'        // Open the vehicles database\n        vehicleDatasource\.open\(\);\n\n        // Try to retrieve the current vehicle, based on the API data\n        List<VehicleEntity> vehicles = vehicleDatasource\.getVehiclesViaSearch\(type, name\);\n\n        // Close the vehicles database\n        vehicleDatasource\.close\(\);',
      '        long _tVh = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        vehicleDatasource.open();\n'
      '        List<VehicleEntity> vehicles = vehicleDatasource.getVehiclesViaSearch(type, name);\n'
      '        vehicleDatasource.close();\n'
      '        _vehiDbNs += (bg.znestorov.sofbus24.utils.PerfLog.now() - _tVh);'))

# 5. VirtualBoardsTime: onCreate, StreetView, isFavourite, refresh, first pre-draw
edit(P + 'main/VirtualBoardsTime.java',
     (r'        ThemeChange\.selectTheme\(this\);\n        super\.onCreate\(savedInstanceState\);',
      '        final long _tAct = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        ThemeChange.selectTheme(this);\n        super.onCreate(savedInstanceState);'),
     (r'        // Resolve the issue of the action bar overlapping on Android 16\+\n        EdgeToEdgeUtils\.fixActionBar\(context\);',
      '        EdgeToEdgeUtils.fixActionBar(context);\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.log("vb_act_onCreate", _tAct, "stop=" + (vbTimeStation == null ? "?" : vbTimeStation.getNumber()));\n'
      '        final android.view.View _decor = getWindow().getDecorView();\n'
      '        _decor.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {\n'
      '            @Override public boolean onPreDraw() {\n'
      '                _decor.getViewTreeObserver().removeOnPreDrawListener(this);\n'
      '                bg.znestorov.sofbus24.utils.PerfLog.log("vb_onCreate_to_draw", _tAct, "");\n'
      '                if (bg.znestorov.sofbus24.utils.PerfLog.tapNs > 0) {\n'
      '                    bg.znestorov.sofbus24.utils.PerfLog.log("tap_to_first_draw", bg.znestorov.sofbus24.utils.PerfLog.tapNs, "");\n'
      '                    bg.znestorov.sofbus24.utils.PerfLog.tapNs = 0;\n'
      '                }\n'
      '                return true;\n'
      '            }\n'
      '        });'),
     (r'    private void initRefreshFragmentInformation\(\) \{',
      '    private void initRefreshFragmentInformation() {\n        bg.znestorov.sofbus24.utils.PerfLog.refreshTapNs = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'    private void actionsOverStreetViewFields\(\) \{',
      '    private void actionsOverStreetViewFields() {\n        long _tSvF = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'        // Add the vehicle\'s extras information legend\n        if \(Utils\.areAdditionalExtrasAvailable\(context\)\) \{\n            vbTimeLegend\.setVisibility\(View\.VISIBLE\);\n            vbTimeLegend\.setText\(Html\.fromHtml\(getString\(R\.string\.vb_time_legend\)\)\);\n        \}\n    \}',
      '        if (Utils.areAdditionalExtrasAvailable(context)) {\n            vbTimeLegend.setVisibility(View.VISIBLE);\n            vbTimeLegend.setText(Html.fromHtml(getString(R.string.vb_time_legend)));\n        }\n        bg.znestorov.sofbus24.utils.PerfLog.log("vb_act_sv_fields", _tSvF, "");\n    }'),
     (r'    public void refreshVirtualBoardsTimeFragment\(\n            VirtualBoardsStationEntity newVBTimeStation, String vbTimeEmptyText\) \{',
      '    public void refreshVirtualBoardsTimeFragment(\n            VirtualBoardsStationEntity newVBTimeStation, String vbTimeEmptyText) {\n        long _tRef = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'        // Process the layout fields\n        actionsOnFragmentStart\(\);\n    \}',
      '        actionsOnFragmentStart();\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.log("vb_act_refresh_ui", _tRef, "");\n'
      '        if (bg.znestorov.sofbus24.utils.PerfLog.refreshTapNs > 0) {\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("vb_refresh_total", bg.znestorov.sofbus24.utils.PerfLog.refreshTapNs, "");\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.refreshTapNs = 0;\n'
      '        }\n    }'),
     (r'    private void loadLocationStreetView\(\) \{',
      '    private void loadLocationStreetView() {\n        final long _tSv = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'                    public void onLoadingFailed\(String imageUri, View view, FailReason failReason\) \{',
      '                    public void onLoadingFailed(String imageUri, View view, FailReason failReason) {\n'
      '                        bg.znestorov.sofbus24.utils.PerfLog.log("vb_sv_failed", _tSv, "type=" + (failReason == null ? "null" : failReason.getType()) + " cause=" + (failReason == null || failReason.getCause() == null ? "null" : failReason.getCause().getClass().getSimpleName()));'),
     (r'                    public void onLoadingComplete\(String imageUri, View view, Bitmap loadedImage\) \{',
      '                    public void onLoadingComplete(String imageUri, View view, Bitmap loadedImage) {\n'
      '                        bg.znestorov.sofbus24.utils.PerfLog.log("vb_sv_complete", _tSv, "w=" + (loadedImage == null ? 0 : loadedImage.getWidth()) + " h=" + (loadedImage == null ? 0 : loadedImage.getHeight()));'),
     (r'    private void isVirtualBoardsStationFavourite\(\) \{\n        favouritesDatasource\.open\(\);\n        isFavouriteStation = favouritesDatasource\.getStation\(vbTimeStation\) != null;\n        favouritesDatasource\.close\(\);',
      '    private void isVirtualBoardsStationFavourite() {\n'
      '        long _tIsFav = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        favouritesDatasource.open();\n'
      '        isFavouriteStation = favouritesDatasource.getStation(vbTimeStation) != null;\n'
      '        favouritesDatasource.close();\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.log("vb_act_is_fav", _tIsFav, "fav=" + isFavouriteStation);'))

# 6. VirtualBoardsTimeAdapter & TextViewWithImages
edit(P + 'virtualboards/VirtualBoardsTimeAdapter.java',
     (r'    public View getView\(int position, View convertView, ViewGroup parent\) \{',
      '    public View getView(int position, View convertView, ViewGroup parent) {\n        long _tRow = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'        return rowView;\n    \}',
      '        bg.znestorov.sofbus24.utils.PerfLog.log("vb_adapter_getView", _tRow, "pos=" + position + " reused=" + (convertView != null));\n        return rowView;\n    }'))

edit(P + 'utils/activity/TextViewWithImages.java',
     (r'    private static boolean addImages\(Context context, Spannable spannable, int height, int colour\) \{',
      '    private static boolean addImages(Context context, Spannable spannable, int height, int colour) {\n        long _tImg = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'        return hasChanges;\n    \}',
      '        bg.znestorov.sofbus24.utils.PerfLog.log("tv_images_add", _tImg, "changed=" + hasChanges + " len=" + spannable.length());\n        return hasChanges;\n    }'))

# 7. FavouritesStationFragment & Sofbus24DatabaseUtils dbCounter
edit(P + 'databases/Sofbus24DatabaseUtils.java',
     (r'    private static volatile int dbCounter;',
      '    private static volatile int dbCounter;\n    public static int getDbCounterForPerf() { return dbCounter; }'))

edit(P + 'favorites/FavouritesStationFragment.java',
     (r'    public void onResumeFragment\(Activity context\) \{',
      '    public void onResumeFragment(Activity context) {\n        long _tRes = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'            setEmptyListView\(\);\n        \}\n    \}',
      '            setEmptyListView();\n        }\n        bg.znestorov.sofbus24.utils.PerfLog.log("fav_onResumeFragment", _tRes, "count=" + favouritesStations.size());\n    }'),
     (r'    private List<StationEntity> loadFavouritesList\(String searchText\) \{\n        List<StationEntity> favouritesList;',
      '    private List<StationEntity> loadFavouritesList(String searchText) {\n        long _tLoad = bg.znestorov.sofbus24.utils.PerfLog.now();\n        List<StationEntity> favouritesList;'),
     (r'        return favouritesList;\n    \}',
      '        bg.znestorov.sofbus24.utils.PerfLog.log("fav_load_list", _tLoad, "count=" + favouritesList.size() + " search=" + (searchText != null));\n        return favouritesList;\n    }'),
     (r'            stationsDataSource\.open\(\);\n            StationEntity dbStation = stationsDataSource\.getStation\(station\);\n            VehicleTypeEnum stationType = dbStation != null \? dbStation\n                    \.getType\(\) : VehicleTypeEnum\.BTT;\n            stationsDataSource\.open\(\);',
      '            bg.znestorov.sofbus24.utils.PerfLog.val("db_counter_before_remove", "c=" + bg.znestorov.sofbus24.databases.Sofbus24DatabaseUtils.getDbCounterForPerf());\n'
      '            stationsDataSource.open();\n'
      '            StationEntity dbStation = stationsDataSource.getStation(station);\n'
      '            VehicleTypeEnum stationType = dbStation != null ? dbStation.getType() : VehicleTypeEnum.BTT;\n'
      '            stationsDataSource.open();\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.val("db_counter_after_remove", "c=" + bg.znestorov.sofbus24.databases.Sofbus24DatabaseUtils.getDbCounterForPerf());'))

# 8. ActivityUtils.setFavouritesStation
edit(P + 'utils/activity/ActivityUtils.java',
     (r'    public static void setFavouritesStation\(Activity context,\n                                            FavouritesDataSource favouritesDatasource,\n                                            StationEntity station,\n                                            ImageView favouritesImageView\) \{\n        favouritesImageView\.setImageResource\(\n                getFavouritesStationContent\(IMAGE_SRC, favouritesDatasource, station\)\);\n        favouritesImageView\.setContentDescription\(\n                context\.getString\(getFavouritesStationContent\(IMAGE_CONTENT_DESCRIPTION, favouritesDatasource, station\)\)\);\n    \}',
      '    public static void setFavouritesStation(Activity context,\n'
      '                                            FavouritesDataSource favouritesDatasource,\n'
      '                                            StationEntity station,\n'
      '                                            ImageView favouritesImageView) {\n'
      '        long _tSf = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        favouritesImageView.setImageResource(\n'
      '                getFavouritesStationContent(IMAGE_SRC, favouritesDatasource, station));\n'
      '        favouritesImageView.setContentDescription(\n'
      '                context.getString(getFavouritesStationContent(IMAGE_CONTENT_DESCRIPTION, favouritesDatasource, station)));\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.log("set_fav_station", _tSf, "stop=" + station.getNumber());\n'
      '    }'))

# 9. StationsDataSource queries
edit(P + 'databases/StationsDataSource.java',
     (r'    public List<StationEntity> getStationsViaSearch\(String searchText\) \{\n        List<StationEntity> stations = new ArrayList<StationEntity>\(\);',
      '    public List<StationEntity> getStationsViaSearch(String searchText) {\n        long _tQ = bg.znestorov.sofbus24.utils.PerfLog.now();\n        String _origQ = searchText;\n        List<StationEntity> stations = new ArrayList<StationEntity>();'),
     (r'            return stations;\n\n        \} catch \(Exception e\) \{\n            return stations;\n        \}\n    \}\n\n    /\*\*\n     \* Get all stations',
      '            bg.znestorov.sofbus24.utils.PerfLog.log("db_search_stations", _tQ, "q=" + _origQ + " rows=" + stations.size());\n            return stations;\n\n        } catch (Exception e) {\n            return stations;\n        }\n    }\n\n    /**\n     * Get all stations'),
     (r'    public List<StationEntity> getClosestStations\(Activity context,\n                                                  LatLng currentPosition, BigDecimal stationsRadius\) \{',
      '    public List<StationEntity> getClosestStations(Activity context,\n                                                  LatLng currentPosition, BigDecimal stationsRadius) {\n        long _tCm = bg.znestorov.sofbus24.utils.PerfLog.now();'),
     (r'            // Closing the Favourites DB\n            favouritesDatasource\.close\(\);\n            return stations;',
      '            favouritesDatasource.close();\n            bg.znestorov.sofbus24.utils.PerfLog.log("db_closest_map", _tCm, "rows=" + stations.size());\n            return stations;'),
     (r'    public List<StationEntity> getClosestStations\(LatLng currentPosition,\n                                                  int stationsToLoad, String searchText\) \{\n        List<StationEntity> stations = new ArrayList<StationEntity>\(\);',
      '    public List<StationEntity> getClosestStations(LatLng currentPosition,\n                                                  int stationsToLoad, String searchText) {\n        long _tCl = bg.znestorov.sofbus24.utils.PerfLog.now();\n        String _origCl = searchText;\n        List<StationEntity> stations = new ArrayList<StationEntity>();'),
     (r'            return stations;\n\n        \} catch \(Exception e\) \{\n            return stations;\n        \}\n    \}\n\n    /\*\*\n     \* Get the nearest stations from the DB to a location according to the\n     \* needed page\n     \*\n     \* @param currentPosition the current position\n     \* @param stationPage',
      '            bg.znestorov.sofbus24.utils.PerfLog.log("db_closest_list", _tCl, "q=" + _origCl + " rows=" + stations.size());\n            return stations;\n\n        } catch (Exception e) {\n            return stations;\n        }\n    }\n\n    /**\n     * Get the nearest stations from the DB to a location according to the\n     * needed page\n     *\n     * @param currentPosition the current position\n     * @param stationPage'),
     (r'    public List<StationEntity> getClosestStationsByPage\(LatLng currentPosition,\n                                                        int stationPage, String searchText\) \{\n        List<StationEntity> stations = new ArrayList<StationEntity>\(\);',
      '    public List<StationEntity> getClosestStationsByPage(LatLng currentPosition,\n                                                        int stationPage, String searchText) {\n        long _tCp = bg.znestorov.sofbus24.utils.PerfLog.now();\n        List<StationEntity> stations = new ArrayList<StationEntity>();'),
     (r'            return stations;\n\n        \} catch \(Exception e\) \{\n            return null;\n        \}',
      '            bg.znestorov.sofbus24.utils.PerfLog.log("db_closest_page", _tCp, "page=" + stationPage + " rows=" + stations.size());\n            return stations;\n\n        } catch (Exception e) {\n            return null;\n        }'))

# 10. ClosestStationsListFragment keystroke timing + Adapters getView timing
edit(P + 'closest/stations/list/ClosestStationsListFragment.java',
     (r'                    closestStationsSearchText = searchEditText\.getText\(\)\n                            \.toString\(\);\n                    setListFragmentAdapter\(\);',
      '                    closestStationsSearchText = searchEditText.getText().toString();\n'
      '                    long _tKey = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '                    setListFragmentAdapter();\n'
      '                    bg.znestorov.sofbus24.utils.PerfLog.log("cs_list_keystroke", _tKey, "q=" + closestStationsSearchText + " rows=" + searchStationList.size());'))

for adapter_path, tag in [
    (P + 'closest/stations/list/ClosestStationsListAdapter.java', 'cs_adapter_getView'),
    (P + 'virtualboards/VirtualBoardsAdapter.java', 'vb_search_adapter_getView'),
    (P + 'publictransport/PublicTransportAdapter.java', 'pt_adapter_getView'),
]:
    edit(adapter_path,
         (r'    public View getView\(int position, View convertView, ViewGroup parent\) \{',
          '    public View getView(int position, View convertView, ViewGroup parent) {\n        long _tGv = bg.znestorov.sofbus24.utils.PerfLog.now();'),
         (r'        return rowView;\n    \}',
          f'        bg.znestorov.sofbus24.utils.PerfLog.log("{tag}", _tGv, "pos=" + position + " reused=" + (convertView != null));\n        return rowView;\n    }}'))

# 11. RetrievePublicTransportDirectionApi: DB query vs Gson/SQLite cache write
edit(P + 'publictransport/RetrievePublicTransportDirectionApi.java',
     (r'        droidTransDataSource\.open\(\);',
      '        long _tSchDb = bg.znestorov.sofbus24.utils.PerfLog.now();\n        droidTransDataSource.open();'),
     (r'        droidTransDataSource\.close\(\);',
      '        droidTransDataSource.close();\n        bg.znestorov.sofbus24.utils.PerfLog.log("sched_dir_db", _tSchDb, "vehi=" + vehicle.getNumber() + " dirs=" + directionsList.size());'),
     (r'                ScheduleDatabaseUtils\.createOrUpdateVehicleScheduleCache\(\n                        context, vehicle, ptDirectionsEntity\);',
      '                long _tSchC = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '                ScheduleDatabaseUtils.createOrUpdateVehicleScheduleCache(\n                        context, vehicle, ptDirectionsEntity);\n'
      '                bg.znestorov.sofbus24.utils.PerfLog.log("sched_cache_write", _tSchC, "vehi=" + vehicle.getNumber());'))

# 12. RetrieveCurrentLocation
edit(P + 'closest/stations/map/RetrieveCurrentLocation.java',
     (r'    private volatile boolean isAnyProviderEnabled;',
      '    private volatile boolean isAnyProviderEnabled;\n    private long _tLoc;'),
     (r'        createLoadingView\(\);',
      '        _tLoc = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.val("loc_start", "type=" + retrieveCurrentLocationType);\n'
      '        createLoadingView();'),
     (r'            actionsOnLocationFound\(\);',
      '            bg.znestorov.sofbus24.utils.PerfLog.log("loc_found", _tLoc, "type=" + retrieveCurrentLocationType);\n            actionsOnLocationFound();'),
     (r'            actionsOnCancelled\(\);',
      '            bg.znestorov.sofbus24.utils.PerfLog.log("loc_cancelled", _tLoc, "type=" + retrieveCurrentLocationType);\n            actionsOnCancelled();'),
     (r'            if \(NETWORK_PROVIDER\.equals\(provider\) && !isValidLocation\) \{\n                this\.isValidLocation = true;\n                return;\n            \}',
      '            if (NETWORK_PROVIDER.equals(provider) && !isValidLocation) {\n                bg.znestorov.sofbus24.utils.PerfLog.log("loc_first_net_ignored", _tLoc, "");\n                this.isValidLocation = true;\n                return;\n            }'))

# 13. ClosestStationsMap
edit(P + 'main/ClosestStationsMap.java',
     (r'    public void onMapReady\(GoogleMap map\) \{\n        csMap = map;',
      '    public void onMapReady(GoogleMap map) {\n        csMap = map;\n        bg.znestorov.sofbus24.utils.PerfLog.val("map_onReady", "home=" + isCSMapHomeScreen);'),
     (r'                        if \(previousLocation == null\) \{',
      '                        bg.znestorov.sofbus24.utils.PerfLog.val("map_fallback_handler", "prevNull=" + (previousLocation == null));\n                        if (previousLocation == null) {'),
     (r'        protected List<StationEntity> doInBackground\(Void\.\.\. params\) \{\n            if \(location != null\) \{\n                return getClosestStations\(location\);\n            \} else \{\n                return getFavouritesStations\(\);\n            \}\n        \}',
      '        protected List<StationEntity> doInBackground(Void... params) {\n'
      '            long _tBg = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '            List<StationEntity> _r = (location != null) ? getClosestStations(location) : getFavouritesStations();\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("map_load_bg", _tBg, "favs=" + (location == null) + " rows=" + _r.size());\n'
      '            return _r;\n'
      '        }'),
     (r'            vehiclesDatasource\.open\(\);\n\n            if \(location != null\) \{\n                visualizeClosestStations\(location, stationsList\);\n            \} else \{\n                visualizeFavouritesStations\(stationsList\);\n            \}\n\n            vehiclesDatasource\.close\(\);',
      '            long _tUi = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '            vehiclesDatasource.open();\n'
      '            if (location != null) {\n'
      '                visualizeClosestStations(location, stationsList);\n'
      '            } else {\n'
      '                visualizeFavouritesStations(stationsList);\n'
      '            }\n'
      '            vehiclesDatasource.close();\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("map_load_ui", _tUi, "favs=" + (location == null) + " rows=" + stationsList.size() + " totalMarkers=" + markersAndStations.size());'))

# 14. DroidTrans wheel cascade
edit(P + 'main/DroidTrans.java',
     (r'    private Location userLocation;',
      '    private Location userLocation;\n    private int _dirCalls, _statCalls;'),
     (r'        updateVehicleWheels\(\);\n        setVehicleWheelsListeners\(\);\n        setVehicleWheelsState\(\);',
      '        long _tDt = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        _dirCalls = 0; _statCalls = 0;\n'
      '        updateVehicleWheels();\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.log("dt_init_wheels", _tDt, "dirs=" + _dirCalls + " stats=" + _statCalls);\n'
      '        setVehicleWheelsListeners();\n'
      '        long _tDtSt = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '        _dirCalls = 0; _statCalls = 0;\n'
      '        setVehicleWheelsState();\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.log("dt_set_state", _tDtSt, "dirs=" + _dirCalls + " stats=" + _statCalls);'),
     (r'        droidtransDatasource\.open\(\);\n        vehicleDirections = droidtransDatasource\.getVehicleDirections\(',
      '        _dirCalls++;\n        droidtransDatasource.open();\n        vehicleDirections = droidtransDatasource.getVehicleDirections('),
     (r'        droidtransDatasource\.open\(\);\n        vehicleStations = droidtransDatasource\.getVehicleStations\(',
      '        _statCalls++;\n        droidtransDatasource.open();\n        vehicleStations = droidtransDatasource.getVehicleStations('))

# 15. History double load & CheckForUpdatesAsync
edit(P + 'main/History.java',
     (r'        protected ArrayList<HistoryEntity> doInBackground\(Void\.\.\. params\) \{\n            return HistoryOfSearches\.getInstance\(context\)\.getHistoryOfSearches\(\n                    context\);\n        \}',
      '        protected ArrayList<HistoryEntity> doInBackground(Void... params) {\n'
      '            long _tH = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
      '            ArrayList<HistoryEntity> _r = HistoryOfSearches.getInstance(context).getHistoryOfSearches(context);\n'
      '            bg.znestorov.sofbus24.utils.PerfLog.log("history_load", _tH, "count=" + _r.size());\n'
      '            return _r;\n'
      '        }'))

edit(P + 'updates/check/CheckForUpdatesAsync.java',
     (r'    protected ConfigEntity doInBackground\(Void\.\.\. params\) \{\n        ConfigEntity appConfig = null;',
      '    protected ConfigEntity doInBackground(Void... params) {\n        long _tU = bg.znestorov.sofbus24.utils.PerfLog.now();\n        bg.znestorov.sofbus24.utils.PerfLog.val("upd_start", "type=" + updateType);\n        ConfigEntity appConfig = null;'),
     (r'        return appConfig;\n    \}',
      '        bg.znestorov.sofbus24.utils.PerfLog.log("upd_done", _tU, "type=" + updateType + " ok=" + (appConfig != null));\n        return appConfig;\n    }'))

print(f"Instrumented successfully for mode={mode}")
