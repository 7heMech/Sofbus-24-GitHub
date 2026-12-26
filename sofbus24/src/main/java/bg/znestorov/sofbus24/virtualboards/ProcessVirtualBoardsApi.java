package bg.znestorov.sofbus24.virtualboards;

import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_AIR_CONDITIONING_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_BICYCLE_MOUNT_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_DOUBLEDECKER_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_WHEELCHAIR_API;
import static bg.znestorov.sofbus24.utils.Constants.VB_VEHICLE_WIFI_API;
import static bg.znestorov.sofbus24.utils.Utils.getAsJsonBoolean;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.text.format.DateFormat;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import bg.znestorov.sofbus24.databases.StationsDataSource;
import bg.znestorov.sofbus24.databases.VehiclesDataSource;
import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleEntity;
import bg.znestorov.sofbus24.entity.VehicleTypeEnum;
import bg.znestorov.sofbus24.entity.VirtualBoardsStationEntity;
import bg.znestorov.sofbus24.utils.LanguageChange;
import bg.znestorov.sofbus24.utils.TranslatorCyrillicToLatin;
import bg.znestorov.sofbus24.utils.Utils;

/**
 * Process the html result, retrieved from the SKGT site in an appropriate
 * object according to the activity called it
 *
 * @author Zdravko Nestorov
 * @version 1.0
 */
@SuppressLint("DefaultLocale")
public class ProcessVirtualBoardsApi {

    private Activity context;
    private StationEntity station;
    private VehicleEntity vehicle;
    private VehiclesDataSource vehicleDatasource;
    private String jsonResult;
    private final Date currentDate;

    ProcessVirtualBoardsApi(Activity context, StationEntity station, VehicleEntity vehicle, String jsonResult) {
        this.context = context;
        this.station = station;
        this.vehicle = vehicle;
        this.vehicleDatasource = new VehiclesDataSource(context);
        this.jsonResult = jsonResult;
        this.currentDate = new Date();
    }

    StationEntity getStationVehiclesFromJson() {

        // Init the list of vehicles for this station
        ArrayList<VehicleEntity> stationVehicles = getStationVehicles(
                VirtualBoardsParser.parse(jsonResult));
        Collections.sort(stationVehicles);

        // Form the VirtualBoardsStationEntity using all data from the SKGT site
        return new VirtualBoardsStationEntity(station, currentDate, currentDate, stationVehicles);
    }

    /**
     * Create a list with all Vehicles that passes through this Station
     *
     * @param stationLines the lines passing through this station
     * @return a list of the passing vehicles through this station
     */
    private ArrayList<VehicleEntity> getStationVehicles(List<VirtualBoardsLine> stationLines) {

        ArrayList<VehicleEntity> stationVehicles = new ArrayList<>();

        for (VirtualBoardsLine stationLine : stationLines) {
            // Get the vehicle from the DB/SKGT
            VehicleEntity vehicle = getVehicle(stationLine);

            // Check if we want to retrieve the information in real time for all vehicles or just
            // for a selected one (the previous section "Schedule" now will be used to retrieve
            // information about the times of arrival for a selected vehicle)
            // NOT NEEDED as it gives misleading information
            // if (this.vehicle == null || this.vehicle.getNumber().equals(vehicle.getNumber())) {
            // Add the vehicle details
            setVehicleInfo(vehicle, stationLine);
            stationVehicles.add(vehicle);
            // }
        }

        return stationVehicles;
    }

    /**
     * Get a {@link VehicleEntity} object from the database (if exists) using the JSON result
     * from SKGT site. If the object is not available, create a temporary one with the data
     * retrieved from the SKGT request
     *
     * @param stationLine the line passing through this station
     * @return a {@link VehicleEntity} object from the DB/SKGT for the current request
     */
    private VehicleEntity getVehicle(VirtualBoardsLine stationLine) {

        String name = stationLine.getNumber();
        VehicleTypeEnum type = stationLine.getType();
        String direction = getDirection(context, stationLine, "⮕ ",
                stationLine.getRouteName());

        // Retrieve the vehicle object from the DB
        List<VehicleEntity> vehicles = getDbVehicles(name, type);

        // In case the vehicle is not in the database (get the first returned vehicle),
        // create a temporary one
        VehicleEntity vehicle;
        if (vehicles != null && !vehicles.isEmpty()) {
            vehicle = vehicles.get(0);
        } else {
            vehicle = new VehicleEntity(name, type, direction);
        }

        vehicle.setDirection(direction);
        return vehicle;
    }

    /**
     * Get the direction of a line in the application language - the name of its last
     * station or the default direction (if the station is not in the database)
     *
     * @param context           the current context
     * @param stationLine       the line passing through the station
     * @param lastStationPrefix the prefix of the last station name
     * @param defaultDirection  the direction, if the last station is not in the database
     * @return the direction of the line
     */
    public static String getDirection(Context context, VirtualBoardsLine stationLine,
                                      String lastStationPrefix, String defaultDirection) {

        StationsDataSource stationsDataSource = new StationsDataSource(context);
        stationsDataSource.open();
        StationEntity dbStation = stationsDataSource.getStationViaExtId(stationLine.getLastStopExtId());
        stationsDataSource.close();

        String direction = dbStation != null
                ? lastStationPrefix + dbStation.getName()
                : defaultDirection;
        if (!"bg".equals(LanguageChange.getUserLocale(context))) {
            direction = TranslatorCyrillicToLatin.translate(context, direction);
        }

        return direction;
    }

    /**
     * Get the current vehicle from the database.
     *
     * @param name station number
     * @param type station {@link VehicleTypeEnum}
     * @return current vehicle from the database
     */
    private List<VehicleEntity> getDbVehicles(String name, VehicleTypeEnum type) {
        // Open the vehicles database
        vehicleDatasource.open();

        // Try to retrieve the current vehicle, based on the API data
        List<VehicleEntity> vehicles = vehicleDatasource.getVehiclesViaSearch(type, name);

        // Close the vehicles database
        vehicleDatasource.close();
        return vehicles;
    }

    /**
     * Set the passed {@link VehicleEntity} all the information from the current station -
     * when it will arrive, along with some additional one as hasWifi, hasWheelChair etc.
     *
     * @param vehicle     current {@link VehicleEntity} that pass through the station with
     *                    all information
     * @param stationLine the line passing through this station
     */
    private void setVehicleInfo(VehicleEntity vehicle, VirtualBoardsLine stationLine) {

        // Form the vehicle arrival parameters
        ArrayList<String> arrivalTimes = new ArrayList<>();
        ArrayList<Boolean> isWheelchairAccessible = new ArrayList<>();
        ArrayList<Boolean> hasAirConditioning = new ArrayList<>();
        ArrayList<Boolean> hasBicycleMount = new ArrayList<>();
        ArrayList<Boolean> isDoubledecker = new ArrayList<>();
        ArrayList<Boolean> hasWifi = new ArrayList<>();

        // Get the times of arrival
        for (VirtualBoardsLine.Vehicle lineVehicle : stationLine.getVehicles()) {

            JsonObject vehicleDetailsJsonObject = lineVehicle.getDetails();

            // Fill the vehicle information only if the arrival time is after the current hour
            String arrivalTime = formatArrivalTime(lineVehicle.getMinutes());
            if (!Utils.isEmpty(arrivalTime)) {
                arrivalTimes.add(arrivalTime);
                hasAirConditioning.add(getAsJsonBoolean(vehicleDetailsJsonObject, VB_VEHICLE_AIR_CONDITIONING_API));
                isWheelchairAccessible.add(getAsJsonBoolean(vehicleDetailsJsonObject, VB_VEHICLE_WHEELCHAIR_API));
                hasBicycleMount.add(getAsJsonBoolean(vehicleDetailsJsonObject, VB_VEHICLE_BICYCLE_MOUNT_API));
                isDoubledecker.add(getAsJsonBoolean(vehicleDetailsJsonObject, VB_VEHICLE_DOUBLEDECKER_API));
                hasWifi.add(getAsJsonBoolean(vehicleDetailsJsonObject, VB_VEHICLE_WIFI_API));
            }
        }

        // Add al fields to the Vehicle object
        vehicle.setArrivalTimes(arrivalTimes);
        vehicle.setIsWheelchairAccessible(isWheelchairAccessible);
        vehicle.setHasAirConditioning(hasAirConditioning);
        vehicle.setHasBicycleMount(hasBicycleMount);
        vehicle.setIsDoubledecker(isDoubledecker);
        vehicle.setHasWifi(hasWifi);
    }

    /**
     * Form the arrival time by checking each time of arrival if it is after the current
     * hour and removing the last part (seconds in the arrival time)
     *
     * @param arrivalTimeInterval the interval in minutes when the vehicle will arrive
     * @return the arrival time if it is after the current hour
     */
    private String formatArrivalTime(int arrivalTimeInterval) {
        String currentTime = DateFormat.format("kk:mm", currentDate).toString();

        Calendar calendar = Calendar.getInstance();
        calendar.setTime(currentDate);
        calendar.add(Calendar.MINUTE, arrivalTimeInterval);
        String arrivalTime = DateFormat.format("kk:mm", calendar.getTime()).toString();

        String differenceTime = Utils.getTimeDifference(context, arrivalTime, currentTime);
        if (!"".equals(differenceTime) && !"---".equals(differenceTime)) {
            return arrivalTime;
        }

        return null;
    }

}