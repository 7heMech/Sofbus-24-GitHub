package bg.znestorov.sofbus24.virtualboards;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.format.DateFormat;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

import bg.znestorov.sofbus24.automation.VirtualBoardsParser;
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
 * Process the JSON result retrieved from the SKGT site into a
 * {@link VirtualBoardsStationEntity} for the virtual boards UI.
 * Delegates JSON parsing to the shared {@link VirtualBoardsParser}.
 *
 * @author Zdravko Nestorov
 * @version 1.0
 */
@SuppressLint("DefaultLocale")
public class ProcessVirtualBoardsApi {

    private final Context context;
    private final StationEntity station;
    private final VehicleEntity vehicle;
    private final StationsDataSource stationsDataSource;
    private final VehiclesDataSource vehicleDatasource;
    private final String jsonResult;
    private final Date currentDate;
    private final String language;

    public ProcessVirtualBoardsApi(Context context, StationEntity station, VehicleEntity vehicle, String jsonResult) {
        this.context = context;
        this.station = station;
        this.vehicle = vehicle;
        this.stationsDataSource = new StationsDataSource(context);
        this.vehicleDatasource = new VehiclesDataSource(context);
        this.jsonResult = jsonResult;
        this.currentDate = new Date();
        this.language = LanguageChange.getUserLocale(context);
    }

    public StationEntity getStationVehiclesFromJson() {
        List<VirtualBoardsParser.ParsedLine> parsedLines;
        try {
            parsedLines = VirtualBoardsParser.parse(
                    jsonResult,
                    currentDate.getTime(),
                    TimeZone.getDefault(),
                    new VirtualBoardsParser.DirectionResolver() {
                        @Override
                        public String resolve(String lastStopExtId, String stName,
                                              String stNameEn, String routeName) {
                            return resolveUiDirection(lastStopExtId, routeName);
                        }
                    });
        } catch (VirtualBoardsParser.ParseException e) {
            return null;
        }

        ArrayList<VehicleEntity> stationVehicles = new ArrayList<>(parsedLines.size());
        for (VirtualBoardsParser.ParsedLine parsedLine : parsedLines) {
            VehicleEntity vehicleEntity = buildVehicleEntity(parsedLine);
            stationVehicles.add(vehicleEntity);
        }
        Collections.sort(stationVehicles);

        return new VirtualBoardsStationEntity(station, currentDate, currentDate, stationVehicles);
    }

    private String resolveUiDirection(String lastStopExtId, String routeName) {
        String direction = routeName;
        if (lastStopExtId != null && !lastStopExtId.isEmpty()) {
            stationsDataSource.open();
            try {
                StationEntity dbStation = stationsDataSource.getStationViaExtId(lastStopExtId);
                if (dbStation != null) {
                    direction = "⮕ " + dbStation.getName();
                }
            } finally {
                stationsDataSource.close();
            }
        }
        if (!"bg".equals(language) && direction != null) {
            direction = TranslatorCyrillicToLatin.translate(context, direction);
        }
        return direction != null ? direction : "";
    }

    private VehicleEntity buildVehicleEntity(VirtualBoardsParser.ParsedLine parsedLine) {
        String name = parsedLine.getLine();
        VehicleTypeEnum type = parsedLine.getVehicleType();
        String direction = parsedLine.getDirection();

        List<VehicleEntity> vehicles = getDbVehicles(name, type);
        VehicleEntity vehicleEntity;
        if (vehicles != null && !vehicles.isEmpty()) {
            vehicleEntity = vehicles.get(0);
        } else {
            vehicleEntity = new VehicleEntity(name, type, direction);
        }
        vehicleEntity.setDirection(direction);

        ArrayList<String> arrivalTimes = new ArrayList<>();
        ArrayList<Boolean> isWheelchairAccessible = new ArrayList<>();
        ArrayList<Boolean> hasAirConditioning = new ArrayList<>();
        ArrayList<Boolean> hasBicycleMount = new ArrayList<>();
        ArrayList<Boolean> isDoubledecker = new ArrayList<>();
        ArrayList<Boolean> hasWifi = new ArrayList<>();

        for (VirtualBoardsParser.ParsedArrival arrival : parsedLine.getArrivals()) {
            String arrivalTime = formatArrivalTime(arrival.getMinutes());
            if (!Utils.isEmpty(arrivalTime)) {
                arrivalTimes.add(arrivalTime);
                hasAirConditioning.add(arrival.hasAirConditioning());
                isWheelchairAccessible.add(arrival.isWheelchairAccessible());
                hasBicycleMount.add(arrival.hasBicycleMount());
                isDoubledecker.add(arrival.isDoubledecker());
                hasWifi.add(arrival.hasWifi());
            }
        }

        vehicleEntity.setArrivalTimes(arrivalTimes);
        vehicleEntity.setIsWheelchairAccessible(isWheelchairAccessible);
        vehicleEntity.setHasAirConditioning(hasAirConditioning);
        vehicleEntity.setHasBicycleMount(hasBicycleMount);
        vehicleEntity.setIsDoubledecker(isDoubledecker);
        vehicleEntity.setHasWifi(hasWifi);
        return vehicleEntity;
    }

    private List<VehicleEntity> getDbVehicles(String name, VehicleTypeEnum type) {
        vehicleDatasource.open();
        try {
            return vehicleDatasource.getVehiclesViaSearch(type, name);
        } finally {
            vehicleDatasource.close();
        }
    }

    private String formatArrivalTime(int minutes) {
        if (minutes < 0) {
            return null;
        }
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(currentDate);
        calendar.add(Calendar.MINUTE, minutes);
        return DateFormat.format("kk:mm", calendar.getTime()).toString();
    }
}
