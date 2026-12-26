package bg.znestorov.sofbus24.virtualboards;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParseException;

import org.junit.Test;

import java.util.List;

import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

public class VirtualBoardsParserTest {

    // The real response for {"stop":"0012"}
    private static final String TRAM_RESPONSE = "{\"TM0680_TM32\":{\"id\":7,\"name\":\"6\","
            + "\"ext_id\":\"TM32\",\"type\":2,\"route_name\":\"Ж.К. ИВАН ВАЗОВ - Ж.К. ОБЕЛЯ-2\","
            + "\"st_name\":\"Ж.К. ОБЕЛЯ-2\",\"st_name_en\":\"ZH.K. OBELYA-2\",\"st_code\":\"0680\","
            + "\"details\":[{\"t\":10,\"ac\":true,\"wheelchairs\":true,\"bikes\":false},"
            + "{\"t\":27,\"ac\":false,\"wheelchairs\":true,\"bikes\":false}],\"last_stop\":\"TM0680\"}}";

    private static String line(String type, String extId, String details) {
        return "{\"X\":{\"name\":\"1\",\"type\":" + type + ",\"ext_id\":\"" + extId
                + "\",\"details\":" + details + "}}";
    }

    @Test
    public void parsesRealResponse() {
        List<VirtualBoardsLine> lines = VirtualBoardsParser.parse(TRAM_RESPONSE);

        assertEquals(1, lines.size());
        VirtualBoardsLine line = lines.get(0);
        assertEquals("6", line.getNumber());
        assertEquals(VehicleTypeEnum.TRAM, line.getType());
        assertEquals("Ж.К. ИВАН ВАЗОВ - Ж.К. ОБЕЛЯ-2", line.getRouteName());
        assertEquals("TM0680", line.getLastStopExtId());
        assertEquals("Ж.К. ОБЕЛЯ-2", line.getLastStopName());
        assertEquals(2, line.getVehicles().size());
        assertEquals(10, line.getVehicles().get(0).getMinutes());
        assertEquals(27, line.getVehicles().get(1).getMinutes());
        assertTrue(line.getVehicles().get(0).getDetails().get("ac").getAsBoolean());
    }

    @Test
    public void recognizesTypes() {
        assertEquals(VehicleTypeEnum.BUS,
                VirtualBoardsParser.parse(line("1", "A76", "[]")).get(0).getType());
        assertEquals(VehicleTypeEnum.TROLLEY,
                VirtualBoardsParser.parse(line("4", "TB2", "[]")).get(0).getType());
        assertEquals(VehicleTypeEnum.METRO4,
                VirtualBoardsParser.parse(line("3", "M4", "[]")).get(0).getType());
        assertEquals(VehicleTypeEnum.BUS,
                VirtualBoardsParser.parse(line("99", "Z1", "[]")).get(0).getType());
    }

    @Test
    public void emptyResponseIsNotAnError() {
        assertTrue(VirtualBoardsParser.parse("{}").isEmpty());
        assertTrue(VirtualBoardsParser.parse("[]").isEmpty());
    }

    @Test
    public void skipsVehiclesWithoutTimeOrAlreadyGone() {
        List<VirtualBoardsLine.Vehicle> vehicles = VirtualBoardsParser.parse(line("1", "A1",
                "[{\"t\":null},{},{\"t\":-1},{\"t\":0},{\"t\":\"5\"}]")).get(0).getVehicles();

        assertEquals(2, vehicles.size());
        assertEquals(0, vehicles.get(0).getMinutes());
        assertEquals(5, vehicles.get(1).getMinutes());
    }

    @Test
    public void unexpectedResponseIsAnError() {
        String[] responses = {null, "", "null", "text", "[1]", "{\"X\":{}}",
                "<!DOCTYPE html><html><body>Error</body></html>",
                // SKGT redirects to this one, when the cookies are not valid
                "{\"DOCS_URL\":\"https://webportal.sofiatraffic.bg/\"}"};

        for (String response : responses) {
            assertThrows(response, JsonParseException.class,
                    () -> VirtualBoardsParser.parse(response));
        }
    }

}
