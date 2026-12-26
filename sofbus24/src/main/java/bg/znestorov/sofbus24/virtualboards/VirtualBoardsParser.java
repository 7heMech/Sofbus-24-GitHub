package bg.znestorov.sofbus24.virtualboards;

import static bg.znestorov.sofbus24.utils.Constants.VB_STATION_DETAILS_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_EXT_ID_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_NAME_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_ROUTE_LAST_STOP_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_ROUTE_LAST_STOP_NAME_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_ROUTE_NAME_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_TIME_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_TYPE_API;
import static bg.znestorov.sofbus24.utils.Utils.getAsJsonString;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

/**
 * Parse the response of the SKGT virtual boards. It doesn't depend on the UI, so
 * it is used both from the application screens and from the automation API.
 */
public class VirtualBoardsParser {

    private VirtualBoardsParser() {
    }

    /**
     * Parse the lines and their next vehicles
     *
     * @param json the response from the SKGT site
     * @return the lines in the order they are returned (empty if there is nothing expected)
     * @throws JsonParseException if this is not a virtual boards response (an HTML page, a
     *                            response of another service and so on)
     */
    public static List<VirtualBoardsLine> parse(String json) {
        List<VirtualBoardsLine> lines = new ArrayList<>();
        try {
            JsonElement root = JsonParser.parseString(json);

            // An empty result may be serialized as an empty array
            if (root.isJsonArray() && root.getAsJsonArray().size() == 0) {
                return lines;
            }

            JsonObject stationVehicles = root.getAsJsonObject();
            for (String vehicleExtId : stationVehicles.keySet()) {
                lines.add(parseLine(stationVehicles.getAsJsonObject(vehicleExtId)));
            }
        } catch (JsonParseException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new JsonParseException("Not a virtual boards response", e);
        }

        return lines;
    }

    private static VirtualBoardsLine parseLine(JsonObject line) {

        VehicleTypeEnum type = VehicleTypeEnum.getVehicleType(
                getAsJsonString(line, VB_VEHICLE_TYPE_API),
                getAsJsonString(line, VB_VEHICLE_EXT_ID_API));

        VirtualBoardsLine parsedLine = new VirtualBoardsLine(
                line.get(VB_VEHICLE_NAME_API).getAsString(),
                // This case should never been reached as all vehicles' types are known
                type != null ? type : VehicleTypeEnum.BUS,
                getAsJsonString(line, VB_VEHICLE_ROUTE_NAME_API),
                getAsJsonString(line, VB_VEHICLE_ROUTE_LAST_STOP_API),
                getAsJsonString(line, VB_VEHICLE_ROUTE_LAST_STOP_NAME_API));

        for (JsonElement vehicle : line.getAsJsonArray(VB_STATION_DETAILS_API)) {
            JsonObject details = vehicle.getAsJsonObject();
            String minutes = getAsJsonString(details, VB_VEHICLE_TIME_API);

            // Skip the vehicles without a time and those that are already gone
            if (!minutes.isEmpty() && Integer.parseInt(minutes) >= 0) {
                parsedLine.getVehicles().add(
                        new VirtualBoardsLine.Vehicle(Integer.parseInt(minutes), details));
            }
        }

        return parsedLine;
    }

}
