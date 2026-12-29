"""Each function is one experiment: a small change of the sources"""


def tap(edit, P, R):
    """Open the favourite without the pause of 150 ms"""
    path = P + 'favorites/FavouritesStationAdapter.java'
    text = open(path, encoding='utf-8').read()
    start = text.index('                Handler handler = new Handler();')
    end = text.index('                handler.postDelayed(r, 150);\n') + len('                handler.postDelayed(r, 150);\n')
    text = text[:start] + '                stationStreetView.performClick();\n' + text[end:]
    open(path, 'w', encoding='utf-8').write(text)


def db(edit, P, R):
    """One open connection for each database"""
    for name, counter in (('Sofbus24', 'dbCounter'), ('Favourites', 'favouritesDbCounter')):
        edit(P + 'databases/%sDatabaseUtils.java' % name,
             ('    private static volatile int %s;\n' % counter, '    private static volatile int %s;\n    private static SQLiteDatabase openDatabase;\n' % counter),
             ('            // Check if the database is open. If so - do nothing (we have what we need)\n'
              '            if (database != null && database.isOpen()) {\n                return database;\n            }\n',
              '            if (openDatabase == null || !openDatabase.isOpen()) {\n                openDatabase = dbHelper.getWritableDatabase();\n            }\n'),
             ('            database = dbHelper.getWritableDatabase();\n', '            database = openDatabase;\n'),
             ('            if (%s == 0 && database != null && database.isOpen()) {\n                dbHelper.close();\n            }\n' % counter, ''))
    edit(P + 'databases/Sofbus24DatabaseUtils.java',
         ('        deleteOldDatabases(context);\n\n        InputStream',
          '        deleteOldDatabases(context);\n        if (openDatabase != null) {\n            openDatabase.close();\n        }\n\n        InputStream'))


def keepalive(edit, P, R):
    """The arrivals use the connection of the cookies"""
    edit(P + 'utils/SkgtCookiesCacheUtils.java',
         ('        } finally {\n            connection.disconnect();\n        }\n',
          '            try (java.io.InputStream in = connection.getInputStream()) {\n                while (in.read() != -1) {\n                }\n            }\n'
          '        } catch (IOException e) {\n            connection.disconnect();\n            throw e;\n        }\n'))


def prefetch(edit, P, R):
    """The cookies are taken while the user looks at the home screen"""
    edit(P + 'main/Sofbus24.java',
         ('        // Check for updates (once for each start of the application)\n',
          '        new Thread(() -> {\n            try {\n                bg.znestorov.sofbus24.utils.SkgtCookiesCacheUtils.getXsrfToken();\n            } catch (Exception ignored) {\n            }\n        }).start();\n\n'
          '        // Check for updates (once for each start of the application)\n'))


def queue(edit, P, R):
    """The check for updates doesn't hold the other tasks"""
    edit(P + 'utils/Utils.java',
         ('new CheckForUpdatesAsync(context, updateType).execute();',
          'new CheckForUpdatesAsync(context, updateType).executeOnExecutor(android.os.AsyncTask.THREAD_POOL_EXECUTOR);'))


def mapnow(edit, P, R):
    """The map is opened immediately, it looks for the position itself"""
    edit(P + 'utils/activity/ActivityUtils.java', ('            } else if (!MapUtils.isLocationAllowed(context)) {\n', '            } else if (true) {\n'))


def maplast(edit, P, R):
    """The map shows the last known position immediately, and not after 3 seconds"""
    edit(P + 'main/ClosestStationsMap.java', ('isCSMapHomeScreen ? 1000 : 3000', '0'))


def location(edit, P, R):
    """Only an old network position is ignored"""
    edit(P + 'closest/stations/map/RetrieveCurrentLocation.java',
         ('if (NETWORK_PROVIDER.equals(provider) && !isValidLocation) {',
          'if (NETWORK_PROVIDER.equals(provider) && !isValidLocation\n                    && android.os.SystemClock.elapsedRealtimeNanos() - location.getElapsedRealtimeNanos() > 60_000_000_000L) {'))


def marker(edit, P, R):
    """The types of the vehicles are read in the background, once for a stop"""
    path = P + 'main/ClosestStationsMap.java'
    text = open(path, encoding='utf-8').read()
    old = 'vehiclesDatasource\n                .getVehicleTypesViaStation(station);'
    assert text.count(old) == 2
    text = text.replace(old, 'stationTypes.get(station.getNumber());')
    old = '            if (location != null) {\n                return getClosestStations(location);\n            } else {\n                return getFavouritesStations();\n            }\n'
    assert text.count(old) == 1
    text = text.replace(old, '            List<StationEntity> stations = location != null ? getClosestStations(location) : getFavouritesStations();\n'
                        '            VehiclesDataSource types = new VehiclesDataSource(context);\n            types.open();\n'
                        '            for (StationEntity station : stations) {\n                if (station != null) {\n'
                        '                    stationTypes.put(station.getNumber(), types.getVehicleTypesViaStation(station));\n                }\n            }\n'
                        '            types.close();\n            return stations;\n')
    old = '    private FragmentActivity context;\n'
    assert text.count(old) == 1
    text = text.replace(old, '    private final java.util.Map<String, VehicleTypeEnum> stationTypes = new java.util.concurrent.ConcurrentHashMap<>();\n' + old)
    open(path, 'w', encoding='utf-8').write(text)


def batch(edit, P, R):
    """The new order of the favourites is one transaction"""
    edit(P + 'databases/FavouritesDataSource.java',
         ('        for (int i = 0; i < stations.size(); i++) {\n            StationEntity station = stations.get(i);\n            station.setPosition(i + 1);\n            updateStation(station);\n        }\n',
          '        database.beginTransaction();\n        try {\n            for (int i = 0; i < stations.size(); i++) {\n                StationEntity station = stations.get(i);\n                station.setPosition(i + 1);\n                updateStation(station);\n            }\n            database.setTransactionSuccessful();\n        } finally {\n            database.endTransaction();\n        }\n'))


def images(edit, P, R):
    """The pictures of the extras are found once by name"""
    edit(P + 'utils/activity/TextViewWithImages.java',
         ('    private static final String DRAWABLE = "drawable";\n',
          '    private static final String DRAWABLE = "drawable";\n    private static final Pattern REF_IMG = Pattern.compile(PATTERN);\n    private static final java.util.Map<String, Integer> IDS = new java.util.HashMap<>();\n\n'
          '    private static int getId(Context context, String name, String type) {\n        Integer id = IDS.get(type + name);\n        if (id == null) {\n            id = context.getResources().getIdentifier(name, type, context.getPackageName());\n            IDS.put(type + name, id);\n        }\n        return id;\n    }\n'),
         ('final Pattern refImg = Pattern.compile(PATTERN);', 'final Pattern refImg = REF_IMG;'),
         ('context.getResources().getIdentifier(resName, DRAWABLE, context.getPackageName())', 'getId(context, resName, DRAWABLE)'),
         ('context.getResources().getIdentifier(resDescription, STRING, context.getPackageName())', 'getId(context, resDescription, STRING)'))


def dbsafe(edit, P, R):
    """One connection for each database, which is still closed when nobody uses it, and only one
    opening for a whole list"""
    for name, counter in (('Sofbus24', 'dbCounter'), ('Favourites', 'favouritesDbCounter')):
        edit(P + 'databases/%sDatabaseUtils.java' % name,
             ('    private static volatile int %s;\n' % counter, '    private static volatile int %s;\n    private static SQLiteDatabase openDatabase;\n' % counter),
             ('            // Check if the database is open. If so - do nothing (we have what we need)\n'
              '            if (database != null && database.isOpen()) {\n                return database;\n            }\n',
              '            if (openDatabase == null || !openDatabase.isOpen()) {\n                openDatabase = dbHelper.getWritableDatabase();\n            }\n'),
             ('            database = dbHelper.getWritableDatabase();\n', '            database = openDatabase;\n'),
             ('            if (%s == 0 && database != null && database.isOpen()) {\n                dbHelper.close();\n' % counter,
              '            if (%s == 0 && openDatabase != null && openDatabase.isOpen()) {\n                openDatabase.close();\n' % counter))
    edit(P + 'virtualboards/ProcessVirtualBoardsApi.java',
         ('        ArrayList<VehicleEntity> stationVehicles = getStationVehicles(stationVehiclesJsonObject);\n',
          '        stationsDataSource.open();\n        ArrayList<VehicleEntity> stationVehicles;\n        try {\n            stationVehicles = getStationVehicles(stationVehiclesJsonObject);\n        } finally {\n            stationsDataSource.close();\n        }\n'))
    edit(P + 'databases/FavouritesDataSource.java',
         ('        String orderBy = getOrderBy(sortType);\n\n        // Get all stations from the database in some order\n'
          '        try (Cursor cursor = database.query(FavouritesSQLite.TABLE_FAVOURITES,\n                allColumns, null, null, null, null, orderBy)) {\n\n'
          '            // Iterating the cursor and fill the empty List<Station>\n            cursor.moveToFirst();\n            while (!cursor.isAfterLast()) {\n'
          '                StationEntity station = cursorToStation(cursor);\n                stations.add(station);\n                cursor.moveToNext();\n            }\n'
          '            return stations;\n\n        } catch (Exception e) {\n            return stations;\n        }\n',
          '        String orderBy = getOrderBy(sortType);\n\n        StationsDataSource stationsDatasource = new StationsDataSource(context);\n        stationsDatasource.open();\n'
          '        try (Cursor cursor = database.query(FavouritesSQLite.TABLE_FAVOURITES,\n                allColumns, null, null, null, null, orderBy)) {\n\n'
          '            cursor.moveToFirst();\n            while (!cursor.isAfterLast()) {\n'
          '                StationEntity station = cursorToStation(cursor);\n                stations.add(station);\n                cursor.moveToNext();\n            }\n'
          '            return stations;\n\n        } catch (Exception e) {\n            return stations;\n        } finally {\n            stationsDatasource.close();\n        }\n'))
    path = P + 'utils/activity/ActivityUtils.java'
    text = open(path, encoding='utf-8').read()
    start = text.index('        favouritesImageView.setImageResource(\n                getFavouritesStationContent(')
    end = text.index('IMAGE_CONTENT_DESCRIPTION, favouritesDatasource, station)));\n') + len('IMAGE_CONTENT_DESCRIPTION, favouritesDatasource, station)));\n')
    text = text[:start] + ('        favouritesDatasource.open();\n        boolean isFavourite = favouritesDatasource.getStation(station) != null;\n        favouritesDatasource.close();\n'
                           '        favouritesImageView.setImageResource(isFavourite ? R.drawable.ic_fav_full : R.drawable.ic_fav_empty);\n'
                           '        favouritesImageView.setContentDescription(context.getString(isFavourite ? R.string.app_remove_favourites : R.string.app_add_favourites));\n') + text[end:]
    open(path, 'w', encoding='utf-8').write(text)


def removed(edit, P, R):
    """The database is closed after a favourite is removed"""
    path = P + 'favorites/FavouritesStationFragment.java'
    text = open(path, encoding='utf-8').read()
    old = '                    .getType() : VehicleTypeEnum.BTT;\n            stationsDataSource.open();\n'
    assert text.count(old) == 1
    open(path, 'w', encoding='utf-8').write(text.replace(old, old.replace('open()', 'close()')))


def icon(edit, P, R):
    """The star of a found stop is read once and not twice"""
    path = P + 'utils/activity/ActivityUtils.java'
    text = open(path, encoding='utf-8').read()
    start = text.index('        favouritesImageView.setImageResource(\n                getFavouritesStationContent(')
    last = 'IMAGE_CONTENT_DESCRIPTION, favouritesDatasource, station)));\n'
    end = text.index(last) + len(last)
    text = text[:start] + ('        favouritesDatasource.open();\n        boolean isFavourite = favouritesDatasource.getStation(station) != null;\n        favouritesDatasource.close();\n'
                           '        favouritesImageView.setImageResource(isFavourite ? R.drawable.ic_fav_full : R.drawable.ic_fav_empty);\n'
                           '        favouritesImageView.setContentDescription(context.getString(isFavourite ? R.string.app_remove_favourites : R.string.app_add_favourites));\n') + text[end:]
    open(path, 'w', encoding='utf-8').write(text)


def index(edit, P, R):
    """Three indexes in the new copy of the database"""
    edit(P + 'databases/Sofbus24SQLite.java',
         ('        myInput.close();\n',
          '        myInput.close();\n\n        SQLiteDatabase indexed = SQLiteDatabase.openDatabase(outFileName, null,\n                SQLiteDatabase.NO_LOCALIZED_COLLATORS | SQLiteDatabase.OPEN_READWRITE);\n'
          '        indexed.execSQL("CREATE INDEX IF NOT EXISTS IDX_STAT_NUMBER ON SOF_STAT (STAT_NUMBER)");\n'
          '        indexed.execSQL("CREATE INDEX IF NOT EXISTS IDX_STAT_EXT_ID ON SOF_STAT (STAT_SKGT_EXT_ID)");\n'
          '        indexed.execSQL("CREATE INDEX IF NOT EXISTS IDX_VEST_STAT ON SOF_VEST (FK_VEST_STAT_ID)");\n'
          '        indexed.close();\n'))


def final(edit, P, R):
    """The sources of the pull request with the map and the first arrivals"""
    import subprocess
    commit = 'f0cdba373c3795608714933f36f7ac3c6fd8cd1b'
    subprocess.run(['git', 'fetch', '--depth', '1', 'origin', commit], check=True)
    subprocess.run(['git', 'checkout', commit, '--', 'sofbus24'], check=True)
