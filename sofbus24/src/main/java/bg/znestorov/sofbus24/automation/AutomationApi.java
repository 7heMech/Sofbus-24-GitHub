package bg.znestorov.sofbus24.automation;

import android.content.Context;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleTypeEnum;
import bg.znestorov.sofbus24.main.R;
import bg.znestorov.sofbus24.utils.Utils;
import bg.znestorov.sofbus24.virtualboards.VirtualBoardsLine;
import bg.znestorov.sofbus24.virtualboards.VirtualBoardsParser;

/**
 * Answers the questions of the other applications (see docs/automation-api.md). It is the
 * only place where the queries are processed, so the validation and the privacy rules are
 * the same for the ContentProvider, the Tasker plugin and so on.
 * <p/>
 * The parameters are accepted as they are received from outside and null means that the
 * parameter is not set. The methods never throw an exception. They read from the disk and
 * the network, so they shouldn't be called from the main thread.
 */
public class AutomationApi {

    private static final String TAG = "AutomationApi";

    /**
     * The time for waiting the SKGT site. The whole query has to fit in the time limit of a
     * broadcast (10 seconds).
     */
    private static final long TIMEOUT_MS = 7 * 1000;
    private static final int MAX_PARALLEL_REQUESTS = 4;
    private static final int DEFAULT_STOPS_LIMIT = 50;

    private static final VirtualBoardsCache BOARDS = createVirtualBoardsCache();

    private final AutomationSource source;
    private final VirtualBoardsCache boards;
    private final long timeoutMs;

    public AutomationApi(Context context) {
        this(new AppAutomationSource(context), BOARDS, TIMEOUT_MS);
    }

    AutomationApi(AutomationSource source, VirtualBoardsCache boards, long timeoutMs) {
        this.source = source;
        this.boards = boards;
        this.timeoutMs = timeoutMs;
    }

    private static VirtualBoardsCache createVirtualBoardsCache() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(MAX_PARALLEL_REQUESTS,
                MAX_PARALLEL_REQUESTS, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
        executor.allowCoreThreadTimeOut(true);

        return new VirtualBoardsCache(new VirtualBoardsCache.Loader() {
            @Override
            public List<VirtualBoardsLine> load(StationEntity station) throws Exception {
                String json = Utils.readVirtualBoardsUrl(station);

                // SKGT returns "404 Not Found" if there is no virtual board for the stop
                return json == null
                        ? Collections.<VirtualBoardsLine>emptyList()
                        : VirtualBoardsParser.parse(json);
            }
        }, executor, new VirtualBoardsCache.Clock() {
            @Override
            public long now() {
                return System.currentTimeMillis();
            }
        });
    }

    /**
     * Get the vehicles that are expected, starting from the soonest one
     *
     * @param stop  the number of the stop or null for all saved stops
     * @param line  the number of the line or null for all lines
     * @param type  the type of the line (bus, tram, trolley or metro) or null for all types
     * @param limit the maximum number of vehicles or null for all of them
     */
    public ApiResult<Arrival> getArrivals(final String stop, final String line, final String type,
                                          final String limit) {
        return execute(new Query<Arrival>() {
            @Override
            public ApiResult<Arrival> execute() throws ApiException {
                String stopNumber = ApiInput.getStop(stop);
                String lineNumber = ApiInput.getLine(line);
                String lineType = ApiInput.getType(type);
                int rowsLimit = ApiInput.getLimit(limit, Integer.MAX_VALUE);

                List<StationEntity> stations;
                if (stopNumber != null) {
                    stations = Collections.singletonList(requireStop(stopNumber));
                } else {
                    stations = requireSavedStops();
                }

                return loadArrivals(stations, lineNumber, lineType, rowsLimit);
            }
        });
    }

    /**
     * Get the saved stops in the order chosen by the user
     *
     * @param type  the type of the vehicles passing through the stop or null for all types
     * @param limit the maximum number of stops or null for all of them
     */
    public ApiResult<Stop> getSavedStops(final String type, final String limit) {
        return execute(new Query<Stop>() {
            @Override
            public ApiResult<Stop> execute() throws ApiException {
                String stopType = ApiInput.getType(type);
                int rowsLimit = ApiInput.getLimit(limit, Integer.MAX_VALUE);

                return getStops(requireSavedStops(), stopType, rowsLimit);
            }
        });
    }

    /**
     * Find stops by a name (in Cyrillic or Latin) or a number
     *
     * @param query a part of the name or the number
     * @param type  the type of the vehicles passing through the stop or null for all types
     * @param limit the maximum number of stops or null for the default one
     */
    public ApiResult<Stop> findStops(final String query, final String type, final String limit) {
        return execute(new Query<Stop>() {
            @Override
            public ApiResult<Stop> execute() throws ApiException {
                String stopQuery = ApiInput.getQuery(query);
                String stopType = ApiInput.getType(type);
                int rowsLimit = ApiInput.getLimit(limit, DEFAULT_STOPS_LIMIT);

                return getStops(source.findStops(stopQuery), stopType, rowsLimit);
            }
        });
    }

    /**
     * Get a stop, so it can be opened in the application
     *
     * @param stop the number of the stop
     * @param line the number of the line or null for all lines (it is only validated)
     */
    ApiResult<StationEntity> getStation(final String stop, final String line) {
        return execute(new Query<StationEntity>() {
            @Override
            public ApiResult<StationEntity> execute() throws ApiException {
                String stopNumber = ApiInput.getStop(stop);
                ApiInput.getLine(line);

                return new ApiResult<>(ApiStatus.OK, "",
                        Collections.singletonList(requireStop(stopNumber)));
            }
        });
    }

    /**
     * Create a result for a query that can't be passed to the other methods
     */
    <T> ApiResult<T> getBadRequest(final int messageId, final Object... messageArgs) {
        return execute(new Query<T>() {
            @Override
            public ApiResult<T> execute() throws ApiException {
                throw new ApiException(ApiStatus.BAD_REQUEST, messageId, messageArgs);
            }
        });
    }

    private <T> ApiResult<T> execute(Query<T> query) {
        try {
            source.prepare();
            return query.execute();
        } catch (ApiException e) {
            return createEmptyResult(e.getStatus(),
                    source.getText(e.getMessageId(), e.getMessageArgs()));
        } catch (Exception | Error e) {
            // An Error is thrown if the database can't be copied (e.g. no space left)
            Log.e(TAG, "The query can't be processed", e);
            return createEmptyResult(ApiStatus.NETWORK_ERROR,
                    source.getText(R.string.app_internet_error));
        }
    }

    private static <T> ApiResult<T> createEmptyResult(ApiStatus status, String message) {
        return new ApiResult<>(status, message, Collections.<T>emptyList());
    }

    private StationEntity requireStop(String stopNumber) throws ApiException {
        StationEntity station = source.getStop(stopNumber);
        if (station == null) {
            throw new ApiException(ApiStatus.STOP_NOT_FOUND,
                    R.string.automation_stop_not_found, stopNumber);
        }

        return station;
    }

    /**
     * Get the saved stops. This is the only way they are read, so the choice of the user is
     * always respected.
     */
    private List<StationEntity> requireSavedStops() throws ApiException {
        if (!source.areSavedStopsAllowed()) {
            throw new ApiException(ApiStatus.ACCESS_DISABLED, R.string.automation_access_disabled,
                    source.getText(R.string.pref_category_automation_saved_stops_title));
        }

        List<StationEntity> stations = source.getSavedStops();
        if (stations.isEmpty()) {
            throw new ApiException(ApiStatus.NO_SAVED_STOPS, R.string.automation_no_saved_stops);
        }

        return stations;
    }

    private ApiResult<Arrival> loadArrivals(List<StationEntity> stations, String line, String type,
                                            int limit) {

        // Start all requests, so they are executed in parallel
        List<Future<VirtualBoardsCache.Board>> stationBoards = new ArrayList<>();
        for (StationEntity station : stations) {
            stationBoards.add(boards.getBoard(station));
        }

        // A problem with one of the stops shouldn't affect the others
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        List<ExpectedVehicle> vehicles = new ArrayList<>();
        List<String> failedStops = new ArrayList<>();
        for (int i = 0; i < stations.size(); i++) {
            VirtualBoardsCache.Board board = waitBoard(stationBoards.get(i), deadline);
            if (board != null) {
                addVehicles(vehicles, stations.get(i), board, line, type);
            } else {
                failedStops.add(stations.get(i).getName());
            }
        }

        // If there is a failed stop, we can't say that there is nothing expected
        if (vehicles.isEmpty()) {
            if (!failedStops.isEmpty()) {
                return createEmptyResult(ApiStatus.NETWORK_ERROR,
                        source.getText(R.string.app_internet_error));
            }

            return createEmptyResult(ApiStatus.NO_ARRIVALS, line == null
                    ? source.getText(R.string.automation_no_arrivals)
                    : source.getText(R.string.automation_no_arrivals_line, line));
        }

        Collections.sort(vehicles);
        List<Arrival> arrivals = createArrivals(
                vehicles.subList(0, Math.min(limit, vehicles.size())));
        String message = failedStops.isEmpty() ? "" : source.getText(
                R.string.automation_failed_stops, join(", ", failedStops));

        return new ApiResult<>(ApiStatus.OK, message, arrivals);
    }

    /**
     * Wait for a virtual board
     *
     * @return the virtual board or null if it can't be retrieved
     */
    private VirtualBoardsCache.Board waitBoard(Future<VirtualBoardsCache.Board> board, long deadline) {
        try {
            return board.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (ExecutionException | TimeoutException e) {
            Log.w(TAG, "The virtual board can't be retrieved", e);
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static void addVehicles(List<ExpectedVehicle> vehicles, StationEntity station,
                                    VirtualBoardsCache.Board board, String line, String type) {
        for (VirtualBoardsLine boardLine : board.lines) {
            if (ApiInput.isSameLine(line, type, boardLine.getNumber(), boardLine.getType())) {
                for (VirtualBoardsLine.Vehicle vehicle : boardLine.getVehicles()) {
                    vehicles.add(new ExpectedVehicle(station, boardLine, vehicle.getMinutes(),
                            board.loadedAt));
                }
            }
        }
    }

    private List<Arrival> createArrivals(List<ExpectedVehicle> vehicles) {

        // The time zone may be changed, while the application is running
        SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.ENGLISH);

        // The direction is read from the database, so do it once for each last stop
        Map<String, String> directions = new HashMap<>();

        List<Arrival> arrivals = new ArrayList<>();
        for (ExpectedVehicle vehicle : vehicles) {
            String directionKey = vehicle.line.getLastStopExtId() + vehicle.line.getRouteName();
            String direction = directions.get(directionKey);
            if (direction == null) {
                direction = source.getDirection(vehicle.line);
                directions.put(directionKey, direction);
            }

            arrivals.add(new Arrival(
                    vehicle.station.getNumber(),
                    vehicle.station.getName(),
                    vehicle.line.getNumber(),
                    ApiInput.getVehicleType(vehicle.line.getType()),
                    direction,
                    vehicle.minutes,
                    timeFormat.format(new Date(vehicle.epochMs)),
                    vehicle.epochMs,
                    source.getArrivalText(vehicle.line, direction, vehicle.station.getName(),
                            vehicle.minutes)));
        }

        return arrivals;
    }

    private ApiResult<Stop> getStops(List<StationEntity> stations, String type, int limit) {
        List<Stop> stops = new ArrayList<>();
        for (StationEntity station : stations) {
            if (stops.size() == limit) {
                break;
            }

            String stopTypes = getStopTypes(source.getVehicleTypes(station));
            if (type == null || Arrays.asList(stopTypes.split(",")).contains(type)) {
                stops.add(new Stop(station.getNumber(), station.getName(), stopTypes,
                        getCoordinate(station.getLat()), getCoordinate(station.getLon())));
            }
        }

        if (stops.isEmpty()) {
            return createEmptyResult(ApiStatus.STOP_NOT_FOUND,
                    source.getText(R.string.automation_stops_not_found));
        }

        return new ApiResult<>(ApiStatus.OK, "", stops);
    }

    /**
     * Get the types separated by a comma (the enumeration contains combined types, such as
     * BUS_TRAM)
     */
    private static String getStopTypes(VehicleTypeEnum types) {
        List<String> stopTypes = new ArrayList<>();
        for (String type : types.name().split("_")) {
            stopTypes.add(ApiInput.getVehicleType(VehicleTypeEnum.valueOf(type)));
        }

        return join(",", stopTypes);
    }

    private static Double getCoordinate(String coordinate) {
        try {
            return Double.valueOf(coordinate);
        } catch (Exception e) {
            // Some old favourites have no coordinates
            return null;
        }
    }

    private static String join(String delimiter, List<String> texts) {
        StringBuilder result = new StringBuilder();
        for (String text : texts) {
            result.append(result.length() == 0 ? "" : delimiter).append(text);
        }

        return result.toString();
    }

    private interface Query<T> {
        ApiResult<T> execute() throws ApiException;
    }

    /**
     * A vehicle that matches the query
     */
    private static class ExpectedVehicle implements Comparable<ExpectedVehicle> {

        private final StationEntity station;
        private final VirtualBoardsLine line;
        private final int minutes;
        private final long epochMs;

        private ExpectedVehicle(StationEntity station, VirtualBoardsLine line, int minutes,
                                long loadedAt) {
            this.station = station;
            this.line = line;
            this.minutes = minutes;
            this.epochMs = loadedAt + TimeUnit.MINUTES.toMillis(minutes);
        }

        @Override
        public int compareTo(ExpectedVehicle vehicle) {
            // The virtual boards are loaded at slightly different moments, so the vehicles with
            // the same minutes stay in the order of the stops
            return Integer.compare(minutes, vehicle.minutes);
        }
    }

}
