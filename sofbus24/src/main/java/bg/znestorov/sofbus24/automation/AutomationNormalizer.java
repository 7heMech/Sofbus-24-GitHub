package bg.znestorov.sofbus24.automation;

import java.util.Locale;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

/**
 * Pure Java normalization and matching utilities for stops, lines, vehicle types, and query limits.
 */
public final class AutomationNormalizer {

    public static final String TYPE_BUS = "bus";
    public static final String TYPE_TRAM = "tram";
    public static final String TYPE_TROLLEY = "trolley";
    public static final String TYPE_METRO = "metro";

    private static final Locale BG_LOCALE = new Locale("bg");

    private AutomationNormalizer() {
    }

    /**
     * Normalize a user-supplied stop code.
     * Accepts 1 to 6 ASCII digits (e.g. "12", "0012", "1287", "100000").
     * Surface stops are zero-padded to 4 digits; metro stops (>= 100000) keep 6 digits.
     *
     * @param raw raw stop code input
     * @return normalized stop code, or null if invalid
     */
    public static String normalizeStopCode(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 6) {
            return null;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        int number;
        try {
            number = Integer.parseInt(trimmed);
        } catch (NumberFormatException e) {
            return null;
        }
        if (number <= 0 && !"0".equals(trimmed) && !"0000".equals(trimmed)) {
            return null;
        }
        if (number >= 100000) {
            return String.valueOf(number);
        }
        return String.format(Locale.US, "%04d", number);
    }

    /**
     * Convert a normalized stop code to the unpadded integer string stored in SOF_STAT.STAT_NUMBER.
     */
    public static String toDbStopNumber(String normalizedStopCode) {
        if (normalizedStopCode == null) {
            return null;
        }
        String stripped = normalizedStopCode.replaceFirst("^0+(?!$)", "");
        return stripped.isEmpty() ? "0" : stripped;
    }

    /**
     * Normalize a transit line name for case-, script-, and leading-zero-insensitive comparison.
     * Maps Cyrillic lookalike letters used in Sofia line names (e.g. "9А", "М1", "Х10", "8ТМ")
     * to their Latin equivalents so "9A" matches "9А" and "m1" matches "M1".
     */
    public static String normalizeLine(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(upper.length());
        boolean allDigits = true;
        for (int i = 0; i < upper.length(); i++) {
            char c = upper.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            char mapped = mapCyrillicLineChar(c);
            if (mapped < '0' || mapped > '9') {
                allDigits = false;
            }
            sb.append(mapped);
        }
        if (sb.length() == 0) {
            return null;
        }
        String result = sb.toString();
        if (allDigits) {
            result = result.replaceFirst("^0+(?!$)", "");
        }
        return result;
    }

    private static char mapCyrillicLineChar(char c) {
        switch (c) {
            case '\u0410': // А
                return 'A';
            case '\u0412': // В
                return 'B';
            case '\u0415': // Е
                return 'E';
            case '\u041A': // К
                return 'K';
            case '\u041C': // М
                return 'M';
            case '\u041D': // Н
                return 'N';
            case '\u041E': // О
                return 'O';
            case '\u0420': // Р
                return 'P';
            case '\u0421': // С
                return 'C';
            case '\u0422': // Т
                return 'T';
            case '\u0425': // Х
                return 'X';
            default:
                return c;
        }
    }

    /**
     * Check whether two line identifiers refer to the same line.
     */
    public static boolean linesMatch(String lineA, String lineB) {
        String normA = normalizeLine(lineA);
        String normB = normalizeLine(lineB);
        return normA != null && normA.equals(normB);
    }

    /**
     * Validate and normalize an optional vehicle type query parameter.
     *
     * @param raw null/blank or one of bus, tram, trolley, metro (case-insensitive)
     * @return canonical lowercase type, or null if not supplied
     * @throws IllegalArgumentException if raw is non-blank and not a valid vehicle type
     */
    public static String normalizeTypeFilter(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String lower = raw.trim().toLowerCase(Locale.US);
        switch (lower) {
            case TYPE_BUS:
            case TYPE_TRAM:
            case TYPE_TROLLEY:
            case TYPE_METRO:
                return lower;
            default:
                throw new IllegalArgumentException(
                        "Invalid type '" + raw + "'. Expected one of: bus, tram, trolley, metro.");
        }
    }

    /**
     * Validate and parse an optional positive integer limit parameter.
     *
     * @param raw null/blank or positive integer string
     * @return positive Integer, or null if not supplied
     * @throws IllegalArgumentException if raw is non-blank and not a positive integer
     */
    public static Integer parseLimit(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value <= 0) {
                throw new IllegalArgumentException("Invalid limit '" + raw + "'. Must be a positive integer.");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid limit '" + raw + "'. Must be a positive integer.");
        }
    }

    /**
     * Map a VehicleTypeEnum to the canonical API string (bus, tram, trolley, metro).
     */
    public static String canonicalVehicleType(VehicleTypeEnum type) {
        if (type == null) {
            return TYPE_BUS;
        }
        switch (type) {
            case TRAM:
                return TYPE_TRAM;
            case TROLLEY:
                return TYPE_TROLLEY;
            case METRO:
            case METRO1:
            case METRO2:
            case METRO3:
            case METRO4:
                return TYPE_METRO;
            case BUS:
            default:
                return TYPE_BUS;
        }
    }

    /**
     * Determine the canonical stop type (bus, tram, trolley, metro) from a StationEntity.
     */
    public static String canonicalStopType(StationEntity station) {
        if (station == null) {
            return TYPE_BUS;
        }
        if (station.isMetroStationByType()) {
            return TYPE_METRO;
        }
        String extId = station.getSkgtExtId();
        if (extId != null) {
            String upper = extId.toUpperCase(Locale.US);
            if (upper.startsWith("M")) {
                return TYPE_METRO;
            }
            if (upper.startsWith("TM")) {
                return TYPE_TRAM;
            }
            if (upper.startsWith("TB")) {
                return TYPE_TROLLEY;
            }
            if (upper.startsWith("A")) {
                return TYPE_BUS;
            }
        }
        return canonicalVehicleType(station.getType());
    }

    /**
     * Parse a coordinate string stored in StationEntity into a Double, or null if missing/EMPTY.
     */
    public static Double parseCoordinate(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "EMPTY".equalsIgnoreCase(trimmed)) {
            return null;
        }
        try {
            return Double.parseDouble(trimmed.replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Match a station against a search query (stop code or name, case-insensitive Unicode).
     *
     * @param stationNumber   formatted or raw station number
     * @param stationName     station display name (in app language)
     * @param rawQuery        raw user query
     * @param translitQuery   optional transliterated query (e.g. Latin -> Cyrillic or Cyrillic -> Latin)
     * @return match rank (0 = exact stop code, 1 = prefix match, 2 = substring match), or -1 if no match
     */
    public static int matchStopRank(String stationNumber, String stationName,
                                    String rawQuery, String translitQuery) {
        if (rawQuery == null || rawQuery.trim().isEmpty()) {
            return -1;
        }
        String q = rawQuery.trim().toLowerCase(BG_LOCALE);
        String qTranslit = translitQuery != null ? translitQuery.trim().toLowerCase(BG_LOCALE) : "";

        String normalizedStop = normalizeStopCode(stationNumber);
        String unpaddedStop = normalizedStop != null ? toDbStopNumber(normalizedStop) : "";
        String normalizedQueryStop = normalizeStopCode(rawQuery);

        if (normalizedStop != null && normalizedQueryStop != null
                && normalizedStop.equals(normalizedQueryStop)) {
            return 0;
        }

        String nameLower = stationName != null ? stationName.toLowerCase(BG_LOCALE) : "";

        if ((normalizedStop != null && (normalizedStop.startsWith(q) || unpaddedStop.startsWith(q)))
                || nameLower.startsWith(q)
                || (!qTranslit.isEmpty() && nameLower.startsWith(qTranslit))) {
            return 1;
        }

        if ((normalizedStop != null && (normalizedStop.contains(q) || unpaddedStop.contains(q)))
                || nameLower.contains(q)
                || (!qTranslit.isEmpty() && nameLower.contains(qTranslit))) {
            return 2;
        }

        return -1;
    }

    /**
     * Compare two line numbers in natural order (numeric prefix first, then suffix).
     */
    public static int compareLines(String a, String b) {
        String na = a == null ? "" : a;
        String nb = b == null ? "" : b;
        int numA = leadingNumber(na);
        int numB = leadingNumber(nb);
        if (numA != numB) {
            return Integer.compare(numA, numB);
        }
        return na.compareToIgnoreCase(nb);
    }

    private static int leadingNumber(String s) {
        int end = 0;
        while (end < s.length() && s.charAt(end) >= '0' && s.charAt(end) <= '9') {
            end++;
        }
        if (end == 0) {
            return Integer.MAX_VALUE;
        }
        try {
            return Integer.parseInt(s.substring(0, end));
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }
}
