package bg.znestorov.sofbus24.automation;

import android.content.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import bg.znestorov.sofbus24.databases.VehiclesDataSource;
import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleEntity;
import bg.znestorov.sofbus24.utils.Utils;

/**
 * A stop that can be chosen for the arrivals widget. Everything is loaded from the databases of
 * the application, so it works without internet.
 */
class ArrivalsWidgetStop {

    private static final int STOPS_LIMIT = 100;

    final String number;
    final String name;
    final boolean isMetro;
    /**
     * The last stops of most of the lines. Many stops have the same name and this is what
     * distinguishes them. It is empty for the metro, because it goes in both directions.
     */
    final String direction;
    final List<VehicleEntity> lines = new ArrayList<>();

    private ArrivalsWidgetStop(StationEntity station, List<VehicleEntity> vehicles) {
        number = station.getFormattedNumber();
        name = station.getName();
        isMetro = station.isMetroStationByType();
        direction = isMetro ? "" : getDirection(vehicles);

        // The same line may have several routes
        for (VehicleEntity vehicle : vehicles) {
            if (findLine(vehicle.getNumber(), ApiInput.getVehicleType(vehicle.getType())) == null) {
                lines.add(vehicle);
            }
        }
    }

    /**
     * Get a line by its number and type (null for any type) or null if it doesn't pass
     */
    VehicleEntity findLine(String line, String type) {
        for (VehicleEntity vehicle : lines) {
            if (vehicle.getNumber().equals(line)
                    && (type == null || type.equals(ApiInput.getVehicleType(vehicle.getType())))) {
                return vehicle;
            }
        }

        return null;
    }

    /**
     * Find stops by name or number. The stops with the same name are one after another.
     *
     * @param query the searched text or an empty one for the favourite stops
     */
    static List<ArrivalsWidgetStop> find(Context context, String query) {
        try {
            AppAutomationSource source = new AppAutomationSource(context);
            source.prepare();
            List<StationEntity> stations = query.isEmpty()
                    ? source.getSavedStops() : source.findStops(query);
            stations = stations.subList(0, Math.min(STOPS_LIMIT, stations.size()));

            return create(context, query.isEmpty() ? stations : groupByName(stations));
        } catch (Exception | Error e) {
            // An Error is thrown if the database can't be copied (e.g. no space left)
            return Collections.emptyList();
        }
    }

    /**
     * Get a stop by its number or null if there is no such stop
     */
    static ArrivalsWidgetStop get(Context context, String number) {
        try {
            AppAutomationSource source = new AppAutomationSource(context);
            source.prepare();
            StationEntity station = source.getStop(number);

            return station == null ? null
                    : create(context, Collections.singletonList(station)).get(0);
        } catch (Exception | Error e) {
            return null;
        }
    }

    private static List<ArrivalsWidgetStop> create(Context context, List<StationEntity> stations) {
        Map<String, List<VehicleEntity>> vehicles;
        VehiclesDataSource vehiclesDataSource = new VehiclesDataSource(context);
        vehiclesDataSource.open();
        try {
            vehicles = vehiclesDataSource.getVehiclesViaStations(stations);
        } finally {
            vehiclesDataSource.close();
        }

        List<ArrivalsWidgetStop> stops = new ArrayList<>();
        for (StationEntity station : stations) {
            stops.add(new ArrivalsWidgetStop(station,
                    vehicles.get(Utils.removeLeadingZeroes(station.getNumber()))));
        }

        return stops;
    }

    private static List<StationEntity> groupByName(List<StationEntity> stations) {
        Map<String, List<StationEntity>> groups = new LinkedHashMap<>();
        for (StationEntity station : stations) {
            String key = station.getName().toUpperCase(Locale.ROOT);
            if (!groups.containsKey(key)) {
                groups.put(key, new ArrayList<StationEntity>());
            }
            groups.get(key).add(station);
        }

        List<StationEntity> result = new ArrayList<>();
        for (List<StationEntity> group : groups.values()) {
            result.addAll(group);
        }

        return result;
    }

    /**
     * Get the two most common last stops, separated by a comma
     */
    private String getDirection(List<VehicleEntity> vehicles) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (VehicleEntity vehicle : vehicles) {
            // The route is "first stop - last stop"
            String[] stops = vehicle.getDirection().split(" - ");
            String lastStop = stops[stops.length - 1].trim();
            for (String stop : counts.keySet()) {
                if (stop.equalsIgnoreCase(lastStop)) {
                    lastStop = stop;
                }
            }

            // The night lines are used only if there are no others
            int count = vehicle.getNumber().startsWith("N") ? 0 : 1;
            if (!lastStop.equalsIgnoreCase(name)) {
                counts.put(lastStop, count + (counts.containsKey(lastStop) ? counts.get(lastStop) : 0));
            }
        }

        String first = removeMostCommon(counts);
        String second = removeMostCommon(counts);
        return second.isEmpty() ? first : first + ", " + second;
    }

    private static String removeMostCommon(Map<String, Integer> counts) {
        String result = "";
        for (String stop : counts.keySet()) {
            if (result.isEmpty() || counts.get(stop) > counts.get(result)) {
                result = stop;
            }
        }
        counts.remove(result);

        return result;
    }

}
