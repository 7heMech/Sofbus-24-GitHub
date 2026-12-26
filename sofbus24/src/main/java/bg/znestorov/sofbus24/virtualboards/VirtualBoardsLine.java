package bg.znestorov.sofbus24.virtualboards;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

import bg.znestorov.sofbus24.entity.VehicleTypeEnum;

/**
 * A line passing through a station with its next vehicles, exactly as it is
 * returned from the SKGT site
 */
public class VirtualBoardsLine {

    private final String number;
    private final VehicleTypeEnum type;
    private final String routeName;
    private final String lastStopExtId;
    private final String lastStopName;
    private final List<Vehicle> vehicles = new ArrayList<>();

    VirtualBoardsLine(String number, VehicleTypeEnum type, String routeName,
                      String lastStopExtId, String lastStopName) {
        this.number = number;
        this.type = type;
        this.routeName = routeName;
        this.lastStopExtId = lastStopExtId;
        this.lastStopName = lastStopName;
    }

    public String getNumber() {
        return number;
    }

    public VehicleTypeEnum getType() {
        return type;
    }

    public String getRouteName() {
        return routeName;
    }

    public String getLastStopExtId() {
        return lastStopExtId;
    }

    public String getLastStopName() {
        return lastStopName;
    }

    public List<Vehicle> getVehicles() {
        return vehicles;
    }

    /**
     * A single vehicle that is expected at the station
     */
    public static class Vehicle {

        private final int minutes;
        private final JsonObject details;

        Vehicle(int minutes, JsonObject details) {
            this.minutes = minutes;
            this.details = details;
        }

        /**
         * Get the minutes left until the arrival (at the time of the request)
         */
        public int getMinutes() {
            return minutes;
        }

        /**
         * Get the original JSON object, containing the extras of the vehicle
         */
        JsonObject getDetails() {
            return details;
        }
    }

}
