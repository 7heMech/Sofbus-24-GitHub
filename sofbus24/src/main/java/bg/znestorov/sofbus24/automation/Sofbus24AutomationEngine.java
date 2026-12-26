package bg.znestorov.sofbus24.automation;

import android.content.Context;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import bg.znestorov.sofbus24.databases.FavouritesDataSource;
import bg.znestorov.sofbus24.databases.Sofbus24DatabaseUtils;
import bg.znestorov.sofbus24.databases.StationsDataSource;
import bg.znestorov.sofbus24.entity.SortTypeEnum;
import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.favorites.FavouritesPreferences;
import bg.znestorov.sofbus24.utils.LanguageChange;
import bg.znestorov.sofbus24.utils.TranslatorCyrillicToLatin;
import bg.znestorov.sofbus24.utils.TranslatorLatinToCyrillic;

/**
 * Shared UI-free query engine powering the ContentProvider, Tasker/Locale plugin,
 * deep links, and AppFunctions.
 */
public final class Sofbus24AutomationEngine {

    public static final long DEFAULT_DEADLINE_MS = 10_000L;
    public static final long BROADCAST_DEADLINE_MS = 7_500L;
    private static final int MAX_PARALLEL_FETCHES = 4;

    private static final ExecutorService FETCH_EXECUTOR = Executors.newFixedThreadPool(
            MAX_PARALLEL_FETCHES,
            new ThreadFactory() {
                private final AtomicInteger counter = new AtomicInteger(1);

                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "sofbus24-api-fetch-" + counter.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            });

    /**
     * Injectable backend abstraction so all engine logic can be unit tested on the JVM.
     */
    public interface DataBackend {
        String getLanguage();

        boolean isSavedStopsAccessAllowed();

        StationEntity findStationByNumber(String normalizedStopCode);

        List<StationEntity> getAllStations();

        List<StationEntity> getSavedStops();

        String resolveDirection(String lastStopExtId, String stName, String stNameEn,
                                String routeName, String language);

        String transliterateQuery(String rawQuery, String language);

        String fetchVirtualBoardsJson(StationEntity station, boolean allowCache) throws IOException;

        long currentTimeMillis();

        TimeZone getTimeZone();
    }

    private final DataBackend backend;
    private final ExecutorService executor;

    public Sofbus24AutomationEngine(DataBackend backend) {
        this(backend, FETCH_EXECUTOR);
    }

    public Sofbus24AutomationEngine(DataBackend backend, ExecutorService executor) {
        this.backend = backend;
        this.executor = executor != null ? executor : FETCH_EXECUTOR;
    }

    /**
     * Create an engine backed by the app's real SQLite databases, preferences, and HTTP client.
     */
    public static Sofbus24AutomationEngine create(Context context) {
        Context appContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        return new Sofbus24AutomationEngine(new AndroidDataBackend(appContext));
    }

    /**
     * Query upcoming arrivals at an explicit stop or across all saved stops.
     *
     * @param rawStop    optional stop code (e.g. "0012" or "12"); null means query saved stops
     * @param rawLine    optional line filter (e.g. "76", "6", "M1")
     * @param rawType    optional vehicle type filter (bus|tram|trolley|metro)
     * @param rawLimit   optional positive integer row limit
     * @param deadlineMs maximum total wall-clock budget in milliseconds
     */
    public ArrivalsResult getArrivals(String rawStop, String rawLine, String rawType,
                                      String rawLimit, long deadlineMs) {
        String language = backend.getLanguage();

        // Validate optional type and limit
        String typeFilter;
        Integer limit;
        try {
            typeFilter = AutomationNormalizer.normalizeTypeFilter(rawType);
            limit = AutomationNormalizer.parseLimit(rawLimit);
        } catch (IllegalArgumentException e) {
            return errorArrivals(AutomationStatus.BAD_REQUEST,
                    AutomationTextFormatter.badRequestMessage(e.getMessage(), language), language);
        }

        String lineFilter = AutomationNormalizer.normalizeLine(rawLine);
        boolean hasExplicitStopParam = rawStop != null;

        List<StationEntity> targetStops = new ArrayList<>();
        String explicitNormalizedStop = null;

        if (hasExplicitStopParam) {
            explicitNormalizedStop = AutomationNormalizer.normalizeStopCode(rawStop);
            if (explicitNormalizedStop == null) {
                String detail = AutomationTextFormatter.isBulgarian(language)
                        ? "Невалиден код на спирка: '" + rawStop + "'."
                        : "Invalid stop code: '" + rawStop + "'. Expected 1 to 6 digits (e.g. 0012).";
                return errorArrivals(AutomationStatus.BAD_REQUEST, detail, language);
            }
            StationEntity station = backend.findStationByNumber(explicitNormalizedStop);
            if (station == null) {
                return errorArrivals(AutomationStatus.STOP_NOT_FOUND,
                        AutomationTextFormatter.stopNotFoundMessage(explicitNormalizedStop, language),
                        language);
            }
            targetStops.add(station);
        } else {
            // Querying saved stops requires explicit user privacy opt-in
            if (!backend.isSavedStopsAccessAllowed()) {
                return errorArrivals(AutomationStatus.ACCESS_DISABLED,
                        AutomationTextFormatter.accessDisabledMessage(language), language);
            }
            List<StationEntity> saved = backend.getSavedStops();
            if (saved == null || saved.isEmpty()) {
                return errorArrivals(AutomationStatus.NO_SAVED_STOPS,
                        AutomationTextFormatter.noSavedStopsMessage(language), language);
            }
            targetStops.addAll(saved);
        }

        return fetchAndAssembleArrivals(targetStops, explicitNormalizedStop, rawLine, lineFilter,
                typeFilter, limit, language, deadlineMs > 0 ? deadlineMs : DEFAULT_DEADLINE_MS);
    }

    /**
     * List saved stops (gated by the user privacy opt-in preference).
     */
    public StopsResult getSavedStops(String rawType, String rawLimit) {
        String language = backend.getLanguage();

        String typeFilter;
        Integer limit;
        try {
            typeFilter = AutomationNormalizer.normalizeTypeFilter(rawType);
            limit = AutomationNormalizer.parseLimit(rawLimit);
        } catch (IllegalArgumentException e) {
            return new StopsResult(AutomationStatus.BAD_REQUEST,
                    AutomationTextFormatter.badRequestMessage(e.getMessage(), language),
                    Collections.emptyList());
        }

        if (!backend.isSavedStopsAccessAllowed()) {
            return new StopsResult(AutomationStatus.ACCESS_DISABLED,
                    AutomationTextFormatter.accessDisabledMessage(language),
                    Collections.emptyList());
        }

        List<StationEntity> saved = backend.getSavedStops();
        if (saved == null || saved.isEmpty()) {
            return new StopsResult(AutomationStatus.NO_SAVED_STOPS,
                    AutomationTextFormatter.noSavedStopsMessage(language),
                    Collections.emptyList());
        }

        List<StopRow> rows = new ArrayList<>();
        for (StationEntity station : saved) {
            String stopType = AutomationNormalizer.canonicalStopType(station);
            if (typeFilter != null && !typeFilter.equals(stopType)) {
                continue;
            }
            rows.add(toStopRow(station, stopType));
            if (limit != null && rows.size() >= limit) {
                break;
            }
        }

        if (rows.isEmpty()) {
            return new StopsResult(AutomationStatus.STOP_NOT_FOUND,
                    AutomationTextFormatter.stopNotFoundMessage(typeFilter != null ? typeFilter : "", language),
                    Collections.emptyList());
        }

        return new StopsResult(AutomationStatus.OK,
                AutomationTextFormatter.okStopsMessage(rows.size(), language),
                rows);
    }

    /**
     * Search public stops by name or stop number. Works without the saved-stops privacy opt-in.
     */
    public StopsResult findStops(String rawQuery, String rawType, String rawLimit) {
        String language = backend.getLanguage();

        if (rawQuery == null || rawQuery.trim().isEmpty()) {
            String detail = AutomationTextFormatter.isBulgarian(language)
                    ? "Липсва параметър 'query' за търсене на спирка."
                    : "Missing 'query' parameter for stop search.";
            return new StopsResult(AutomationStatus.BAD_REQUEST, detail, Collections.emptyList());
        }

        String typeFilter;
        Integer limit;
        try {
            typeFilter = AutomationNormalizer.normalizeTypeFilter(rawType);
            limit = AutomationNormalizer.parseLimit(rawLimit);
        } catch (IllegalArgumentException e) {
            return new StopsResult(AutomationStatus.BAD_REQUEST,
                    AutomationTextFormatter.badRequestMessage(e.getMessage(), language),
                    Collections.emptyList());
        }

        String trimmedQuery = rawQuery.trim();
        String translitQuery = backend.transliterateQuery(trimmedQuery, language);
        List<StationEntity> allStations = backend.getAllStations();

        List<RankedStop> matches = new ArrayList<>();
        for (StationEntity station : allStations) {
            String stopType = AutomationNormalizer.canonicalStopType(station);
            if (typeFilter != null && !typeFilter.equals(stopType)) {
                continue;
            }
            int rank = AutomationNormalizer.matchStopRank(
                    station.getFormattedNumber(), station.getName(), trimmedQuery, translitQuery);
            if (rank >= 0) {
                matches.add(new RankedStop(rank, toStopRow(station, stopType)));
            }
        }

        if (matches.isEmpty()) {
            return new StopsResult(AutomationStatus.STOP_NOT_FOUND,
                    AutomationTextFormatter.stopNotFoundMessage(trimmedQuery, language),
                    Collections.emptyList());
        }

        Collections.sort(matches, new Comparator<RankedStop>() {
            @Override
            public int compare(RankedStop a, RankedStop b) {
                int cmp = Integer.compare(a.rank, b.rank);
                if (cmp != 0) {
                    return cmp;
                }
                return a.row.getStop().compareTo(b.row.getStop());
            }
        });

        int max = limit != null ? Math.min(limit, matches.size()) : matches.size();
        List<StopRow> rows = new ArrayList<>(max);
        for (int i = 0; i < max; i++) {
            rows.add(matches.get(i).row);
        }

        return new StopsResult(AutomationStatus.OK,
                AutomationTextFormatter.okStopsMessage(rows.size(), language),
                rows);
    }

    /**
     * Fetch a single stop's raw JSON and parsed lines (shared by deep links and arrivals).
     */
    public StationEntity findStation(String rawStop) {
        String normalized = AutomationNormalizer.normalizeStopCode(rawStop);
        if (normalized == null) {
            return null;
        }
        return backend.findStationByNumber(normalized);
    }

    private ArrivalsResult fetchAndAssembleArrivals(List<StationEntity> targetStops,
                                                    String explicitStopCode,
                                                    String rawLine,
                                                    String lineFilter,
                                                    String typeFilter,
                                                    Integer limit,
                                                    String language,
                                                    long deadlineMs) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(deadlineMs);
        List<StopFetchOutcome> outcomes = new ArrayList<>(targetStops.size());

        List<Future<StopFetchOutcome>> futures = new ArrayList<>(targetStops.size());
        for (final StationEntity station : targetStops) {
            futures.add(executor.submit(new Callable<StopFetchOutcome>() {
                @Override
                public StopFetchOutcome call() {
                    return fetchSingleStop(station, language);
                }
            }));
        }
        for (int i = 0; i < futures.size(); i++) {
            StationEntity station = targetStops.get(i);
            Future<StopFetchOutcome> future = futures.get(i);
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
            try {
                if (remainingMs <= 0) {
                    future.cancel(true);
                    outcomes.add(StopFetchOutcome.failed(station.getFormattedNumber()));
                } else {
                    outcomes.add(future.get(remainingMs, TimeUnit.MILLISECONDS));
                }
            } catch (Exception e) {
                future.cancel(true);
                outcomes.add(StopFetchOutcome.failed(station.getFormattedNumber()));
            }
        }

        List<ArrivalRow> allRows = new ArrayList<>();
        List<String> failedStops = new ArrayList<>();
        int succeededStops = 0;

        for (StopFetchOutcome outcome : outcomes) {
            if (!outcome.succeeded) {
                failedStops.add(outcome.stopCode);
                continue;
            }
            succeededStops++;
            for (VirtualBoardsParser.ParsedLine parsedLine : outcome.lines) {
                if (lineFilter != null
                        && !AutomationNormalizer.linesMatch(parsedLine.getLine(), lineFilter)) {
                    continue;
                }
                if (typeFilter != null && !typeFilter.equals(parsedLine.getCanonicalType())) {
                    continue;
                }
                String cleanDirection = AutomationTextFormatter.stripDirectionArrow(parsedLine.getDirection());
                for (VirtualBoardsParser.ParsedArrival arrival : parsedLine.getArrivals()) {
                    String text = AutomationTextFormatter.formatArrivalText(
                            parsedLine.getCanonicalType(),
                            parsedLine.getLine(),
                            cleanDirection,
                            outcome.stopName,
                            outcome.stopCode,
                            arrival.getMinutes(),
                            arrival.getTimeHHmm(),
                            language);
                    allRows.add(new ArrivalRow(
                            outcome.stopCode,
                            outcome.stopName,
                            parsedLine.getLine(),
                            parsedLine.getCanonicalType(),
                            cleanDirection,
                            arrival.getMinutes(),
                            arrival.getTimeHHmm(),
                            arrival.getEpochMs(),
                            text));
                }
            }
        }

        Collections.sort(allRows);
        if (limit != null && allRows.size() > limit) {
            allRows = new ArrayList<>(allRows.subList(0, limit));
        }

        if (!allRows.isEmpty()) {
            String message = AutomationTextFormatter.okArrivalsMessage(
                    allRows.size(), failedStops, language);
            String summary = AutomationTextFormatter.formatArrivalsSummary(allRows, message, language);
            return new ArrivalsResult(AutomationStatus.OK, message, summary, allRows, failedStops);
        }

        if (succeededStops == 0 || !failedStops.isEmpty()) {
            String msg = AutomationTextFormatter.networkErrorMessage(language)
                    + AutomationTextFormatter.partialFailureSuffix(failedStops, language);
            return new ArrivalsResult(AutomationStatus.NETWORK_ERROR, msg, msg,
                    Collections.emptyList(), failedStops);
        }

        String stopLabel = null;
        if (explicitStopCode != null && !targetStops.isEmpty()) {
            StationEntity s = targetStops.get(0);
            stopLabel = s.getName() != null && !s.getName().isEmpty()
                    ? s.getName() + " (" + s.getFormattedNumber() + ")"
                    : s.getFormattedNumber();
        }
        String displayLine = rawLine != null ? rawLine.trim() : null;
        String noArrivalsMsg = AutomationTextFormatter.noArrivalsMessage(stopLabel, displayLine, language);
        return new ArrivalsResult(AutomationStatus.NO_ARRIVALS, noArrivalsMsg, noArrivalsMsg,
                Collections.emptyList(), Collections.emptyList());
    }

    private StopFetchOutcome fetchSingleStop(StationEntity station, final String language) {
        String stopCode = station.getFormattedNumber();
        String stopName = station.getName() != null ? station.getName() : "";
        try {
            String json = backend.fetchVirtualBoardsJson(station, true);
            if (json == null || json.trim().isEmpty()) {
                return StopFetchOutcome.failed(stopCode);
            }
            long nowMs = backend.currentTimeMillis();
            List<VirtualBoardsParser.ParsedLine> lines = VirtualBoardsParser.parse(
                    json, nowMs, backend.getTimeZone(),
                    new VirtualBoardsParser.DirectionResolver() {
                        @Override
                        public String resolve(String lastStopExtId, String stName,
                                              String stNameEn, String routeName) {
                            return backend.resolveDirection(lastStopExtId, stName, stNameEn,
                                    routeName, language);
                        }
                    });
            return StopFetchOutcome.success(stopCode, stopName, lines);
        } catch (Exception e) {
            return StopFetchOutcome.failed(stopCode);
        }
    }

    private static ArrivalsResult errorArrivals(String status, String message, String language) {
        return new ArrivalsResult(status, message, message,
                Collections.emptyList(), Collections.emptyList());
    }

    private static StopRow toStopRow(StationEntity station, String stopType) {
        return new StopRow(
                station.getFormattedNumber(),
                station.getName() != null ? station.getName() : "",
                stopType,
                AutomationNormalizer.parseCoordinate(station.getLat()),
                AutomationNormalizer.parseCoordinate(station.getLon()));
    }

    private static final class RankedStop {
        final int rank;
        final StopRow row;

        RankedStop(int rank, StopRow row) {
            this.rank = rank;
            this.row = row;
        }
    }

    private static final class StopFetchOutcome {
        final boolean succeeded;
        final String stopCode;
        final String stopName;
        final List<VirtualBoardsParser.ParsedLine> lines;

        private StopFetchOutcome(boolean succeeded, String stopCode, String stopName,
                                 List<VirtualBoardsParser.ParsedLine> lines) {
            this.succeeded = succeeded;
            this.stopCode = stopCode;
            this.stopName = stopName;
            this.lines = lines;
        }

        static StopFetchOutcome success(String stopCode, String stopName,
                                        List<VirtualBoardsParser.ParsedLine> lines) {
            return new StopFetchOutcome(true, stopCode, stopName, lines);
        }

        static StopFetchOutcome failed(String stopCode) {
            return new StopFetchOutcome(false, stopCode, "", Collections.emptyList());
        }
    }

    /**
     * Real Android backend reading from sofbus24.db, favourites.db, SharedPreferences,
     * and sofiatraffic.bg via VirtualBoardsClient.
     */
    private static final class AndroidDataBackend implements DataBackend {

        private final Context appContext;

        AndroidDataBackend(Context appContext) {
            this.appContext = appContext;
        }

        @Override
        public String getLanguage() {
            return LanguageChange.getUserLocale(appContext);
        }

        @Override
        public boolean isSavedStopsAccessAllowed() {
            return AutomationPreferences.isSavedStopsAccessAllowed(appContext);
        }

        @Override
        public StationEntity findStationByNumber(String normalizedStopCode) {
            Sofbus24DatabaseUtils.ensureSofbus24DatabaseReady(appContext);
            StationsDataSource ds = new StationsDataSource(appContext);
            ds.open();
            try {
                String dbNum = AutomationNormalizer.toDbStopNumber(normalizedStopCode);
                StationEntity station = ds.getStation(dbNum);
                if (station == null && !dbNum.equals(normalizedStopCode)) {
                    station = ds.getStation(normalizedStopCode);
                }
                return station;
            } finally {
                ds.close();
            }
        }

        @Override
        public List<StationEntity> getAllStations() {
            Sofbus24DatabaseUtils.ensureSofbus24DatabaseReady(appContext);
            StationsDataSource ds = new StationsDataSource(appContext);
            ds.open();
            try {
                return ds.getAllStations();
            } finally {
                ds.close();
            }
        }

        @Override
        public List<StationEntity> getSavedStops() {
            Sofbus24DatabaseUtils.ensureSofbus24DatabaseReady(appContext);
            List<StationEntity> saved;
            FavouritesDataSource favDs = new FavouritesDataSource(appContext);
            favDs.open();
            try {
                SortTypeEnum sortType = FavouritesPreferences.getFavouritesSortType(appContext);
                saved = favDs.getAllStationsSorted(sortType);
            } finally {
                favDs.close();
            }
            if (saved == null || saved.isEmpty()) {
                return Collections.emptyList();
            }

            // Enrich saved stops with SKGT metadata (e.g. skgtExtId for accurate stop type)
            StationsDataSource stationsDs = new StationsDataSource(appContext);
            stationsDs.open();
            try {
                for (StationEntity fav : saved) {
                    String dbNum = AutomationNormalizer.toDbStopNumber(fav.getFormattedNumber());
                    StationEntity dbStation = stationsDs.getStation(dbNum);
                    if (dbStation != null) {
                        fav.setSkgtExtId(dbStation.getSkgtExtId());
                        if (fav.getType() == null) {
                            fav.setType(dbStation.getType());
                        }
                        if (!fav.hasCoordinates() && dbStation.hasCoordinates()) {
                            fav.setLat(dbStation.getLat());
                            fav.setLon(dbStation.getLon());
                        }
                    }
                }
            } finally {
                stationsDs.close();
            }
            return saved;
        }

        @Override
        public String resolveDirection(String lastStopExtId, String stName, String stNameEn,
                                       String routeName, String language) {
            if (lastStopExtId != null && !lastStopExtId.isEmpty()) {
                Sofbus24DatabaseUtils.ensureSofbus24DatabaseReady(appContext);
                StationsDataSource ds = new StationsDataSource(appContext);
                ds.open();
                try {
                    StationEntity dbStation = ds.getStationViaExtId(lastStopExtId);
                    if (dbStation != null && dbStation.getName() != null
                            && !dbStation.getName().isEmpty()) {
                        return dbStation.getName();
                    }
                } finally {
                    ds.close();
                }
            }

            if (!AutomationTextFormatter.isBulgarian(language)) {
                if (stNameEn != null && !stNameEn.trim().isEmpty()) {
                    return stNameEn.trim();
                }
                String fallback = (stName != null && !stName.trim().isEmpty()) ? stName.trim() : routeName;
                return fallback != null ? TranslatorCyrillicToLatin.translate(appContext, fallback) : "";
            }

            if (stName != null && !stName.trim().isEmpty()) {
                return stName.trim();
            }
            return routeName != null ? routeName.trim() : "";
        }

        @Override
        public String transliterateQuery(String rawQuery, String language) {
            if (rawQuery == null || rawQuery.isEmpty()) {
                return "";
            }
            if (AutomationTextFormatter.isBulgarian(language)) {
                return TranslatorLatinToCyrillic.translate(appContext, rawQuery);
            }
            return TranslatorCyrillicToLatin.translate(appContext, rawQuery);
        }

        @Override
        public String fetchVirtualBoardsJson(StationEntity station, boolean allowCache)
                throws IOException {
            return VirtualBoardsClient.fetchVirtualBoardsJson(station, allowCache);
        }

        @Override
        public long currentTimeMillis() {
            return System.currentTimeMillis();
        }

        @Override
        public TimeZone getTimeZone() {
            return TimeZone.getDefault();
        }
    }
}
