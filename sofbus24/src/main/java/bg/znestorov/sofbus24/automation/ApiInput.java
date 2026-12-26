package bg.znestorov.sofbus24.automation;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import bg.znestorov.sofbus24.entity.VehicleTypeEnum;
import bg.znestorov.sofbus24.main.R;
import bg.znestorov.sofbus24.utils.Utils;

/**
 * Validate and normalize everything that is received from outside. For all methods null
 * means that the parameter is not set.
 */
class ApiInput {

    static final String TYPE_BUS = "bus";
    static final String TYPE_TRAM = "tram";
    static final String TYPE_TROLLEY = "trolley";
    static final String TYPE_METRO = "metro";
    private static final List<String> TYPES = Arrays.asList(
            TYPE_BUS, TYPE_TRAM, TYPE_TROLLEY, TYPE_METRO);

    private ApiInput() {
    }

    /**
     * Get the number of the stop in the format used in the whole application, so "12" and
     * "0012" are the same stop
     */
    static String getStop(String stop) throws ApiException {
        if (stop == null) {
            return null;
        }

        String number = stop.trim();
        if (!number.matches("0*[0-9]{1,6}")) {
            throw new ApiException(ApiStatus.BAD_REQUEST, R.string.automation_bad_stop, stop);
        }

        return Utils.formatNumberOfDigits(Utils.removeLeadingZeroes(number), 4);
    }

    /**
     * Get the number of the line in a format that can be compared
     */
    static String getLine(String line) throws ApiException {
        if (line == null) {
            return null;
        }

        String number = Utils.normalizeLineNumber(line);
        if (!number.matches("[\\p{L}0-9-]{1,10}")) {
            throw new ApiException(ApiStatus.BAD_REQUEST, R.string.automation_bad_line, line);
        }

        return number;
    }

    static String getType(String type) throws ApiException {
        if (type == null) {
            return null;
        }

        String vehicleType = type.trim().toLowerCase(Locale.ENGLISH);
        if (!TYPES.contains(vehicleType)) {
            throw new ApiException(ApiStatus.BAD_REQUEST, R.string.automation_bad_type, type);
        }

        return vehicleType;
    }

    /**
     * Get the maximum number of rows
     */
    static int getLimit(String limit, int defaultLimit) throws ApiException {
        if (limit == null) {
            return defaultLimit;
        }

        try {
            int rows = Integer.parseInt(limit.trim());
            if (rows > 0) {
                return rows;
            }
        } catch (NumberFormatException e) {
            // It is processed below
        }

        throw new ApiException(ApiStatus.BAD_REQUEST, R.string.automation_bad_limit, limit);
    }

    static String getQuery(String query) throws ApiException {
        if (query == null || query.trim().isEmpty()) {
            throw new ApiException(ApiStatus.BAD_REQUEST, R.string.automation_bad_query);
        }

        return query.trim();
    }

    /**
     * Check if a line is the searched one
     *
     * @param line       the searched line (already normalized) or null for all lines
     * @param type       the searched type or null for all types
     * @param lineNumber the number of the line, returned from SKGT
     * @param lineType   the type of the line, returned from SKGT
     */
    static boolean isSameLine(String line, String type, String lineNumber, VehicleTypeEnum lineType) {

        String vehicleType = getVehicleType(lineType);
        if (type != null && !type.equals(vehicleType)) {
            return false;
        }

        if (line == null) {
            return true;
        }

        String number = Utils.normalizeLineNumber(lineNumber);

        // The metro lines are M1, M2 and so on, but "line 1" is enough if we know the type
        return number.equals(line) || (TYPE_METRO.equals(type) && number.equals("M" + line));
    }

    static String getVehicleType(VehicleTypeEnum type) {
        switch (type) {
            case BUS:
                return TYPE_BUS;
            case TRAM:
                return TYPE_TRAM;
            case TROLLEY:
                return TYPE_TROLLEY;
            default:
                return TYPE_METRO;
        }
    }

}
