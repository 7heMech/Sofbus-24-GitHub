package bg.znestorov.sofbus24.automation;

import static bg.znestorov.sofbus24.utils.Constants.VB_STATION_DETAILS_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_AIR_CONDITIONING_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_BICYCLE_MOUNT_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_DOUBLEDECKER_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_EXT_ID_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_NAME_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_ROUTE_LAST_STOP_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_ROUTE_NAME_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_TIME_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_TYPE_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_WHEELCHAIR_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_WIFI_API;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

/**
 * Pure Java parser for the sofiatraffic.bg virtual boards JSON response.
 * Shared by both the existing UI (ProcessVirtualBoardsApi) and the automation API.
 */
public final class VirtualBoardsParser {

    public static final String VB_VEHICLE_ST_NAME_API = "st_name";
    public static final String VB_VEHICLE_ST_NAME_EN_API = "st_name_en";

    private VirtualBoardsParser() {
    }

    /**
     * Resolves the display direction for a parsed line entry.
     */
    public interface DirectionResolver {
        String resolve(String lastStopExtId, String stName, String stNameEn, String routeName);
    }

    /**
     * Thrown when the virtual boards response is not valid JSON or has an unexpected root structure.
     */
    public static class ParseException extends Exception {
        public ParseException(String message) {
            super(message);
        }

        public ParseException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * A single upcoming vehicle arrival parsed from a line's "details" array.
     */
    public static final class ParsedArrival {
        private final int minutes;
        private final long epochMs;
        private final String timeHHmm;
        private final boolean hasAirConditioning;
        private final boolean isWheelchairAccessible;
        private final boolean hasBicycleMount;
        private final boolean isDoubledecker;
        private final boolean hasWifi;

        public ParsedArrival(int minutes, long epochMs, String timeHHmm,
                             boolean hasAirConditioning, boolean isWheelchairAccessible,
                             boolean hasBicycleMount, boolean isDoubledecker, boolean hasWifi) {
            this.minutes = minutes;
            this.epochMs = epochMs;
            this.timeHHmm = timeHHmm;
            this.hasAirConditioning = hasAirConditioning;
            this.isWheelchairAccessible = isWheelchairAccessible;
            this.hasBicycleMount = hasBicycleMount;
            this.isDoubledecker = isDoubledecker;
            this.hasWifi = hasWifi;
        }

        public int getMinutes() {
            return minutes;
        }

        public long getEpochMs() {
            return epochMs;
        }

        public String getTimeHHmm() {
            return timeHHmm;
        }

        public boolean hasAirConditioning() {
            return hasAirConditioning;
        }

        public boolean isWheelchairAccessible() {
            return isWheelchairAccessible;
        }

        public boolean hasBicycleMount() {
            return hasBicycleMount;
        }

        public boolean isDoubledecker() {
            return isDoubledecker;
        }

        public boolean hasWifi() {
            return hasWifi;
        }
    }

    /**
     * A parsed line/route entry at a stop along with its sorted upcoming arrivals.
     */
    public static final class ParsedLine {
        private final String line;
        private final VehicleTypeEnum vehicleType;
        private final String canonicalType;
        private final String direction;
        private final String lastStopExtId;
        private final String extId;
        private final List<ParsedArrival> arrivals;

        public ParsedLine(String line, VehicleTypeEnum vehicleType, String canonicalType,
                          String direction, String lastStopExtId, String extId,
                          List<ParsedArrival> arrivals) {
            this.line = line;
            this.vehicleType = vehicleType;
            this.canonicalType = canonicalType;
            this.direction = direction;
            this.lastStopExtId = lastStopExtId;
            this.extId = extId;
            this.arrivals = arrivals;
        }

        public String getLine() {
            return line;
        }

        public VehicleTypeEnum getVehicleType() {
            return vehicleType;
        }

        public String getCanonicalType() {
            return canonicalType;
        }

        public String getDirection() {
            return direction;
        }

        public String getLastStopExtId() {
            return lastStopExtId;
        }

        public String getExtId() {
            return extId;
        }

        public List<ParsedArrival> getArrivals() {
            return arrivals;
        }
    }

    /**
     * Parse the raw JSON response from sofiatraffic.bg getVirtualTable.
     *
     * @param jsonResult        raw JSON response body
     * @param nowEpochMs        reference timestamp in epoch milliseconds
     * @param timeZone          timezone used to format HH:mm arrival times
     * @param directionResolver optional direction resolver (may be null)
     * @return list of parsed lines and their upcoming arrivals
     * @throws ParseException if jsonResult is blank or malformed JSON
     */
    public static List<ParsedLine> parse(String jsonResult, long nowEpochMs,
                                         TimeZone timeZone, DirectionResolver directionResolver)
            throws ParseException {
        if (jsonResult == null || jsonResult.trim().isEmpty()) {
            throw new ParseException("Empty virtual boards response");
        }

        JsonElement rootElement;
        try {
            rootElement = JsonParser.parseString(jsonResult);
        } catch (Exception e) {
            throw new ParseException("Malformed virtual boards JSON", e);
        }

        if (rootElement == null || rootElement.isJsonNull()) {
            return Collections.emptyList();
        }

        // Laravel/PHP endpoints sometimes serialize an empty map as []
        if (rootElement.isJsonArray()) {
            if (rootElement.getAsJsonArray().size() == 0) {
                return Collections.emptyList();
            }
            throw new ParseException("Unexpected non-empty JSON array in virtual boards response");
        }

        if (!rootElement.isJsonObject()) {
            throw new ParseException("Unexpected JSON root type in virtual boards response");
        }

        TimeZone tz = timeZone != null ? timeZone : TimeZone.getDefault();
        SimpleDateFormat hhmmFormat = new SimpleDateFormat("HH:mm", Locale.US);
        hhmmFormat.setTimeZone(tz);

        JsonObject rootObject = rootElement.getAsJsonObject();
        List<ParsedLine> lines = new ArrayList<>();

        for (Map.Entry<String, JsonElement> entry : rootObject.entrySet()) {
            JsonElement value = entry.getValue();
            if (value == null || !value.isJsonObject()) {
                continue;
            }
            JsonObject vehicleObj = value.getAsJsonObject();

            String lineName = getString(vehicleObj, VB_VEHICLE_NAME_API).trim();
            if (lineName.isEmpty()) {
                continue;
            }

            String typeRaw = getString(vehicleObj, VB_VEHICLE_TYPE_API);
            String extId = getString(vehicleObj, VB_VEHICLE_EXT_ID_API);
            VehicleTypeEnum vehicleType = resolveVehicleType(typeRaw, extId);
            String canonicalType = AutomationNormalizer.canonicalVehicleType(vehicleType);

            String lastStopExtId = getString(vehicleObj, VB_VEHICLE_ROUTE_LAST_STOP_API);
            String stName = getString(vehicleObj, VB_VEHICLE_ST_NAME_API);
            String stNameEn = getString(vehicleObj, VB_VEHICLE_ST_NAME_EN_API);
            String routeName = getString(vehicleObj, VB_VEHICLE_ROUTE_NAME_API);

            String direction;
            if (directionResolver != null) {
                direction = directionResolver.resolve(lastStopExtId, stName, stNameEn, routeName);
            } else {
                direction = !stName.isEmpty() ? stName : routeName;
            }
            if (direction == null) {
                direction = "";
            }

            List<ParsedArrival> arrivals = parseDetails(vehicleObj, nowEpochMs, hhmmFormat);
            lines.add(new ParsedLine(lineName, vehicleType, canonicalType, direction,
                    lastStopExtId, extId, arrivals));
        }

        return lines;
    }

    private static List<ParsedArrival> parseDetails(JsonObject vehicleObj, long nowEpochMs,
                                                    SimpleDateFormat hhmmFormat) {
        JsonElement detailsEl = vehicleObj.get(VB_STATION_DETAILS_API);
        if (detailsEl == null || !detailsEl.isJsonArray()) {
            return Collections.emptyList();
        }

        JsonArray detailsArray = detailsEl.getAsJsonArray();
        List<ParsedArrival> arrivals = new ArrayList<>(detailsArray.size());
        for (JsonElement detailEl : detailsArray) {
            if (detailEl == null || !detailEl.isJsonObject()) {
                continue;
            }
            JsonObject detailObj = detailEl.getAsJsonObject();
            Integer minutes = getMinutes(detailObj, VB_VEHICLE_TIME_API);
            if (minutes == null || minutes < 0) {
                continue;
            }
            long epochMs = nowEpochMs + (minutes * 60_000L);
            String timeHHmm = hhmmFormat.format(new Date(epochMs));
            arrivals.add(new ParsedArrival(
                    minutes,
                    epochMs,
                    timeHHmm,
                    getBoolean(detailObj, VB_VEHICLE_AIR_CONDITIONING_API),
                    getBoolean(detailObj, VB_VEHICLE_WHEELCHAIR_API),
                    getBoolean(detailObj, VB_VEHICLE_BICYCLE_MOUNT_API),
                    getBoolean(detailObj, VB_VEHICLE_DOUBLEDECKER_API),
                    getBoolean(detailObj, VB_VEHICLE_WIFI_API)));
        }

        Collections.sort(arrivals, new Comparator<ParsedArrival>() {
            @Override
            public int compare(ParsedArrival a, ParsedArrival b) {
                return Integer.compare(a.getMinutes(), b.getMinutes());
            }
        });
        return arrivals;
    }

    private static VehicleTypeEnum resolveVehicleType(String typeRaw, String extId) {
        try {
            VehicleTypeEnum resolved = VehicleTypeEnum.getVehicleType(typeRaw, extId);
            return resolved != null ? resolved : VehicleTypeEnum.BUS;
        } catch (Exception e) {
            return VehicleTypeEnum.BUS;
        }
    }

    private static String getString(JsonObject obj, String key) {
        if (obj == null || key == null) {
            return "";
        }
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return "";
        }
        try {
            return el.getAsString();
        } catch (Exception e) {
            return "";
        }
    }

    private static Integer getMinutes(JsonObject obj, String key) {
        String raw = getString(obj, key).trim();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            try {
                double d = Double.parseDouble(raw);
                return (int) Math.round(d);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
    }

    private static boolean getBoolean(JsonObject obj, String key) {
        if (obj == null || key == null) {
            return false;
        }
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return false;
        }
        try {
            return el.getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }
}
