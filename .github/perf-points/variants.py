# Applies instrumentation + optional experimental optimization variant to upstream/master.
# Variants:
#   base, same       -> identical instrumented upstream/master (local mock server)
#   stop_opt         -> stop open, refresh, return-to-favourites, keep-alive, offline retry, remove-fav DB leak
#   lists_sched_opt  -> cached fav set in adapters, SQLite indexes, skip redundant schedule cache write, pagination fix
#   loc_map_opt      -> instant recent location, skip wasted Map pre-wait, BG marker types + cache, DroidTrans cascade
#   apk_apache_gcm   -> remove only dead org.apache.http.client + play-services-gcm (APK size check)
#   apk_all_libs     -> remove all unused/dead libs (material, multidex, lifecycle-process, apache-http, gcm)
#   apk_imgs         -> convert bkg_home_screen_select.png to WebP q=90 + strip sofbus24_tabs_pattern.png metadata
#   apk_all          -> apk_all_libs + apk_imgs
import os
import re
import subprocess
import sys

P = 'sofbus24/src/main/java/bg/znestorov/sofbus24/'
variant = sys.argv[1]


def edit(path, *changes):
    text = open(path, encoding='utf-8').read()
    for old, new in changes:
        text, count = re.subn(old, lambda m: new, text, flags=re.S)
        assert count >= 1, (path, old)
    open(path, 'w', encoding='utf-8').write(text)


def add_sqlite_indexes():
    edit(P + 'databases/Sofbus24SQLite.java',
         (r'        // Close the streams\n        myOutput\.flush\(\);\n        myOutput\.close\(\);\n        myInput\.close\(\);\n    \}',
          '        myOutput.flush();\n        myOutput.close();\n        myInput.close();\n'
          '        ensureIndexes();\n    }\n\n'
          '    public void ensureIndexes() {\n'
          '        android.database.sqlite.SQLiteDatabase db = null;\n'
          '        try {\n'
          '            db = getWritableDatabase();\n'
          '            db.execSQL("CREATE INDEX IF NOT EXISTS idx_stat_number ON SOF_STAT(STAT_NUMBER)");\n'
          '            db.execSQL("CREATE INDEX IF NOT EXISTS idx_stat_ext_id ON SOF_STAT(STAT_SKGT_EXT_ID)");\n'
          '            db.execSQL("CREATE INDEX IF NOT EXISTS idx_vest_stat ON SOF_VEST(FK_VEST_STAT_ID)");\n'
          '            db.execSQL("CREATE INDEX IF NOT EXISTS idx_vest_vehi_dir ON SOF_VEST(FK_VEST_VEHI_ID, VEST_DIRECTION)");\n'
          '            db.execSQL("CREATE INDEX IF NOT EXISTS idx_vehi_type_num ON SOF_VEHI(VEHI_TYPE, VEHI_NUMBER)");\n'
          '        } catch (Exception ignored) {\n'
          '        } finally {\n'
          '            if (db != null) db.close();\n'
          '        }\n'
          '    }'),
         (r'        if \(!dbExist\) \{\n            try \{\n                copyDataBase\(is\);\n            \} catch \(IOException e\) \{\n                throw new Error\("Error copying database: \\n"\n                        \+ e\.getStackTrace\(\)\);\n            \}\n        \}',
          '        if (!dbExist) {\n            try {\n                copyDataBase(is);\n            } catch (IOException e) {\n                throw new Error("Error copying database: \\n" + e.getStackTrace());\n            }\n        } else {\n            ensureIndexes();\n        }'))


def add_lightweight_fav_methods():
    edit(P + 'databases/FavouritesDataSource.java',
         (r'    public StationEntity getStation\(StationEntity station\) \{',
          '    public boolean isFavourite(String stationNumber) {\n'
          '        try (Cursor cursor = database.rawQuery("SELECT 1 FROM " + FavouritesSQLite.TABLE_FAVOURITES + " WHERE " + FavouritesSQLite.COLUMN_NUMBER + " = ? LIMIT 1", new String[]{stationNumber})) {\n'
          '            return cursor.moveToFirst();\n'
          '        } catch (Exception e) {\n'
          '            return false;\n'
          '        }\n'
          '    }\n\n'
          '    public java.util.HashSet<String> getAllFavouriteNumbers() {\n'
          '        java.util.HashSet<String> ids = new java.util.HashSet<>();\n'
          '        try (Cursor cursor = database.rawQuery("SELECT " + FavouritesSQLite.COLUMN_NUMBER + " FROM " + FavouritesSQLite.TABLE_FAVOURITES, null)) {\n'
          '            while (cursor.moveToNext()) {\n'
          '                ids.add(Utils.formatNumberOfDigits(cursor.getString(0), 4));\n'
          '            }\n'
          '        } catch (Exception ignored) {\n'
          '        }\n'
          '        return ids;\n'
          '    }\n\n'
          '    public StationEntity getStation(StationEntity station) {'))


def strip_dead_apache_and_gcm():
    edit('sofbus24/build.gradle',
         (r'[^\n]*org\.jbundle\.util\.osgi\.wrapped[^\n]*\n', ''),
         (r'[^\n]*play-services-gcm[^\n]*\n', ''))
    edit('sofbus24/src/main/AndroidManifest.xml',
         (r'        <!-- Google Cloud Messaging -->.*?<service android:name="bg\.znestorov\.sofbus24\.main\.GcmMessageHandler" />', ''),
         (r'    <!-- GOOGLE CLOUD MESSAGING PERMISSIONS -->.*?<uses-permission android:name="com\.google\.android\.c2dm\.permission\.RECEIVE" />', ''))
    edit(P + 'utils/activity/ActivityUtils.java',
         (r'import org\.apache\.http\.[^\n]*\n', ''),
         (r'    /\*\*\n     \* Encoding is determined by BasicResponseHandler\..*?        \};\n    \}\n', ''))
    for rel in [
        'publictransport/RetrievePublicTransportDirection.java',
        'publictransport/RetrievePublicTransportStation.java',
        'publictransport/ChooseTimeRetrievalDialog.java',
        'route/changes/RetrieveRouteChangesNews.java',
        'main/GcmBroadcastReceiver.java',
        'main/GcmMessageHandler.java',
        'gcm/RetrieveRegId.java',
        'utils/Devices.java',
    ]:
        p = P + rel
        if os.path.exists(p):
            os.remove(p)


def strip_other_unused_libs():
    edit('sofbus24/build.gradle',
         (r'[^\n]*multidex[^\n]*\n', ''),
         (r'[^\n]*multiDexEnabled[^\n]*\n', ''),
         (r'[^\n]*com\.google\.android\.material[^\n]*\n',
          "    implementation 'androidx.documentfile:documentfile:1.0.1'\n"),
         (r'[^\n]*lifecycle-process[^\n]*\n', ''))
    edit(P + 'permissions/PermissionsUtils.java',
         (r'import androidx\.lifecycle\.ProcessLifecycleOwner;\n', ''),
         (r'import bg\.znestorov\.sofbus24\.utils\.activity\.AppLifecycleListener;\n', ''),
         (r'    public static AppLifecycleListener addLifecycleObserver\(.*?\n    \}\n', ''),
         (r'    public static void removeLifecycleObserver\(.*?\n    \}\n', ''))
    p = P + 'utils/activity/AppLifecycleListener.java'
    if os.path.exists(p):
        os.remove(p)


def optimize_images():
    # Convert 5 densities of bkg_home_screen_select.png to WebP (q=90) and strip metadata from 2x2 sofbus24_tabs_pattern.png
    from PIL import Image
    for d in ['drawable-mdpi', 'drawable-hdpi', 'drawable-xhdpi', 'drawable-xxhdpi', 'drawable-xxxhdpi']:
        src = f'sofbus24/src/main/res/{d}/bkg_home_screen_select.png'
        dst = f'sofbus24/src/main/res/{d}/bkg_home_screen_select.webp'
        im = Image.open(src)
        im.save(dst, 'WEBP', quality=90, method=6)
        os.remove(src)
    # Strip 47.8 KB Fireworks metadata from 2x2 sofbus24_tabs_pattern.png
    pat = 'sofbus24/src/main/res/drawable/sofbus24_tabs_pattern.png'
    im = Image.open(pat)
    im.save(pat, 'PNG', optimize=True)


# APK-only size variants do NOT need runtime instrumentation
if variant.startswith('apk_'):
    edit('sofbus24/build.gradle',
         (r'    buildTypes \{',
          '    buildTypes {\n        debug {\n            debuggable false\n            profileable true\n        }'))
    if variant == 'apk_apache_gcm':
        strip_dead_apache_and_gcm()
    elif variant == 'apk_all_libs':
        strip_dead_apache_and_gcm()
        strip_other_unused_libs()
    elif variant == 'apk_imgs':
        optimize_images()
    elif variant == 'apk_all':
        strip_dead_apache_and_gcm()
        strip_other_unused_libs()
        optimize_images()
    elif variant == 'apk_base':
        pass
    else:
        raise SystemExit(f"Unknown apk variant: {variant}")
    print(f"Prepared APK size variant={variant}")
    sys.exit(0)

# Runtime benchmark variants: apply Stage 1 instrumentation (local mode) FIRST
# so base, same, and every opt variant have IDENTICAL measurement points!
sys.argv[1] = 'local'
import instrument  # noqa: E402,F401

# Also log Utils.checkForUpdate decision to verify SERIAL_EXECUTOR contention cleanly
edit(P + 'utils/Utils.java',
     (r'            if \(haveInternetConnection\n                    && \(isFirstOrDelayedUpdate \|\| \(isDayForUpdate && !isUpdateAlreadyChecked\)\)\) \{',
      '            bg.znestorov.sofbus24.utils.PerfLog.val("check_upd_eval", "type=" + updateType + " net=" + haveInternetConnection + " first=" + isFirstOrDelayedUpdate + " day=" + isDayForUpdate + " done=" + isUpdateAlreadyChecked);\n'
      '            if (haveInternetConnection\n                    && (isFirstOrDelayedUpdate || (isDayForUpdate && !isUpdateAlreadyChecked))) {'))

# Track map tap-to-markers-ready time on all variants
edit(P + 'utils/PerfLog.java',
     (r'    public static volatile long refreshTapNs;',
      '    public static volatile long refreshTapNs;\n    public static volatile long mapStartNs;'))

edit(P + 'utils/activity/ActivityUtils.java',
     (r'    public static void startClosestStationsMap\(FragmentActivity context,\n                                               FragmentManager fragmentManager, boolean isDirectStart\) \{',
      '    public static void startClosestStationsMap(FragmentActivity context,\n                                               FragmentManager fragmentManager, boolean isDirectStart) {\n'
      '        bg.znestorov.sofbus24.utils.PerfLog.mapStartNs = bg.znestorov.sofbus24.utils.PerfLog.now();'))

edit(P + 'main/ClosestStationsMap.java',
     (r'            bg\.znestorov\.sofbus24\.utils\.PerfLog\.log\("map_load_ui", _tUi, "favs=" \+ \(location == null\) \+ " rows=" \+ stationsList\.size\(\) \+ " totalMarkers=" \+ markersAndStations\.size\(\)\);',
      '            bg.znestorov.sofbus24.utils.PerfLog.log("map_load_ui", _tUi, "favs=" + (location == null) + " rows=" + stationsList.size() + " totalMarkers=" + markersAndStations.size());\n'
      '            if (location != null && bg.znestorov.sofbus24.utils.PerfLog.mapStartNs > 0) {\n'
      '                bg.znestorov.sofbus24.utils.PerfLog.log("map_tap_to_markers", bg.znestorov.sofbus24.utils.PerfLog.mapStartNs, "rows=" + stationsList.size());\n'
      '                bg.znestorov.sofbus24.utils.PerfLog.mapStartNs = 0;\n'
      '            }'))

if variant in ('base', 'same'):
    print(f"Prepared control variant={variant}")
    sys.exit(0)

if variant == 'stop_opt':
    add_sqlite_indexes()
    add_lightweight_fav_methods()

    # 1. Remove 150 ms dead sleep in FavouritesStationAdapter + conditional setFavouritesChanged + single-open FavouritesDataSource
    edit(P + 'favorites/FavouritesStationAdapter.java',
         (r'        barView\.setOnClickListener\(new OnClickListener\(\) \{\n            @Override\n            public void onClick\(View v\) \{\n                bg\.znestorov\.sofbus24\.utils\.PerfLog\.tapNs = bg\.znestorov\.sofbus24\.utils\.PerfLog\.now\(\);.*?handler\.postDelayed\(r, 150\);\n            \}\n        \}\);',
          '        barView.setOnClickListener(new OnClickListener() {\n'
          '            @Override\n'
          '            public void onClick(View v) {\n'
          '                bg.znestorov.sofbus24.utils.PerfLog.tapNs = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
          '                onChooseStation(station);\n'
          '            }\n'
          '        });'),
         (r'        // Request an update of the Favorites Fragment\n        globalContext\.setFavouritesChanged\(true\);',
          '        SortTypeEnum _st = FavouritesPreferences.getFavouritesSortType(context);\n'
          '        if (_st == SortTypeEnum.DATE_LAST_ACCESS_ASC || _st == SortTypeEnum.DATE_LAST_ACCESS_DESC\n'
          '                || _st == SortTypeEnum.USAGE_COUNT_ASC || _st == SortTypeEnum.USAGE_COUNT_DESC) {\n'
          '            globalContext.setFavouritesChanged(true);\n'
          '        }'),
         (r'        this\.imageLoader\.init\(ActivityUtils\.initImageLoader\(context\)\);',
          '        if (!this.imageLoader.isInited()) {\n'
          '            this.imageLoader.init(ActivityUtils.initImageLoader(context.getApplicationContext()));\n'
          '        }'))

    # Open StationsDataSource once per getAllStationsSorted cursor loop
    edit(P + 'databases/FavouritesDataSource.java',
         (r'        try \(Cursor cursor = database\.query\(FavouritesSQLite\.TABLE_FAVOURITES,\n                allColumns, null, null, null, null, orderBy\)\) \{\n\n            // Iterating the cursor and fill the empty List<Station>\n            cursor\.moveToFirst\(\);\n            while \(!cursor\.isAfterLast\(\)\) \{\n                StationEntity station = cursorToStation\(cursor\);\n                stations\.add\(station\);\n                cursor\.moveToNext\(\);\n            \}\n            return stations;\n\n        \} catch \(Exception e\) \{\n            return stations;\n        \}',
          '        StationsDataSource _batchStations = new StationsDataSource(context);\n'
          '        try (Cursor cursor = database.query(FavouritesSQLite.TABLE_FAVOURITES,\n'
          '                allColumns, null, null, null, null, orderBy)) {\n'
          '            _batchStations.open();\n'
          '            cursor.moveToFirst();\n'
          '            while (!cursor.isAfterLast()) {\n'
          '                StationEntity station = cursorToStation(cursor, _batchStations);\n'
          '                stations.add(station);\n'
          '                cursor.moveToNext();\n'
          '            }\n'
          '            return stations;\n'
          '        } catch (Exception e) {\n'
          '            return stations;\n'
          '        } finally {\n'
          '            _batchStations.close();\n'
          '        }'),
         (r'    private StationEntity cursorToStation\(Cursor cursor\) \{',
          '    private StationEntity cursorToStation(Cursor cursor) {\n        return cursorToStation(cursor, null);\n    }\n\n    private StationEntity cursorToStation(Cursor cursor, StationsDataSource reusedStations) {'),
         (r'        // Get the station type\n        StationEntity dbStation = getDbStation\(stationNumber\);',
          '        StationEntity dbStation = reusedStations != null ? reusedStations.getStation(stationNumber) : getDbStation(stationNumber);'))

    # 2. Fix open()/open() typo in FavouritesStationFragment.java:267
    edit(P + 'favorites/FavouritesStationFragment.java',
         (r'            VehicleTypeEnum stationType = dbStation != null \? dbStation\.getType\(\) : VehicleTypeEnum\.BTT;\n            stationsDataSource\.open\(\);',
          '            VehicleTypeEnum stationType = dbStation != null ? dbStation.getType() : VehicleTypeEnum.BTT;\n            stationsDataSource.close();'))

    # 3. SkgtCookiesCacheUtils: drain body + drop disconnect() for HTTP/1.1 keep-alive
    edit(P + 'utils/SkgtCookiesCacheUtils.java',
         (r'            List<String> cookies = connection\.getHeaderFields\(\)\.get\("Set-Cookie"\);\n            if \(cookies != null\) \{\n                processCookies\(cookies\);\n            \}\n        \} finally \{\n            connection\.disconnect\(\);\n        \}',
          '            List<String> cookies = connection.getHeaderFields().get("Set-Cookie");\n'
          '            if (cookies != null) {\n'
          '                processCookies(cookies);\n'
          '            }\n'
          '            try (java.io.InputStream _in = (_code >= 400 ? connection.getErrorStream() : connection.getInputStream())) {\n'
          '                if (_in != null) {\n'
          '                    byte[] _buf = new byte[4096];\n'
          '                    while (_in.read(_buf) != -1) {}\n'
          '                }\n'
          '            } catch (IOException ignored) {}\n'
          '        } finally {\n'
          '            // Keep connection alive in pool\n'
          '        }'))

    # 4. RetrieveVirtualBoardsApi: move main-thread getStation into doInBackground, no offline retry, THREAD_POOL_EXECUTOR
    edit(P + 'virtualboards/RetrieveVirtualBoardsApi.java',
         (r'        // Retrieve the full station information \(station taken from Favourites or other place\)\n        if \(htmlRequestCode != HtmlRequestCodesEnum\.MULTIPLE_RESULTS && station != null\) \{.*?\n        \}\n',
          '        // Station lookup moved to background thread\n'),
         (r'        retrieveSumcInformation\.execute\(\);',
          '        retrieveSumcInformation.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);'),
         (r'                if \(htmlRequestCode != HtmlRequestCodesEnum\.MULTIPLE_RESULTS\) \{\n\n                    VirtualBoardsStationEntity vbTimeStation = retrieveArrivals\(\);',
          '                if (htmlRequestCode != HtmlRequestCodesEnum.MULTIPLE_RESULTS) {\n'
          '                    if (station != null) {\n'
          '                        long _tBgSt = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
          '                        StationEntity dbStation = null;\n'
          '                        try {\n'
          '                            stationsDatasource.open();\n'
          '                            dbStation = stationsDatasource.getStation(station);\n'
          '                            stationsDatasource.close();\n'
          '                            isStationMissing = dbStation == null;\n'
          '                        } catch (SQLException ignored) {}\n'
          '                        bg.znestorov.sofbus24.utils.PerfLog.log("vb_bg_getStation", _tBgSt, "stop=" + station.getNumber());\n'
          '                        if (dbStation != null) station = dbStation; else setMissingStationType();\n'
          '                    }\n'
          '                    VirtualBoardsStationEntity vbTimeStation = retrieveArrivals();'),
         (r'                // Do not make the user wait twice for a site that does not answer\n                if \(isCancelled\(\) \|\| e instanceof SocketTimeoutException\) \{\n                    throw e;\n                \}',
          '                if (isCancelled() || e instanceof SocketTimeoutException || e instanceof UnknownHostException) {\n'
          '                    throw e;\n'
          '                }'),
         (r'                bg\.znestorov\.sofbus24\.utils\.PerfLog\.val\("vb_retry", "ex=" \+ e\.getClass\(\)\.getSimpleName\(\) \+ " msg=" \+ e\.getMessage\(\)\);\n                SkgtCookiesCacheUtils\.clearCookiesCache\(\);',
          '                if (e instanceof UnknownHostException) {\n'
          '                    throw e;\n'
          '                }\n'
          '                bg.znestorov.sofbus24.utils.PerfLog.val("vb_retry", "ex=" + e.getClass().getSimpleName() + " msg=" + e.getMessage());\n'
          '                SkgtCookiesCacheUtils.clearCookiesCache();'))

    # 5. ProcessVirtualBoardsApi: single open StationsDataSource + in-memory ScheduleLoadVehicles lookup + hoisted date/Calendar
    edit(P + 'virtualboards/ProcessVirtualBoardsApi.java',
         (r'    private long _statDbNs, _vehiDbNs, _infoNs;',
          '    private long _statDbNs, _vehiDbNs, _infoNs;\n'
          '    private final String _currentTimeStr;\n'
          '    private final java.util.Calendar _cal;\n'
          '    private final java.util.HashMap<String, VehicleEntity> _vehiCache = new java.util.HashMap<>();'),
         (r'        this\.language = LanguageChange\.getUserLocale\(context\);\n    \}',
          '        this.language = LanguageChange.getUserLocale(context);\n'
          '        this._currentTimeStr = DateFormat.format("kk:mm", currentDate).toString();\n'
          '        this._cal = Calendar.getInstance();\n'
          '        bg.znestorov.sofbus24.schedule.ScheduleLoadVehicles slv = bg.znestorov.sofbus24.schedule.ScheduleLoadVehicles.getInstance(context);\n'
          '        if (slv != null) {\n'
          '            for (int _t = 0; _t < 4; _t++) {\n'
          '                for (VehicleEntity _v : slv.getVehiclesList(_t)) {\n'
          '                    _vehiCache.put(_v.getType().name() + "#" + _v.getNumber().toUpperCase(java.util.Locale.US), _v);\n'
          '                }\n'
          '            }\n'
          '        }\n    }'),
         (r'        ArrayList<VehicleEntity> stationVehicles = new ArrayList<>\(\);\n        long _tLoop = bg\.znestorov\.sofbus24\.utils\.PerfLog\.now\(\);',
          '        ArrayList<VehicleEntity> stationVehicles = new ArrayList<>();\n        long _tLoop = bg.znestorov.sofbus24.utils.PerfLog.now();\n        stationsDataSource.open();\n        try {'),
         (r'        bg\.znestorov\.sofbus24\.utils\.PerfLog\.log\("vb_parse_breakdown".*?\n        return stationVehicles;\n    \}',
          '        } finally {\n            stationsDataSource.close();\n        }\n'
          '        bg.znestorov.sofbus24.utils.PerfLog.log("vb_parse_breakdown", _tLoop, String.format(java.util.Locale.US, "lines=%d statDbMs=%.3f vehiDbMs=%.3f infoMs=%.3f", stationVehicles.size(), _statDbNs / 1e6, _vehiDbNs / 1e6, _infoNs / 1e6));\n'
          '        return stationVehicles;\n    }'),
         (r'        stationsDataSource\.open\(\);\n        StationEntity dbStation = stationsDataSource\.getStationViaExtId\(lastStopExtId\);\n        direction = dbStation != null \? "⮕ " \+ dbStation\.getName\(\) : direction;\n        stationsDataSource\.close\(\);',
          '        StationEntity dbStation = stationsDataSource.getStationViaExtId(lastStopExtId);\n'
          '        direction = dbStation != null ? "⮕ " + dbStation.getName() : direction;'),
         (r'        VehicleEntity vehicle = null;\n        for \(VehicleEntity dbVehicle : getDbVehicles\(name, type\)\) \{\n            if \(name\.equalsIgnoreCase\(dbVehicle\.getNumber\(\)\)\) \{\n                vehicle = dbVehicle;\n                break;\n            \}\n        \}',
          '        long _tVh = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
          '        VehicleEntity _cached = _vehiCache.get(type.name() + "#" + name.toUpperCase(java.util.Locale.US));\n'
          '        VehicleEntity vehicle = null;\n'
          '        if (_cached != null) {\n'
          '            vehicle = new VehicleEntity(_cached.getNumber(), _cached.getType(), direction);\n'
          '            vehicle.setSkgtLineId(_cached.getSkgtLineId());\n'
          '            vehicle.setSkgtName(_cached.getSkgtName());\n'
          '            vehicle.setSkgtExtId(_cached.getSkgtExtId());\n'
          '            vehicle.setSkgtType(_cached.getSkgtType());\n'
          '        }\n'
          '        _vehiDbNs += (bg.znestorov.sofbus24.utils.PerfLog.now() - _tVh);'),
         (r'        String currentTime = DateFormat\.format\("kk:mm", currentDate\)\.toString\(\);\n\n        Calendar calendar = Calendar\.getInstance\(\);\n        calendar\.setTime\(currentDate\);\n        calendar\.add\(Calendar\.MINUTE, Integer\.parseInt\(arrivalTimeInterval\)\);\n        String arrivalTime = DateFormat\.format\("kk:mm", calendar\.getTime\(\)\)\.toString\(\);',
          '        String currentTime = _currentTimeStr;\n'
          '        _cal.setTime(currentDate);\n'
          '        _cal.add(Calendar.MINUTE, Integer.parseInt(arrivalTimeInterval));\n'
          '        int _h = _cal.get(Calendar.HOUR_OF_DAY);\n'
          '        if (_h == 0) _h = 24;\n'
          '        int _m = _cal.get(Calendar.MINUTE);\n'
          '        String arrivalTime = (_h < 10 ? "0" : "") + _h + ":" + (_m < 10 ? "0" : "") + _m;'))

    # 6. VirtualBoardsTime: remove duplicate actionsOverStreetViewFields on open, don't reload SV/legend on refresh, guard ImageLoader.init, lightweight isFavourite
    edit(P + 'main/VirtualBoardsTime.java',
         (r'        vbTimeLegend = \(TextViewWithImages\) findViewById\(R\.id\.vb_time_legend\);\n        actionsOverStreetViewFields\(\);',
          '        vbTimeLegend = (TextViewWithImages) findViewById(R.id.vb_time_legend);'),
         (r'        // Refresh the time of info retrieval\n        vbTimeCurrentTime\.setText\(String\.format\(\n                getString\(R\.string\.vb_time_current_time\),\n                vbTimeStation != null \? vbTimeStation\.getTime\(context\) : "---"\)\);\n\n        // Refresh the fragment\n        VirtualBoardsTimeFragment vbTimeFragment = \(\(VirtualBoardsTimeFragment\) getSupportFragmentManager\(\)\n                \.findFragmentByTag\(FRAGMENT_TAG_NAME\)\);\n        if \(vbTimeFragment != null\) \{\n            vbTimeFragment\.onFragmentRefresh\(newVBTimeStation, vbTimeEmptyText\);\n        \}\n\n        actionsOnFragmentStart\(\);',
          '        if (vbTimeStation != null && newVBTimeStation != null) {\n'
          '            vbTimeStation.setVirtualBoardsTimeStation(newVBTimeStation);\n'
          '        }\n'
          '        VirtualBoardsTimeFragment vbTimeFragment = ((VirtualBoardsTimeFragment) getSupportFragmentManager()\n'
          '                .findFragmentByTag(FRAGMENT_TAG_NAME));\n'
          '        if (vbTimeFragment != null) {\n'
          '            vbTimeFragment.onFragmentRefresh(newVBTimeStation, vbTimeEmptyText);\n'
          '        }\n'
          '        vbTimeCurrentTime.setText(String.format(\n'
          '                getString(R.string.vb_time_current_time),\n'
          '                getStationTime()));\n'
          '        this.vbTimeFragment.setVisibility(View.VISIBLE);\n'
          '        vbTimeLoading.setVisibility(View.GONE);'),
         (r'        ImageLoader imageLoader = ImageLoader\.getInstance\(\);\n        imageLoader\.init\(ActivityUtils\.initImageLoader\(context\)\);',
          '        ImageLoader imageLoader = ImageLoader.getInstance();\n        if (!imageLoader.isInited()) {\n            imageLoader.init(ActivityUtils.initImageLoader(context.getApplicationContext()));\n        }'),
         (r'        isFavouriteStation = favouritesDatasource\.getStation\(vbTimeStation\) != null;',
          '        isFavouriteStation = vbTimeStation != null && favouritesDatasource.isFavourite(vbTimeStation.getNumber());'))

    # 7. TextViewWithImages: static Pattern + cached resource IDs & Drawable ConstantState
    edit(P + 'utils/activity/TextViewWithImages.java',
         (r'    private static final String STRING = "string";',
          '    private static final String STRING = "string";\n'
          '    private static final Pattern COMPILED_PATTERN = Pattern.compile(PATTERN);\n'
          '    private static final java.util.HashMap<String, Integer> RES_ID_CACHE = new java.util.HashMap<>();\n'
          '    private static final java.util.HashMap<Integer, Drawable.ConstantState> DRAWABLE_CACHE = new java.util.HashMap<>();'),
         (r'        final Pattern refImg = Pattern\.compile\(PATTERN\);',
          '        final Pattern refImg = COMPILED_PATTERN;'),
         (r'            final int id = context\.getResources\(\)\.getIdentifier\(resName, DRAWABLE, context\.getPackageName\(\)\);\n            final int descriptionId = context\.getResources\(\)\.getIdentifier\(resDescription, STRING, context\.getPackageName\(\)\);',
          '            Integer _cid = RES_ID_CACHE.get(resName);\n'
          '            if (_cid == null) { _cid = context.getResources().getIdentifier(resName, DRAWABLE, context.getPackageName()); RES_ID_CACHE.put(resName, _cid); }\n'
          '            final int id = _cid;\n'
          '            Integer _did = RES_ID_CACHE.get(resDescription);\n'
          '            if (_did == null) { _did = context.getResources().getIdentifier(resDescription, STRING, context.getPackageName()); RES_ID_CACHE.put(resDescription, _did); }\n'
          '            final int descriptionId = _did;'),
         (r'    private static ImageSpan makeImageSpan\(Context context, int drawableResourceId, int height, int colour\) \{\n        Drawable drawable = ContextCompat\.getDrawable\(context, drawableResourceId\);\n        drawable\.mutate\(\);',
          '    private static ImageSpan makeImageSpan(Context context, int drawableResourceId, int height, int colour) {\n'
          '        Drawable.ConstantState cs = DRAWABLE_CACHE.get(drawableResourceId);\n'
          '        Drawable drawable;\n'
          '        if (cs != null) {\n'
          '            drawable = cs.newDrawable(context.getResources());\n'
          '        } else {\n'
          '            drawable = ContextCompat.getDrawable(context, drawableResourceId);\n'
          '            if (drawable != null && drawable.getConstantState() != null) {\n'
          '                DRAWABLE_CACHE.put(drawableResourceId, drawable.getConstantState());\n'
          '            }\n'
          '        }\n'
          '        drawable = drawable.mutate();'))

    # 8. VirtualBoardsTimeAdapter + Utils.getTimeDifference: cache prefs, avoid BigDecimal/split
    edit(P + 'virtualboards/VirtualBoardsTimeAdapter.java',
         (r'    private final String timeType;',
          '    private final String timeType;\n    private final boolean extrasAvailable;'),
         (r'        this\.timeType = sharedPreferences\.getString\(\n                Constants\.PREFERENCE_KEY_TIME_TYPE,\n                Constants\.PREFERENCE_DEFAULT_VALUE_TIME_TYPE\);',
          '        this.timeType = sharedPreferences.getString(\n                Constants.PREFERENCE_KEY_TIME_TYPE,\n                Constants.PREFERENCE_DEFAULT_VALUE_TIME_TYPE);\n'
          '        this.extrasAvailable = Utils.areAdditionalExtrasAvailable(context);'),
         (r'        // Check if the specific extra is available, based on the user preferences\n        if \(!Utils\.areAdditionalExtrasAvailable\(context\)\) \{',
          '        if (!extrasAvailable) {'))

    edit(P + 'utils/Utils.java',
         (r'        try \{\n            afterTimeMillis = new BigDecimal\(afterTime\.split\(":"\)\[0\]\)\.intValue\(\)\n                    \* 60 \+ new BigDecimal\(afterTime\.split\(":"\)\[1\]\)\.intValue\(\);\n            currTimeMillis = new BigDecimal\(currTime\.split\(":"\)\[0\]\)\.intValue\(\)\n                    \* 60 \+ new BigDecimal\(currTime\.split\(":"\)\[1\]\)\.intValue\(\);\n\n            diff = \(afterTimeMillis - currTimeMillis\) \+ "";\n\n            if \(!diff\.contains\("-"\)\) \{\n                diff = \(new BigDecimal\(diff\)\.intValue\(\) / 60\) \+ ":"\n                        \+ \(new BigDecimal\(diff\)\.intValue\(\) % 60\);\n                diff = formatTime\(context, diff\);\n            \} else \{\n                diff = "---";\n            \}\n        \} catch \(Exception ignored\) \{',
          '        try {\n'
          '            int c1 = afterTime.indexOf(\':\');\n'
          '            int c2 = currTime.indexOf(\':\');\n'
          '            afterTimeMillis = Integer.parseInt(afterTime.substring(0, c1)) * 60 + Integer.parseInt(afterTime.substring(c1 + 1));\n'
          '            currTimeMillis = Integer.parseInt(currTime.substring(0, c2)) * 60 + Integer.parseInt(currTime.substring(c2 + 1));\n'
          '            int delta = afterTimeMillis - currTimeMillis;\n'
          '            if (delta >= 0) {\n'
          '                int h = delta / 60;\n'
          '                int m = delta % 60;\n'
          '                String sep = getRemainingTimeSep(context);\n'
          '                String mAbbr = getRemainingMinutesAbbr(context);\n'
          '                if (h == 0) {\n'
          '                    diff = sep + m + mAbbr;\n'
          '                } else {\n'
          '                    diff = sep + h + getRemainingHoursAbbr(context) + " " + m + mAbbr;\n'
          '                }\n'
          '            } else {\n'
          '                diff = "---";\n'
          '            }\n'
          '        } catch (Exception ignored) {'))

elif variant == 'lists_sched_opt':
    add_sqlite_indexes()
    add_lightweight_fav_methods()

    # 1. Cache favourite IDs in VirtualBoardsAdapter, PublicTransportAdapter, ClosestStationsListAdapter
    for adapter_path, toggle_hook in [
        (P + 'virtualboards/VirtualBoardsAdapter.java',
         (r'                ActivityUtils\.toggleFavouritesStation\(context,\n                        favouritesDatasource, station,\n                        viewHolder\.addToFavourites\);',
          '                ActivityUtils.toggleFavouritesStation(context, favouritesDatasource, station, viewHolder.addToFavourites);\n'
          '                refreshFavCache();')),
        (P + 'publictransport/PublicTransportAdapter.java',
         (r'                ActivityUtils\.toggleFavouritesStation\(context,\n                        favouritesDatasource, station,\n                        viewHolder\.addToFavourites\);',
          '                ActivityUtils.toggleFavouritesStation(context, favouritesDatasource, station, viewHolder.addToFavourites);\n'
          '                refreshFavCache();')),
        (P + 'closest/stations/list/ClosestStationsListAdapter.java',
         (r'                ActivityUtils\.toggleFavouritesStation\(context,\n                        favouritesDatasource, station,\n                        viewHolder\.addToFavourites\);',
          '                ActivityUtils.toggleFavouritesStation(context, favouritesDatasource, station, viewHolder.addToFavourites);\n'
          '                refreshFavCache();')),
    ]:
        edit(adapter_path,
             (r'    private final FavouritesDataSource favouritesDatasource;',
              '    private final FavouritesDataSource favouritesDatasource;\n'
              '    private java.util.HashSet<String> favIds;\n'
              '    private void refreshFavCache() {\n'
              '        favouritesDatasource.open();\n'
              '        favIds = favouritesDatasource.getAllFavouriteNumbers();\n'
              '        favouritesDatasource.close();\n'
              '    }\n'
              '    @Override public void notifyDataSetChanged() { refreshFavCache(); super.notifyDataSetChanged(); }'),
             (r'this\.favouritesDatasource = new FavouritesDataSource\(context\);',
              'this.favouritesDatasource = new FavouritesDataSource(context);\n        refreshFavCache();'),
             (r'        // Favorites button\n        setFavouritesStation\(context, favouritesDatasource, station, viewHolder\.addToFavourites\);',
              '        long _tSf = bg.znestorov.sofbus24.utils.PerfLog.now();\n'
              '        boolean _isFav = favIds != null && favIds.contains(station.getFormattedNumber());\n'
              '        viewHolder.addToFavourites.setImageResource(_isFav ? R.drawable.ic_fav_full : R.drawable.ic_fav_empty);\n'
              '        viewHolder.addToFavourites.setContentDescription(context.getString(_isFav ? R.string.app_remove_favourites : R.string.app_add_favourites));\n'
              '        bg.znestorov.sofbus24.utils.PerfLog.log("set_fav_station", _tSf, "stop=" + station.getNumber());'),
             toggle_hook)

    # 2. RetrievePublicTransportDirectionApi: skip pointless schedule.db write (data is already from local sofbus24.db)
    edit(P + 'publictransport/RetrievePublicTransportDirectionApi.java',
         (r'                long _tSchC = bg\.znestorov\.sofbus24\.utils\.PerfLog\.now\(\);\n                ScheduleDatabaseUtils\.createOrUpdateVehicleScheduleCache\(\n                        context, vehicle, ptDirectionsEntity\);\n                bg\.znestorov\.sofbus24\.utils\.PerfLog\.log\("sched_cache_write", _tSchC, "vehi=" \+ vehicle\.getNumber\(\)\);',
          '                // Skip redundant schedule.db write: directions came from local sofbus24.db'))

    # Use indexed = instead of LIKE in DroidTransDataSource.getVehicleStations
    edit(P + 'databases/DroidTransDataSource.java',
         (r'SOF_VEHI\.VEHI_NUMBER LIKE \'" \+ vehicleNumber\n                \+ "\'',
          'SOF_VEHI.VEHI_NUMBER = \'" + vehicleNumber + "\''))

    # 3. Fix ClosestStationsListFragment partial-page infinite duplication bug + add SQL LIMIT/OFFSET
    edit(P + 'closest/stations/list/ClosestStationsListFragment.java',
         (r'    private boolean isListFullLoaded = false;',
          '    private boolean isListFullLoaded = false;\n    private int loadedPages = 1;'),
         (r'                                int pageToLoad = \(totalItemCount \+ 10\) / 10;\n                                return loadStationsList\(true, pageToLoad,\n                                        closestStationsSearchText\);',
          '                                final int pageToLoad = loadedPages + 1;\n'
          '                                return loadStationsList(true, pageToLoad,\n'
          '                                        closestStationsSearchText);'),
         (r'                                if \(closestStations\.size\(\) > 0\) \{\n                                    searchStationList\.addAll\(closestStations\);\n                                    closestStationsCount = searchStationList\n                                            \.size\(\);\n\n                                    closestStationsAdapter\n                                            \.notifyDataSetChanged\(\);\n                                \} else \{\n                                    isListFullLoaded = true;\n                                \}',
          '                                if (closestStations != null && closestStations.size() > 0) {\n'
          '                                    loadedPages++;\n'
          '                                    searchStationList.addAll(closestStations);\n'
          '                                    closestStationsCount = searchStationList.size();\n'
          '                                    closestStationsAdapter.notifyDataSetChanged();\n'
          '                                    if (closestStations.size() < 10) {\n'
          '                                        isListFullLoaded = true;\n'
          '                                    }\n'
          '                                } else {\n'
          '                                    isListFullLoaded = true;\n'
          '                                }'),
         (r'                    closestStationsCount = 10;\n                    isListFullLoaded = false;',
          '                    closestStationsCount = 10;\n                    loadedPages = 1;\n                    isListFullLoaded = false;'),
         (r'        if \(loadByPage\) \{\n            // Set to false at each time of new search by page\n            isListFullLoaded = false;',
          '        if (loadByPage) {'))

    edit(P + 'databases/StationsDataSource.java',
         (r'        query\.append\(" 		\) \* " \+ fudge \+ " \) ASC							\\n"\);\n\n        // Get the nearest stations from the DB to a location according to the needed page\n        try \(Cursor cursor = database\.rawQuery\(query\.toString\(\), null\)\) \{\n\n            // Iterating the cursor and fill the empty List<Station>\n            cursor\.moveToFirst\(\);\n\n            int stationsCount = 1;\n            while \(!cursor\.isAfterLast\(\) && stationsCount <= stationsToLoad\)',
          '        query.append(" ) * " + fudge + " ) ASC LIMIT " + stationsToLoad + " \\n");\n'
          '        try (Cursor cursor = database.rawQuery(query.toString(), null)) {\n'
          '            cursor.moveToFirst();\n'
          '            int stationsCount = 1;\n'
          '            while (!cursor.isAfterLast() && stationsCount <= stationsToLoad)'),
         (r'        query\.append\(" 		\) \* " \+ fudge \+ " \) ASC							\\n"\);\n\n        // Get the nearest stations from the DB to a location according to the needed page\n        try \(Cursor cursor = database\.rawQuery\(query\.toString\(\), null\)\) \{\n\n            // Iterating the cursor and fill the empty List<Station>\n            cursor\.moveToFirst\(\);\n\n            int stationsCount = 1;\n            while \(!cursor\.isAfterLast\(\) && stationsCount <= stationPage \* 10\)',
          '        int _offset = Math.max(0, (stationPage - 1) * 10);\n'
          '        query.append(" ) * " + fudge + " ) ASC LIMIT 10 OFFSET " + _offset + " \\n");\n'
          '        try (Cursor cursor = database.rawQuery(query.toString(), null)) {\n'
          '            cursor.moveToFirst();\n'
          '            int stationsCount = _offset + 1;\n'
          '            while (!cursor.isAfterLast() && stationsCount <= stationPage * 10)'))

elif variant == 'loc_map_opt':
    add_sqlite_indexes()
    add_lightweight_fav_methods()

    # 1. ActivityUtils.startClosestStationsMap: open ClosestStationsMap directly (do not run RetrieveCurrentLocation and discard its result!)
    edit(P + 'utils/activity/ActivityUtils.java',
         (r'            \} else if \(!MapUtils\.isLocationAllowed\(context\)\) \{\n                // The map itself asks for the location, so there is nothing to wait for\n                context\.startActivity\(new Intent\(context, ClosestStationsMap\.class\)\);\n            \} else \{.*?RetrieveCurrentLocationTimeout\.TIMEOUT_CS_MAP_INIT\);\n                \(new Thread\(retrieveCurrentLocationTimeout\)\)\.start\(\);\n            \}',
          '            } else {\n'
          '                context.startActivity(new Intent(context, ClosestStationsMap.class));\n'
          '            }'))

    # 2. RetrieveCurrentLocation: use recent lastKnownLocation (<5 min) immediately & don't discard 1st network fix
    edit(P + 'closest/stations/map/RetrieveCurrentLocation.java',
         (r'        try \{\n            if \(areLocationServicesAvailable\) \{\n                locationManager = \(LocationManager\) context\n                        \.getSystemService\(Context\.LOCATION_SERVICE\);\n                registerForLocationUpdates\(\);\n            \}',
          '        try {\n'
          '            if (areLocationServicesAvailable) {\n'
          '                locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);\n'
          '                Location _last = null;\n'
          '                try {\n'
          '                    for (String _prov : new String[]{GPS_PROVIDER, NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {\n'
          '                        Location _cand = locationManager.getLastKnownLocation(_prov);\n'
          '                        if (_cand != null && (_last == null || _cand.getTime() > _last.getTime())) _last = _cand;\n'
          '                    }\n'
          '                } catch (Exception ignored) {}\n'
          '                if (_last != null && (System.currentTimeMillis() - _last.getTime()) < 5 * 60 * 1000L) {\n'
          '                    latitude = _last.getLatitude();\n'
          '                    longitude = _last.getLongitude();\n'
          '                    isAnyProviderEnabled = true;\n'
          '                    bg.znestorov.sofbus24.utils.PerfLog.val("loc_source", "cached=true ageMs=" + (System.currentTimeMillis() - _last.getTime()));\n'
          '                } else {\n'
          '                    bg.znestorov.sofbus24.utils.PerfLog.val("loc_source", "cached=false");\n'
          '                    registerForLocationUpdates();\n'
          '                }\n'
          '            }'),
         (r'            if \(NETWORK_PROVIDER\.equals\(provider\) && !isValidLocation\) \{\n                bg\.znestorov\.sofbus24\.utils\.PerfLog\.log\("loc_first_net_ignored", _tLoc, ""\);\n                this\.isValidLocation = true;\n                return;\n            \}',
          '            // Accept first network fix immediately'))

    # 3. ClosestStationsMap: use recent lastKnownLocation immediately, compute VehicleTypeEnum once in BG, cache BitmapDescriptor, skip duplicate markers, clean up handler
    edit(P + 'main/ClosestStationsMap.java',
         (r'    private final HashMap<String, StationEntity> markersAndStations = new HashMap<String, StationEntity>\(\);',
          '    private final HashMap<String, StationEntity> markersAndStations = new HashMap<String, StationEntity>();\n'
          '    private final java.util.HashSet<String> addedStationNumbers = new java.util.HashSet<>();\n'
          '    private final java.util.HashMap<Integer, com.google.android.gms.maps.model.BitmapDescriptor> iconCache = new java.util.HashMap<>();\n'
          '    private final java.util.concurrent.ConcurrentHashMap<String, VehicleTypeEnum> stationTypesCache = new java.util.concurrent.ConcurrentHashMap<>();\n'
          '    private Handler fallbackHandler;\n'
          '    private Runnable fallbackRunnable;\n'
          '    private com.google.android.gms.maps.model.BitmapDescriptor getCachedIcon(int resId) {\n'
          '        com.google.android.gms.maps.model.BitmapDescriptor d = iconCache.get(resId);\n'
          '        if (d == null) { d = BitmapDescriptorFactory.fromResource(resId); iconCache.put(resId, d); }\n'
          '        return d;\n'
          '    }'),
         (r'        MapUtils\.removeLocationUpdates\(locationProviderClient, locationCallback\);\n    \}\n\n    @Override\n    public void onLowMemory',
          '        MapUtils.removeLocationUpdates(locationProviderClient, locationCallback);\n'
          '        if (fallbackHandler != null && fallbackRunnable != null) fallbackHandler.removeCallbacks(fallbackRunnable);\n'
          '    }\n\n    @Override\n    public void onLowMemory'),
         (r'        // Start a new thread - just to wait 3 sec and if no location is\n        // found to display the last known location\n        Handler handler = new Handler\(\);',
          '        Handler handler = new Handler();\n        fallbackHandler = handler;\n'
          '        if (previousLocation == null && MapUtils.isLocationAllowed(context)) {\n'
          '            try {\n'
          '                LocationManager _lm = (LocationManager) getSystemService(LOCATION_SERVICE);\n'
          '                Location _last = null;\n'
          '                for (String _prov : new String[]{GPS_PROVIDER, NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {\n'
          '                    Location _cand = _lm.getLastKnownLocation(_prov);\n'
          '                    if (_cand != null && (_last == null || _cand.getTime() > _last.getTime())) _last = _cand;\n'
          '                }\n'
          '                if (_last != null && (System.currentTimeMillis() - _last.getTime()) < 5 * 60 * 1000L) {\n'
          '                    previousLocation = _last;\n'
          '                    animateMapFocus(_last, 16);\n'
          '                    new LoadStationsFromDb(context, vehiclesDatasource, _last, null).execute();\n'
          '                }\n'
          '            } catch (Exception ignored) {}\n'
          '        }'),
         (r'            handler\.postDelayed\(myRunnable, isCSMapHomeScreen \? 1000 : 3000\);',
          '            fallbackRunnable = myRunnable;\n            if (previousLocation == null) handler.postDelayed(myRunnable, isCSMapHomeScreen ? 1000 : 3000);'),
         (r'            if \(station != null && station\.hasCoordinates\(\)\) \{',
          '            if (station != null && station.hasCoordinates() && addedStationNumbers.add(station.getNumber())) {'),
         (r'            if \(station\.hasCoordinates\(\)\) \{',
          '            if (station.hasCoordinates() && addedStationNumbers.add(station.getNumber())) {'),
         (r'BitmapDescriptorFactory\n                                    \.fromResource\(getMarkerIcon\(station\)\)',
          'getCachedIcon(getMarkerIcon(station))'),
         (r'BitmapDescriptorFactory\n                                    \.fromResource\(R\.drawable\.ic_fav_full\)',
          'getCachedIcon(R.drawable.ic_fav_full)'),
         (r'BitmapDescriptorFactory\n                                    \.fromResource\(R\.drawable\.ic_favorites_map_marker\)',
          'getCachedIcon(R.drawable.ic_favorites_map_marker)'),
         (r'        VehicleTypeEnum stationType = vehiclesDatasource\n                \.getVehicleTypesViaStation\(station\);',
          '        VehicleTypeEnum stationType = stationTypesCache.get(station.getNumber());\n'
          '        if (stationType == null) {\n'
          '            vehiclesDatasource.open();\n'
          '            stationType = vehiclesDatasource.getVehicleTypesViaStation(station);\n'
          '            vehiclesDatasource.close();\n'
          '            stationTypesCache.put(station.getNumber(), stationType);\n'
          '        }'),
         (r'            List<StationEntity> _r = \(location != null\) \? getClosestStations\(location\) : getFavouritesStations\(\);',
          '            List<StationEntity> _r = (location != null) ? getClosestStations(location) : getFavouritesStations();\n'
          '            vehiclesDatasource.open();\n'
          '            for (StationEntity _s : _r) {\n'
          '                if (_s != null && !stationTypesCache.containsKey(_s.getNumber())) {\n'
          '                    stationTypesCache.put(_s.getNumber(), vehiclesDatasource.getVehicleTypesViaStation(_s));\n'
          '                }\n'
          '            }\n'
          '            vehiclesDatasource.close();'),
         (r'            vehiclesDatasource\.open\(\);\n            if \(location != null\) \{\n                visualizeClosestStations\(location, stationsList\);\n            \} else \{\n                visualizeFavouritesStations\(stationsList\);\n            \}\n            vehiclesDatasource\.close\(\);',
          '            if (location != null) {\n'
          '                visualizeClosestStations(location, stationsList);\n'
          '            } else {\n'
          '                visualizeFavouritesStations(stationsList);\n'
          '            }'))

    # Optimize StationsDataSource.getClosestStations (map): use HashSet of fav numbers instead of N+1 favouritesDatasource.getStation
    edit(P + 'databases/StationsDataSource.java',
         (r'            // Open the Favourites DB to check if the station is already there\n            favouritesDatasource\.open\(\);',
          '            favouritesDatasource.open();\n            java.util.HashSet<String> _favNums = favouritesDatasource.getAllFavouriteNumbers();'),
         (r'                        // Check if the station is not in Favorites\n                        if \(favouritesDatasource\.getStation\(foundStation\) == null\) \{',
          '                        if (!_favNums.contains(foundStation.getFormattedNumber())) {'))

    # 4. DroidTrans: eliminate redundant wheel cascade + fix visibleItems typo
    edit(P + 'main/DroidTrans.java',
         (r'    private boolean scrolling = false;',
          '    private boolean scrolling = false;\n    private boolean suppressingWheelEvents = false;'),
         (r'        vehicleStationsWheel = \(WheelView\) findViewById\(R\.id\.droidtrans_stations\);\n        vehicleDirectionsWheel\.setVisibleItems\(5\);',
          '        vehicleStationsWheel = (WheelView) findViewById(R.id.droidtrans_stations);\n        vehicleStationsWheel.setVisibleItems(5);'),
         (r'        updateVehicleWheel\(0\);\n        updateVehicleWheel\(1\);\n        updateVehicleWheel\(2\);',
          '        updateVehicleWheel(0);'),
         (r'                if \(!scrolling\) \{\n                    updateVehicleWheel\(wheelViewPosition\);\n                \}',
          '                if (!scrolling && !suppressingWheelEvents) {\n                    updateVehicleWheel(wheelViewPosition);\n                }'),
         (r'    private void changeWheelsStateItemsValues\(\) \{\n        vehicleTypesWheel\.setCurrentItem\(wheelState\.getVehiclesType\(\)\);\n        vehicleNumbersWheel\.setCurrentItem\(wheelState\.getVehiclesNumber\(\)\);\n        vehicleDirectionsWheel\n                \.setCurrentItem\(wheelState\.getVehiclesDirection\(\)\);\n        vehicleStationsWheel\.setCurrentItem\(wheelState\.getStationsNumbers\(\)\);\n    \}',
          '    private void changeWheelsStateItemsValues() {\n'
          '        suppressingWheelEvents = true;\n'
          '        try {\n'
          '            vehicleTypesWheel.setCurrentItem(wheelState.getVehiclesType());\n'
          '            updateVehicleWheelNumbers();\n'
          '            vehicleNumbersWheel.setCurrentItem(wheelState.getVehiclesNumber());\n'
          '            updateVehicleWheelDirections();\n'
          '            vehicleDirectionsWheel.setCurrentItem(wheelState.getVehiclesDirection());\n'
          '            updateVehicleWheelStations();\n'
          '            vehicleStationsWheel.setCurrentItem(wheelState.getStationsNumbers());\n'
          '        } finally {\n'
          '            suppressingWheelEvents = false;\n'
          '        }\n'
          '    }'))

else:
    raise SystemExit(f"Unknown variant: {variant}")

print(f"Prepared runtime variant={variant}")
