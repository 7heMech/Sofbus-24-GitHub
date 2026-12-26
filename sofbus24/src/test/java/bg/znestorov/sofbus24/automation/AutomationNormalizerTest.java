package bg.znestorov.sofbus24.automation;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AutomationNormalizerTest {

    @Test
    public void normalizesStopCodesConsistently() {
        assertEquals("0012", AutomationNormalizer.normalizeStopCode("12"));
        assertEquals("0012", AutomationNormalizer.normalizeStopCode("0012"));
        assertEquals("0012", AutomationNormalizer.normalizeStopCode(" 00012 "));
        assertEquals("1287", AutomationNormalizer.normalizeStopCode("1287"));
        assertEquals("100000", AutomationNormalizer.normalizeStopCode("100000"));
        assertEquals("100308", AutomationNormalizer.normalizeStopCode("100308"));

        assertNull(AutomationNormalizer.normalizeStopCode(null));
        assertNull(AutomationNormalizer.normalizeStopCode(""));
        assertNull(AutomationNormalizer.normalizeStopCode("   "));
        assertNull(AutomationNormalizer.normalizeStopCode("abc"));
        assertNull(AutomationNormalizer.normalizeStopCode("-12"));
        assertNull(AutomationNormalizer.normalizeStopCode("12a"));
        assertNull(AutomationNormalizer.normalizeStopCode("1234567"));
    }

    @Test
    public void normalizesAndMatchesLinesAcrossScriptsAndLeadingZeroes() {
        assertTrue(AutomationNormalizer.linesMatch("76", "076"));
        assertTrue(AutomationNormalizer.linesMatch("9A", "9\u0410")); // Latin A vs Cyrillic А
        assertTrue(AutomationNormalizer.linesMatch("m1", "\u041C1")); // Latin m vs Cyrillic М
        assertTrue(AutomationNormalizer.linesMatch("8tm", "8\u0422\u041C"));
        assertTrue(AutomationNormalizer.linesMatch("x10", "\u042510"));
        assertFalse(AutomationNormalizer.linesMatch("76", "72"));
        assertFalse(AutomationNormalizer.linesMatch("76", null));
    }

    @Test
    public void validatesTypeFiltersAndLimits() {
        assertNull(AutomationNormalizer.normalizeTypeFilter(null));
        assertNull(AutomationNormalizer.normalizeTypeFilter("  "));
        assertEquals("bus", AutomationNormalizer.normalizeTypeFilter("BUS"));
        assertEquals("tram", AutomationNormalizer.normalizeTypeFilter(" tram "));
        assertEquals("trolley", AutomationNormalizer.normalizeTypeFilter("Trolley"));
        assertEquals("metro", AutomationNormalizer.normalizeTypeFilter("metro"));

        assertNull(AutomationNormalizer.parseLimit(null));
        assertNull(AutomationNormalizer.parseLimit(""));
        assertEquals(Integer.valueOf(5), AutomationNormalizer.parseLimit("5"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsUnknownTypeFilter() {
        AutomationNormalizer.normalizeTypeFilter("ferry");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsZeroLimit() {
        AutomationNormalizer.parseLimit("0");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonNumericLimit() {
        AutomationNormalizer.parseLimit("five");
    }

    @Test
    public void matchesUnicodeCyrillicAndRanksExactStopFirst() {
        assertEquals(0, AutomationNormalizer.matchStopRank("0012", "140-ТО СОУ", "12", "12"));
        assertEquals(0, AutomationNormalizer.matchStopRank("0012", "140-ТО СОУ", "0012", "0012"));
        assertEquals(2, AutomationNormalizer.matchStopRank("1287", "ПЛ. ОРЛОВ МОСТ", "орлов", "орлов"));
        assertEquals(1, AutomationNormalizer.matchStopRank("100308", "ОРЛОВ МОСТ", "орлов", "орлов"));
        assertEquals(1, AutomationNormalizer.matchStopRank("0378", "Женски пазар", "женски", "женски"));
        assertEquals(2, AutomationNormalizer.matchStopRank("1287", "ПЛ. ОРЛОВ МОСТ", "orlov", "орлов"));
        assertEquals(-1, AutomationNormalizer.matchStopRank("0012", "140-ТО СОУ", "орлов", "орлов"));
    }

    @Test
    public void buildsSurfaceAndMetroRequestBodies() {
        StationEntity surface = new StationEntity();
        surface.setNumber("12");
        surface.setType(VehicleTypeEnum.BTT);
        assertEquals("{\"stop\":\"0012\"}", VirtualBoardsClient.buildRequestBody(surface));

        StationEntity metro = new StationEntity();
        metro.setNumber("100308");
        metro.setType(VehicleTypeEnum.METRO);
        assertEquals("{\"stop\":\"308\", \"type\":\"3\"}", VirtualBoardsClient.buildRequestBody(metro));
    }

    @Test
    public void parsesValidAndInvalidDeepLinks() {
        DeepLinkParser.ParsedDeepLink simple = DeepLinkParser.parse(
                "sofbus24", "stop", Collections.singletonList("12"), null, null);
        assertTrue(simple.isValid());
        assertEquals("0012", simple.getStopCode());
        assertNull(simple.getLine());

        DeepLinkParser.ParsedDeepLink withLine = DeepLinkParser.parse(
                "sofbus24", "stop", Collections.singletonList("0012"), "76", "bus");
        assertTrue(withLine.isValid());
        assertEquals("0012", withLine.getStopCode());
        assertEquals("76", withLine.getLine());
        assertEquals("bus", withLine.getType());

        assertFalse(DeepLinkParser.parse("http", "stop", Collections.singletonList("0012"), null, null).isValid());
        assertFalse(DeepLinkParser.parse("sofbus24", "other", Collections.singletonList("0012"), null, null).isValid());
        assertFalse(DeepLinkParser.parse("sofbus24", "stop", Collections.<String>emptyList(), null, null).isValid());
        assertFalse(DeepLinkParser.parse("sofbus24", "stop", Arrays.asList("bad"), null, null).isValid());
        assertFalse(DeepLinkParser.parse("sofbus24", "stop", Collections.singletonList("0012"), "76", "spaceship").isValid());
    }
}
