package bg.znestorov.sofbus24.automation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.function.ThrowingRunnable;

import java.util.Locale;

import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

public class ApiInputTest {

    private static void assertBadRequest(ThrowingRunnable runnable) {
        assertEquals(ApiStatus.BAD_REQUEST, assertThrows(ApiException.class, runnable).getStatus());
    }

    @Test
    public void normalizesStops() throws Exception {
        assertNull(ApiInput.getStop(null));
        assertEquals("0012", ApiInput.getStop("12"));
        assertEquals("0012", ApiInput.getStop("0012"));
        assertEquals("0012", ApiInput.getStop(" 000000012 "));
        assertEquals("1287", ApiInput.getStop("1287"));
        assertEquals("100007", ApiInput.getStop("100007"));
    }

    @Test
    public void stopDoesNotDependOnTheDeviceLanguage() throws Exception {
        Locale locale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"));
            assertEquals("0012", ApiInput.getStop("12"));
        } finally {
            Locale.setDefault(locale);
        }
    }

    @Test
    public void rejectsBadStops() {
        for (String stop : new String[]{"", " ", "abc", "-12", "12a", "1 OR 1=1", "1234567", "%stop"}) {
            assertBadRequest(() -> ApiInput.getStop(stop));
        }
    }

    @Test
    public void normalizesLines() throws Exception {
        assertNull(ApiInput.getLine(null));
        assertEquals("76", ApiInput.getLine(" 076 "));
        assertEquals("N1", ApiInput.getLine("n1"));
        // The first one is in Cyrillic and the second one is in Latin
        assertEquals("9A", ApiInput.getLine("9а"));
        assertEquals("9A", ApiInput.getLine("9a"));
    }

    @Test
    public void rejectsBadLines() {
        for (String line : new String[]{"", "  ", "%line1", "7'6", "12345678901"}) {
            assertBadRequest(() -> ApiInput.getLine(line));
        }
    }

    @Test
    public void validatesTypes() throws Exception {
        assertNull(ApiInput.getType(null));
        assertEquals("tram", ApiInput.getType(" Tram"));
        assertBadRequest(() -> ApiInput.getType("ship"));
        assertBadRequest(() -> ApiInput.getType(""));
    }

    @Test
    public void validatesLimits() throws Exception {
        assertEquals(7, ApiInput.getLimit(null, 7));
        assertEquals(3, ApiInput.getLimit("3", 7));
        for (String limit : new String[]{"", "0", "-1", "x", "99999999999"}) {
            assertBadRequest(() -> ApiInput.getLimit(limit, 7));
        }
    }

    @Test
    public void comparesLines() throws Exception {
        assertTrue(ApiInput.isSameLine(null, null, "76", VehicleTypeEnum.BUS));
        assertTrue(ApiInput.isSameLine("76", null, "76", VehicleTypeEnum.BUS));
        assertFalse(ApiInput.isSameLine("7", null, "76", VehicleTypeEnum.BUS));
        assertTrue(ApiInput.isSameLine(ApiInput.getLine("9a"), null, "9А", VehicleTypeEnum.BUS));

        // There are a bus, a tram and a trolley with number 4
        assertTrue(ApiInput.isSameLine("4", "tram", "4", VehicleTypeEnum.TRAM));
        assertFalse(ApiInput.isSameLine("4", "tram", "4", VehicleTypeEnum.TROLLEY));

        assertTrue(ApiInput.isSameLine("M4", null, "M4", VehicleTypeEnum.METRO4));
        assertTrue(ApiInput.isSameLine("4", "metro", "M4", VehicleTypeEnum.METRO4));
        assertFalse(ApiInput.isSameLine("4", null, "M4", VehicleTypeEnum.METRO4));
    }

}
