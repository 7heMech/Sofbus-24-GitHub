package bg.znestorov.sofbus24.automation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleTypeEnum;
import bg.znestorov.sofbus24.main.R;
import bg.znestorov.sofbus24.virtualboards.VirtualBoardsLine;
import bg.znestorov.sofbus24.virtualboards.VirtualBoardsParser;

public class AutomationApiTest {

    // 1970-01-01 10:00 UTC
    private static final long NOW = 10 * 60 * 60 * 1000;

    private final TimeZone timeZone = TimeZone.getDefault();
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final FakeSource source = new FakeSource();
    private final Map<String, String> responses = new HashMap<>();
    private final AtomicInteger requests = new AtomicInteger();
    private volatile long now = NOW;
    private final AutomationApi api = new AutomationApi(source,
            new VirtualBoardsCache(this::load, executor, () -> now), 5000);

    private List<VirtualBoardsLine> load(StationEntity station) throws IOException {
        requests.incrementAndGet();
        String response = responses.get(station.getNumber());
        if (response == null) {
            throw new IOException("No connection");
        }
        return VirtualBoardsParser.parse(response);
    }

    @After
    public void tearDown() {
        executor.shutdownNow();
        TimeZone.setDefault(timeZone);
    }

    private static String line(String number, int type, Integer... minutes) {
        StringBuilder details = new StringBuilder();
        for (Integer minute : minutes) {
            details.append(details.length() == 0 ? "" : ",").append("{\"t\":").append(minute).append("}");
        }
        return "\"" + number + "_" + type + "\":{\"name\":\"" + number + "\",\"type\":" + type
                + ",\"ext_id\":\"" + number + "\",\"route_name\":\"A - B\",\"last_stop\":\"L" + number
                + "\",\"details\":[" + details + "]}";
    }

    private static String board(String... lines) {
        return "{" + String.join(",", lines) + "}";
    }

    private static List<Object> minutes(ApiResult<Arrival> result) {
        List<Object> minutes = new ArrayList<>();
        for (Arrival arrival : result.getRows()) {
            minutes.add(arrival.getMinutes());
        }
        return minutes;
    }

    private static void assertEmpty(ApiStatus status, ApiResult<?> result) {
        assertEquals(status, result.getStatus());
        assertTrue(result.getRows().isEmpty());
        assertFalse(result.getMessage().isEmpty());
    }

    @Test
    public void returnsArrivalsStartingFromTheSoonest() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        responses.put("0012", board(line("6", 2, 10, 27), line("76", 1, 3, 65)));

        ApiResult<Arrival> result = api.getArrivals("12", null, null, null);

        assertEquals(ApiStatus.OK, result.getStatus());
        assertEquals("", result.getMessage());
        assertEquals(Arrays.<Object>asList(3, 10, 27, 65), minutes(result));

        Arrival arrival = result.getRows().get(3);
        assertEquals("0012", arrival.getStop());
        assertEquals("Stop 0012", arrival.getStopName());
        assertEquals("76", arrival.getLine());
        assertEquals("bus", arrival.getType());
        assertEquals("to L76", arrival.getDirection());
        assertEquals("11:05", arrival.getTime());
        assertEquals(NOW + 65 * 60 * 1000, arrival.getEpochMs());
        assertEquals("76 to L76 Stop 0012 65", arrival.getText());
    }

    @Test
    public void filtersByLineTypeAndLimit() {
        responses.put("0012", board(line("4", 2, 10), line("4", 1, 3, 65), line("76", 1, 1)));

        assertEquals(Arrays.<Object>asList(3, 10, 65), minutes(api.getArrivals("0012", "4", null, null)));
        assertEquals(Arrays.<Object>asList(10), minutes(api.getArrivals("0012", "4", "tram", null)));
        assertEquals(Arrays.<Object>asList(1, 3), minutes(api.getArrivals("0012", null, "bus", "2")));
    }

    @Test
    public void nothingComingIsNotAnError() {
        responses.put("0012", board(line("4", 2, 10)));
        responses.put("0013", "{}");

        assertEmpty(ApiStatus.NO_ARRIVALS, api.getArrivals("0012", "76", null, null));
        assertEmpty(ApiStatus.NO_ARRIVALS, api.getArrivals("0013", null, null, null));
    }

    @Test
    public void unknownStopIsNotRequested() {
        assertEmpty(ApiStatus.STOP_NOT_FOUND, api.getArrivals("9999", null, null, null));
        assertEquals(0, requests.get());
    }

    @Test
    public void networkProblemIsAnError() {
        assertEmpty(ApiStatus.NETWORK_ERROR, api.getArrivals("0012", null, null, null));

        responses.put("0012", "<html></html>");
        assertEmpty(ApiStatus.NETWORK_ERROR, api.getArrivals("0012", null, null, null));
    }

    @Test
    public void slowResponseIsAnError() {
        CountDownLatch latch = new CountDownLatch(1);
        AutomationApi slowApi = new AutomationApi(source, new VirtualBoardsCache(station -> {
            latch.await();
            return Collections.emptyList();
        }, executor, () -> now), 50);

        assertEmpty(ApiStatus.NETWORK_ERROR, slowApi.getArrivals("0012", null, null, null));
        latch.countDown();
    }

    @Test
    public void badInputIsAnError() {
        assertEmpty(ApiStatus.BAD_REQUEST, api.getArrivals("abc", null, null, null));
        assertEmpty(ApiStatus.BAD_REQUEST, api.getArrivals("0012", "%line1", null, null));
        assertEmpty(ApiStatus.BAD_REQUEST, api.getArrivals("0012", null, "ship", null));
        assertEmpty(ApiStatus.BAD_REQUEST, api.getArrivals("0012", null, null, "0"));
        assertEmpty(ApiStatus.BAD_REQUEST, api.findStops(null, null, null));
        assertEmpty(ApiStatus.BAD_REQUEST, api.findStops(" ", null, null));
    }

    @Test
    public void unexpectedProblemIsNotThrown() {
        source.prepareError = new Error("No space left");
        assertEmpty(ApiStatus.NETWORK_ERROR, api.getArrivals("0012", null, null, null));
        assertEmpty(ApiStatus.NETWORK_ERROR, api.findStops("a", null, null));
    }

    @Test
    public void savedStopsNeedPermission() {
        source.savedStops = Arrays.asList("0012");
        responses.put("0012", board(line("76", 1, 3)));
        source.allowed = false;

        for (ApiResult<?> result : Arrays.asList(
                api.getSavedStops(null, null),
                api.getArrivals(null, null, null, null),
                api.getArrivals(null, "76", null, null))) {
            assertEmpty(ApiStatus.ACCESS_DISABLED, result);

            // The message contains the name of the setting
            assertEquals(source.getText(R.string.automation_access_disabled,
                    source.getText(R.string.pref_category_automation_saved_stops_title)),
                    result.getMessage());
        }
        assertFalse(source.areSavedStopsRead);
        assertEquals(0, requests.get());

        // The public information is still available
        assertEquals(ApiStatus.OK, api.getArrivals("0012", null, null, null).getStatus());
        assertEquals(ApiStatus.OK, api.findStops("stop", null, null).getStatus());
        assertFalse(source.areSavedStopsRead);
    }

    @Test
    public void missingSavedStopsAreAnError() {
        assertEmpty(ApiStatus.NO_SAVED_STOPS, api.getSavedStops(null, null));
        assertEmpty(ApiStatus.NO_SAVED_STOPS, api.getArrivals(null, "76", null, null));
    }

    @Test
    public void searchesAtAllSavedStops() {
        source.savedStops = Arrays.asList("0012", "0013");
        responses.put("0012", board(line("76", 1, 5), line("6", 2, 1)));
        responses.put("0013", board(line("76", 1, 2, 9)));

        assertEquals(Arrays.<Object>asList(1, 2, 5, 9), minutes(api.getArrivals(null, null, null, null)));

        ApiResult<Arrival> result = api.getArrivals(null, "76", null, null);
        assertEquals(Arrays.<Object>asList(2, 5, 9), minutes(result));
        assertEquals("0013", result.getRows().get(0).getStop());
        assertEquals("0012", result.getRows().get(1).getStop());
    }

    @Test
    public void failedStopDoesNotAffectTheOthers() {
        source.savedStops = Arrays.asList("0012", "0013");
        responses.put("0013", board(line("76", 1, 2)));

        ApiResult<Arrival> result = api.getArrivals(null, null, null, null);
        assertEquals(ApiStatus.OK, result.getStatus());
        assertEquals(1, result.getRows().size());
        assertEquals(source.getText(R.string.automation_failed_stops, "Stop 0012"), result.getMessage());

        // The line may be coming at the failed stop
        assertEmpty(ApiStatus.NETWORK_ERROR, api.getArrivals(null, "6", null, null));
    }

    @Test
    public void repeatedQueriesUseTheCache() {
        responses.put("0012", board(line("76", 1, 3)));

        api.getArrivals("0012", null, null, null);
        now = NOW + VirtualBoardsCache.EXPIRATION_MS - 1;
        ApiResult<Arrival> result = api.getArrivals("0012", "76", null, null);
        assertEquals(1, requests.get());
        assertEquals(NOW + 3 * 60 * 1000, result.getRows().get(0).getEpochMs());

        now = NOW + VirtualBoardsCache.EXPIRATION_MS;
        api.getArrivals("0012", null, null, null);
        assertEquals(2, requests.get());
    }

    @Test
    public void failedRequestsAreNotCached() {
        assertEmpty(ApiStatus.NETWORK_ERROR, api.getArrivals("0012", null, null, null));

        responses.put("0012", board(line("76", 1, 3)));
        assertEquals(ApiStatus.OK, api.getArrivals("0012", null, null, null).getStatus());
    }

    @Test
    public void returnsStops() {
        source.savedStops = Arrays.asList("0013", "0012");

        List<Stop> stops = api.getSavedStops(null, null).getRows();
        assertEquals(2, stops.size());
        assertEquals("0013", stops.get(0).getNumber());
        assertEquals("Stop 0013", stops.get(0).getName());
        assertEquals("bus,tram", stops.get(0).getType());
        assertEquals(42.5, stops.get(0).getLat(), 0);
        assertNull(stops.get(0).getLon());

        assertEquals(1, api.getSavedStops(null, "1").getRows().size());
        assertEquals(2, api.findStops("stop", "tram", null).getRows().size());
        assertEmpty(ApiStatus.STOP_NOT_FOUND, api.findStops("stop", "metro", null));
        assertEmpty(ApiStatus.STOP_NOT_FOUND, api.findStops("missing", null, null));
    }

    private static class FakeSource implements AutomationSource {

        private boolean allowed = true;
        private boolean areSavedStopsRead = false;
        private List<String> savedStops = Collections.emptyList();
        private Error prepareError;

        @Override
        public void prepare() {
            if (prepareError != null) {
                throw prepareError;
            }
        }

        @Override
        public boolean areSavedStopsAllowed() {
            return allowed;
        }

        @Override
        public List<StationEntity> getSavedStops() {
            areSavedStopsRead = true;
            List<StationEntity> stations = new ArrayList<>();
            for (String number : savedStops) {
                stations.add(getStop(number));
            }
            return stations;
        }

        @Override
        public StationEntity getStop(String number) {
            return Arrays.asList("0012", "0013").contains(number)
                    ? new StationEntity(null, number, "Stop " + number, "42.5", "EMPTY",
                    VehicleTypeEnum.BTT, "")
                    : null;
        }

        @Override
        public List<StationEntity> findStops(String query) {
            return "stop".equals(query)
                    ? Arrays.asList(getStop("0012"), getStop("0013"))
                    : Collections.<StationEntity>emptyList();
        }

        @Override
        public VehicleTypeEnum getVehicleTypes(StationEntity station) {
            return VehicleTypeEnum.BUS_TRAM;
        }

        @Override
        public String getDirection(VirtualBoardsLine line) {
            return "to " + line.getLastStopExtId();
        }

        @Override
        public String getArrivalText(VirtualBoardsLine line, String direction, String stopName,
                                     int minutes) {
            return line.getNumber() + " " + direction + " " + stopName + " " + minutes;
        }

        @Override
        public String getText(int textId, Object... args) {
            return textId + Arrays.toString(args);
        }
    }

}
