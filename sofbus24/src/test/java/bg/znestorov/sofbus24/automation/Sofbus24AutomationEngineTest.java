package bg.znestorov.sofbus24.automation;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import bg.znestorov.sofbus24.automation.tasker.TaskerProtocol;
import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class Sofbus24AutomationEngineTest {

    private static StationEntity makeStop(String number, String name, String extId,
                                          VehicleTypeEnum type, String lat, String lon) {
        StationEntity s = new StationEntity();
        s.setNumber(number);
        s.setName(name);
        s.setSkgtExtId(extId);
        s.setType(type);
        s.setLat(lat);
        s.setLon(lon);
        return s;
    }

    private static final class FakeBackend implements Sofbus24AutomationEngine.DataBackend {
        String language = "en";
        boolean savedAccessAllowed = false;
        final List<StationEntity> allStations = new ArrayList<>();
        final List<StationEntity> savedStops = new ArrayList<>();
        final Map<String, String> responsesByStop = new HashMap<>();
        final Map<String, IOException> errorsByStop = new HashMap<>();
        long nowMs = 1767355200000L; // 2026-01-02 12:00:00 UTC

        @Override
        public String getLanguage() {
            return language;
        }

        @Override
        public boolean isSavedStopsAccessAllowed() {
            return savedAccessAllowed;
        }

        @Override
        public StationEntity findStationByNumber(String normalizedStopCode) {
            for (StationEntity s : allStations) {
                if (normalizedStopCode.equals(s.getFormattedNumber())) {
                    return s;
                }
            }
            return null;
        }

        @Override
        public List<StationEntity> getAllStations() {
            return allStations;
        }

        @Override
        public List<StationEntity> getSavedStops() {
            return savedStops;
        }

        @Override
        public String resolveDirection(String lastStopExtId, String stName, String stNameEn,
                                       String routeName, String language) {
            if ("en".equals(language) && stNameEn != null && !stNameEn.isEmpty()) {
                return stNameEn;
            }
            return stName != null && !stName.isEmpty() ? stName : routeName;
        }

        @Override
        public String transliterateQuery(String rawQuery, String language) {
            if ("orlov".equalsIgnoreCase(rawQuery)) {
                return "орлов";
            }
            return rawQuery;
        }

        @Override
        public String fetchVirtualBoardsJson(StationEntity station, boolean allowCache) throws IOException {
            String code = station.getFormattedNumber();
            if (errorsByStop.containsKey(code)) {
                throw errorsByStop.get(code);
            }
            return responsesByStop.get(code);
        }

        @Override
        public long currentTimeMillis() {
            return nowMs;
        }

        @Override
        public TimeZone getTimeZone() {
            return TimeZone.getTimeZone("UTC");
        }
    }

    @Test
    public void privacyGateBlocksSavedStopsWhenOffInBothLanguages() {
        FakeBackend backend = new FakeBackend();
        backend.savedAccessAllowed = false;
        StationEntity stop12 = makeStop("12", "140-to SOU", "TM0012", VehicleTypeEnum.BTT, "42.74", "23.27");
        backend.allStations.add(stop12);
        backend.savedStops.add(stop12);
        backend.responsesByStop.put("0012",
                "{\"TM6\":{\"name\":\"6\",\"ext_id\":\"TM6\",\"type\":2,\"st_name\":\"ОБЕЛЯ\",\"st_name_en\":\"OBELYA\",\"details\":[{\"t\":4}]}}");

        Sofbus24AutomationEngine engine = new Sofbus24AutomationEngine(backend);

        // English: saved stops & arrivals without explicit stop are blocked
        backend.language = "en";
        StopsResult savedEn = engine.getSavedStops(null, null);
        assertEquals(AutomationStatus.ACCESS_DISABLED, savedEn.getStatus());
        assertTrue(savedEn.getStops().isEmpty());
        assertTrue(savedEn.getMessage().contains(AutomationTextFormatter.SWITCH_NAME_EN));

        ArrivalsResult arrivalsSavedEn = engine.getArrivals(null, "76", null, null, 5000L);
        assertEquals(AutomationStatus.ACCESS_DISABLED, arrivalsSavedEn.getStatus());
        assertTrue(arrivalsSavedEn.getMessage().contains(AutomationTextFormatter.SWITCH_NAME_EN));

        // Bulgarian: message names Bulgarian switch
        backend.language = "bg";
        StopsResult savedBg = engine.getSavedStops(null, null);
        assertEquals(AutomationStatus.ACCESS_DISABLED, savedBg.getStatus());
        assertTrue(savedBg.getMessage().contains(AutomationTextFormatter.SWITCH_NAME_BG));

        // Explicit stop & public stop lookup STILL WORK when privacy switch is OFF
        backend.language = "en";
        ArrivalsResult explicit = engine.getArrivals("12", null, null, null, 5000L);
        assertEquals(AutomationStatus.OK, explicit.getStatus());
        assertEquals(1, explicit.getArrivals().size());
        assertEquals("0012", explicit.getArrivals().get(0).getStop());

        StopsResult search = engine.findStops("12", null, null);
        assertEquals(AutomationStatus.OK, search.getStatus());
        assertEquals(1, search.getStops().size());
    }

    @Test
    public void sortsArrivalsSoonestFirstAndDisambiguatesByTypeAndLimit() {
        FakeBackend backend = new FakeBackend();
        backend.savedAccessAllowed = true;
        StationEntity s1 = makeStop("1287", "Pl. Orlov Most", "A1287", VehicleTypeEnum.BTT, "42.68", "23.33");
        StationEntity s2 = makeStop("0012", "140-to SOU", "TM0012", VehicleTypeEnum.BTT, "42.74", "23.27");
        backend.allStations.addAll(Arrays.asList(s1, s2));
        backend.savedStops.addAll(Arrays.asList(s1, s2));

        backend.responsesByStop.put("1287", "{"
                + "\"A6\":{\"name\":\"6\",\"ext_id\":\"A6\",\"type\":1,\"st_name_en\":\"GERMAN\",\"details\":[{\"t\":12},{\"t\":1}]},"
                + "\"A76\":{\"name\":\"76\",\"ext_id\":\"A76\",\"type\":1,\"st_name_en\":\"MLADOST 4\",\"details\":[{\"t\":0}]}"
                + "}");
        backend.responsesByStop.put("0012", "{"
                + "\"TM6\":{\"name\":\"6\",\"ext_id\":\"TM6\",\"type\":2,\"st_name_en\":\"OBELYA\",\"details\":[{\"t\":5}]}"
                + "}");

        Sofbus24AutomationEngine engine = new Sofbus24AutomationEngine(backend);

        // All saved stops sorted soonest first: 0m (76), 1m (bus 6), 5m (tram 6), 12m (bus 6)
        ArrivalsResult all = engine.getArrivals(null, null, null, null, 5000L);
        assertEquals(AutomationStatus.OK, all.getStatus());
        assertEquals(4, all.getArrivals().size());
        assertEquals(0, all.getArrivals().get(0).getMinutes());
        assertEquals("76", all.getArrivals().get(0).getLine());
        assertTrue(all.getArrivals().get(0).getText().contains("arriving now"));
        assertEquals(1, all.getArrivals().get(1).getMinutes());
        assertTrue(all.getArrivals().get(1).getText().contains("in 1 minute"));
        assertEquals(5, all.getArrivals().get(2).getMinutes());
        assertEquals("tram", all.getArrivals().get(2).getType());
        assertEquals(12, all.getArrivals().get(3).getMinutes());

        // Type disambiguation for line 6 (tram vs bus)
        ArrivalsResult tram6 = engine.getArrivals(null, "6", "tram", null, 5000L);
        assertEquals(AutomationStatus.OK, tram6.getStatus());
        assertEquals(1, tram6.getArrivals().size());
        assertEquals("0012", tram6.getArrivals().get(0).getStop());
        assertEquals("tram", tram6.getArrivals().get(0).getType());

        // Limit
        ArrivalsResult top2 = engine.getArrivals(null, null, null, "2", 5000L);
        assertEquals(AutomationStatus.OK, top2.getStatus());
        assertEquals(2, top2.getArrivals().size());
        assertEquals(0, top2.getArrivals().get(0).getMinutes());
        assertEquals(1, top2.getArrivals().get(1).getMinutes());
    }

    @Test
    public void partialFailureAcrossSavedStopsPreservesWorkingStops() {
        FakeBackend backend = new FakeBackend();
        backend.savedAccessAllowed = true;
        StationEntity okStop = makeStop("1287", "Pl. Orlov Most", "A1287", VehicleTypeEnum.BTT, "42.68", "23.33");
        StationEntity failingStop = makeStop("0012", "140-to SOU", "TM0012", VehicleTypeEnum.BTT, "42.74", "23.27");
        backend.allStations.addAll(Arrays.asList(okStop, failingStop));
        backend.savedStops.addAll(Arrays.asList(okStop, failingStop));

        backend.responsesByStop.put("1287",
                "{\"A76\":{\"name\":\"76\",\"ext_id\":\"A76\",\"type\":1,\"st_name_en\":\"MLADOST 4\",\"details\":[{\"t\":7}]}}");
        backend.errorsByStop.put("0012", new IOException("timeout"));

        Sofbus24AutomationEngine engine = new Sofbus24AutomationEngine(backend);
        ArrivalsResult result = engine.getArrivals(null, null, null, null, 5000L);

        assertEquals(AutomationStatus.OK, result.getStatus());
        assertEquals(1, result.getArrivals().size());
        assertEquals("1287", result.getArrivals().get(0).getStop());
        assertEquals(Collections.singletonList("0012"), result.getFailedStops());
        assertTrue(result.getMessage().contains("0012"));
    }

    @Test
    public void handlesAllErrorAndEmptyStatusesCleanly() {
        FakeBackend backend = new FakeBackend();
        backend.savedAccessAllowed = true;
        StationEntity emptyStop = makeStop("0012", "140-to SOU", "TM0012", VehicleTypeEnum.BTT, "42.74", "23.27");
        StationEntity errorStop = makeStop("0099", "Broken Stop", "A0099", VehicleTypeEnum.BTT, "42.70", "23.30");
        backend.allStations.addAll(Arrays.asList(emptyStop, errorStop));
        backend.responsesByStop.put("0012", "{}");
        backend.errorsByStop.put("0099", new IOException("offline"));

        Sofbus24AutomationEngine engine = new Sofbus24AutomationEngine(backend);

        // no_saved_stops
        assertEquals(AutomationStatus.NO_SAVED_STOPS, engine.getSavedStops(null, null).getStatus());
        assertEquals(AutomationStatus.NO_SAVED_STOPS, engine.getArrivals(null, null, null, null, 5000L).getStatus());

        // stop_not_found
        assertEquals(AutomationStatus.STOP_NOT_FOUND, engine.getArrivals("9999", null, null, null, 5000L).getStatus());
        assertEquals(AutomationStatus.STOP_NOT_FOUND, engine.findStops("nonexistent", null, null).getStatus());

        // no_arrivals (distinct from network_error)
        ArrivalsResult noArr = engine.getArrivals("0012", null, null, null, 5000L);
        assertEquals(AutomationStatus.NO_ARRIVALS, noArr.getStatus());
        assertFalse(noArr.isFailure());

        // network_error
        ArrivalsResult netErr = engine.getArrivals("0099", null, null, null, 5000L);
        assertEquals(AutomationStatus.NETWORK_ERROR, netErr.getStatus());
        assertTrue(netErr.isFailure());

        // bad_request
        assertEquals(AutomationStatus.BAD_REQUEST, engine.getArrivals("abc", null, null, null, 5000L).getStatus());
        assertEquals(AutomationStatus.BAD_REQUEST, engine.getArrivals("0012", null, "plane", null, 5000L).getStatus());
        assertEquals(AutomationStatus.BAD_REQUEST, engine.getArrivals("0012", null, null, "-2", 5000L).getStatus());
        assertEquals(AutomationStatus.BAD_REQUEST, engine.findStops("", null, null).getStatus());
    }

    @Test
    public void mapsArrivalsAndErrorsToTaskerVariables() {
        ArrivalRow row = new ArrivalRow("0012", "140-to SOU", "6", "tram",
                "Obelya", 10, "12:10", 1767355800000L,
                "Tram 6 to Obelya at 140-to SOU (0012) in 10 minutes (12:10)");
        ArrivalsResult okResult = new ArrivalsResult(
                AutomationStatus.OK, "Found 1 arrival.", row.getText() + ".",
                Collections.singletonList(row), Collections.<String>emptyList());

        Map<String, String> vars = TaskerProtocol.buildVariablesMap(okResult);
        assertEquals("ok", vars.get(TaskerProtocol.VAR_STATUS));
        assertEquals("1", vars.get(TaskerProtocol.VAR_COUNT));
        assertEquals("10", vars.get("%sofbus_minutes1"));
        assertEquals("6", vars.get("%sofbus_line1"));
        assertEquals("0012", vars.get("%sofbus_stop1"));
        assertEquals("12:10", vars.get("%sofbus_time1"));
        assertEquals("tram", vars.get("%sofbus_type1"));
        assertEquals(row.getText() + ".", vars.get(TaskerProtocol.VAR_TEXT));
        assertNull(vars.get(TaskerProtocol.VAR_ERRMSG));

        ArrivalsResult errResult = new ArrivalsResult(
                AutomationStatus.ACCESS_DISABLED, "Access disabled", "Access disabled",
                Collections.<ArrivalRow>emptyList(), Collections.<String>emptyList());
        Map<String, String> errVars = TaskerProtocol.buildVariablesMap(errResult);
        assertEquals("access_disabled", errVars.get(TaskerProtocol.VAR_STATUS));
        assertEquals("Access disabled", errVars.get(TaskerProtocol.VAR_ERRMSG));
        assertEquals("0", errVars.get(TaskerProtocol.VAR_COUNT));
    }

    @Test
    public void formatsBulgarianSpokenTextProperly() {
        String now = AutomationTextFormatter.formatArrivalText(
                "bus", "76", "ж.к. Младост 4", "Пл. Орлов Мост", "1287", 0, "12:00", "bg");
        assertEquals("Автобус 76 за ж.к. Младост 4 на спирка Пл. Орлов Мост (1287) пристига сега (12:00)", now);

        String oneMin = AutomationTextFormatter.formatArrivalText(
                "tram", "6", "Обеля", "140-то СОУ", "0012", 1, "12:01", "bg");
        assertEquals("Трамвай 6 за Обеля на спирка 140-то СОУ (0012) след 1 минута (12:01)", oneMin);
    }
}
