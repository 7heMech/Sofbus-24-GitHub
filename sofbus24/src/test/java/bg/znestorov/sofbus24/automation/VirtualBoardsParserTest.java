package bg.znestorov.sofbus24.automation;

import org.junit.Test;

import java.util.List;
import java.util.TimeZone;

import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VirtualBoardsParserTest {

    private static final String REAL_SAMPLE_JSON =
            "{\"TM0680_TM32\":{\"id\":7,\"name\":\"6\",\"ext_id\":\"TM32\",\"type\":2,"
                    + "\"route_name\":\"Ж.К. ИВАН ВАЗОВ - Ж.К. ОБЕЛЯ-2\","
                    + "\"st_name\":\"Ж.К. ОБЕЛЯ-2\",\"st_name_en\":\"ZH.K. OBELYA-2\","
                    + "\"st_code\":\"0680\","
                    + "\"details\":["
                    + "{\"t\":27,\"ac\":false,\"wheelchairs\":true,\"bikes\":false},"
                    + "{\"t\":10,\"ac\":true,\"wheelchairs\":true,\"bikes\":false}"
                    + "],"
                    + "\"last_stop\":\"TM0680\"}}";

    @Test
    public void parsesRealSofiatrafficSampleAndSortsArrivals() throws Exception {
        // 2026-01-01 23:55:00 UTC
        long nowMs = 1767311700000L;
        TimeZone utc = TimeZone.getTimeZone("UTC");

        List<VirtualBoardsParser.ParsedLine> lines = VirtualBoardsParser.parse(
                REAL_SAMPLE_JSON, nowMs, utc,
                new VirtualBoardsParser.DirectionResolver() {
                    @Override
                    public String resolve(String lastStopExtId, String stName,
                                          String stNameEn, String routeName) {
                        assertEquals("TM0680", lastStopExtId);
                        return stNameEn;
                    }
                });

        assertEquals(1, lines.size());
        VirtualBoardsParser.ParsedLine line = lines.get(0);
        assertEquals("6", line.getLine());
        assertEquals(VehicleTypeEnum.TRAM, line.getVehicleType());
        assertEquals("tram", line.getCanonicalType());
        assertEquals("ZH.K. OBELYA-2", line.getDirection());

        List<VirtualBoardsParser.ParsedArrival> arrivals = line.getArrivals();
        assertEquals(2, arrivals.size());

        // Soonest first (10 min before 27 min), with midnight rollover 23:55 + 10m = 00:05
        assertEquals(10, arrivals.get(0).getMinutes());
        assertEquals(nowMs + 10 * 60_000L, arrivals.get(0).getEpochMs());
        assertEquals("00:05", arrivals.get(0).getTimeHHmm());
        assertTrue(arrivals.get(0).hasAirConditioning());
        assertTrue(arrivals.get(0).isWheelchairAccessible());
        assertFalse(arrivals.get(0).hasBicycleMount());

        assertEquals(27, arrivals.get(1).getMinutes());
        assertEquals("00:22", arrivals.get(1).getTimeHHmm());
        assertFalse(arrivals.get(1).hasAirConditioning());
    }

    @Test
    public void parsesMetroAndMixedVehicleTypes() throws Exception {
        String json = "{"
                + "\"M1_1\":{\"name\":\"M1\",\"ext_id\":\"M1\",\"type\":3,\"st_name\":\"СЛИВНИЦА\",\"details\":[{\"t\":3}]},"
                + "\"A6_1\":{\"name\":\"6\",\"ext_id\":\"A6\",\"type\":1,\"st_name\":\"ГЕРМАН\",\"details\":[{\"t\":5}]},"
                + "\"TB6_1\":{\"name\":\"6\",\"ext_id\":\"TB6\",\"type\":4,\"st_name\":\"ЛОЗЕНЕЦ\",\"details\":[{\"t\":2}]}"
                + "}";
        List<VirtualBoardsParser.ParsedLine> lines = VirtualBoardsParser.parse(
                json, 1767311700000L, TimeZone.getTimeZone("UTC"), null);

        assertEquals(3, lines.size());
        boolean sawMetro = false;
        boolean sawBus = false;
        boolean sawTrolley = false;
        for (VirtualBoardsParser.ParsedLine line : lines) {
            if ("M1".equals(line.getLine())) {
                assertEquals(VehicleTypeEnum.METRO1, line.getVehicleType());
                assertEquals("metro", line.getCanonicalType());
                sawMetro = true;
            } else if ("bus".equals(line.getCanonicalType())) {
                assertEquals("6", line.getLine());
                sawBus = true;
            } else if ("trolley".equals(line.getCanonicalType())) {
                assertEquals("6", line.getLine());
                sawTrolley = true;
            }
        }
        assertTrue(sawMetro && sawBus && sawTrolley);
    }

    @Test
    public void handlesEmptyObjectAndEmptyArray() throws Exception {
        assertTrue(VirtualBoardsParser.parse("{}", 1000L, TimeZone.getTimeZone("UTC"), null).isEmpty());
        assertTrue(VirtualBoardsParser.parse("[]", 1000L, TimeZone.getTimeZone("UTC"), null).isEmpty());
    }

    @Test
    public void skipsInvalidAndNegativeTimes() throws Exception {
        String json = "{\"A76\":{\"name\":\"76\",\"ext_id\":\"A76\",\"type\":1,\"st_name\":\"МЛАДОСТ 4\","
                + "\"details\":[{\"t\":-5},{\"t\":\"bad\"},{},{\"t\":0},{\"t\":4}]}}";
        List<VirtualBoardsParser.ParsedLine> lines = VirtualBoardsParser.parse(
                json, 1767311700000L, TimeZone.getTimeZone("UTC"), null);

        assertEquals(1, lines.size());
        assertEquals(2, lines.get(0).getArrivals().size());
        assertEquals(0, lines.get(0).getArrivals().get(0).getMinutes());
        assertEquals(4, lines.get(0).getArrivals().get(1).getMinutes());
    }

    @Test(expected = VirtualBoardsParser.ParseException.class)
    public void rejectsMalformedJson() throws Exception {
        VirtualBoardsParser.parse("{not-json", 1000L, TimeZone.getTimeZone("UTC"), null);
    }

    @Test(expected = VirtualBoardsParser.ParseException.class)
    public void rejectsBlankInput() throws Exception {
        VirtualBoardsParser.parse("   ", 1000L, TimeZone.getTimeZone("UTC"), null);
    }
}
