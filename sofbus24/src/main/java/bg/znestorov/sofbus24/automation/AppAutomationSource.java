package bg.znestorov.sofbus24.automation;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import bg.znestorov.sofbus24.databases.FavouritesDataSource;
import bg.znestorov.sofbus24.databases.Sofbus24DatabaseUtils;
import bg.znestorov.sofbus24.databases.StationsDataSource;
import bg.znestorov.sofbus24.databases.VehiclesDataSource;
import bg.znestorov.sofbus24.entity.SortTypeEnum;
import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleTypeEnum;
import bg.znestorov.sofbus24.main.R;
import bg.znestorov.sofbus24.utils.Constants;
import bg.znestorov.sofbus24.utils.LanguageChange;
import bg.znestorov.sofbus24.utils.Utils;
import bg.znestorov.sofbus24.virtualboards.ProcessVirtualBoardsApi;
import bg.znestorov.sofbus24.virtualboards.VirtualBoardsLine;

/**
 * The real implementation of {@link AutomationSource}. It works without an activity.
 */
class AppAutomationSource implements AutomationSource {

    private final Context context;
    private final Resources resources;

    AppAutomationSource(Context context) {
        this.context = context.getApplicationContext();

        // The language is chosen in the application and may differ from the system one
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.setLocale(new Locale(LanguageChange.getUserLocale(context)));
        this.resources = context.createConfigurationContext(configuration).getResources();
    }

    @Override
    public void prepare() {
        Sofbus24DatabaseUtils.createSofbus24DatabaseIfNeeded(context);
    }

    @Override
    public boolean areSavedStopsAllowed() {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(Constants.PREFERENCE_KEY_AUTOMATION_SAVED_STOPS,
                        Constants.PREFERENCE_DEFAULT_VALUE_AUTOMATION_SAVED_STOPS);
    }

    @Override
    public List<StationEntity> getSavedStops() {
        FavouritesDataSource favouritesDataSource = new FavouritesDataSource(context);
        favouritesDataSource.open();
        try {
            return favouritesDataSource.getAllStationsSorted(SortTypeEnum.CUSTOM);
        } finally {
            favouritesDataSource.close();
        }
    }

    @Override
    public StationEntity getStop(String number) {
        StationsDataSource stationsDataSource = new StationsDataSource(context);
        stationsDataSource.open();
        try {
            return stationsDataSource.getStation(Utils.removeLeadingZeroes(number));
        } finally {
            stationsDataSource.close();
        }
    }

    @Override
    public List<StationEntity> findStops(String query) {
        StationsDataSource stationsDataSource = new StationsDataSource(context);
        stationsDataSource.open();
        try {
            List<StationEntity> stations = new ArrayList<>(
                    stationsDataSource.getStationsViaSearch(query));

            // The stop with exactly the same number should be the first one
            String number = Utils.formatNumberOfDigits(query, 4);
            for (int i = 0; i < stations.size(); i++) {
                if (stations.get(i).getNumber().equals(number)) {
                    stations.add(0, stations.remove(i));
                }
            }

            return stations;
        } finally {
            stationsDataSource.close();
        }
    }

    @Override
    public VehicleTypeEnum getVehicleTypes(StationEntity station) {
        if (station.isMetroStationByType()) {
            return VehicleTypeEnum.METRO;
        }

        VehiclesDataSource vehiclesDataSource = new VehiclesDataSource(context);
        vehiclesDataSource.open();
        try {
            return vehiclesDataSource.getVehicleTypesViaStation(station);
        } finally {
            vehiclesDataSource.close();
        }
    }

    @Override
    public String getDirection(VirtualBoardsLine line) {
        return ProcessVirtualBoardsApi.getDirection(context, line, "",
                line.getLastStopName().isEmpty() ? line.getRouteName() : line.getLastStopName());
    }

    @Override
    public String getArrivalText(VirtualBoardsLine line, String direction, String stopName,
                                 int minutes) {

        String vehicle = resources.getString(getVehicleTextId(line.getType()), line.getNumber());
        if (minutes == 0) {
            return resources.getString(R.string.automation_arrival_now, vehicle, direction, stopName);
        }

        return resources.getQuantityString(R.plurals.automation_arrival, minutes,
                vehicle, direction, stopName, minutes);
    }

    private static int getVehicleTextId(VehicleTypeEnum type) {
        switch (type) {
            case BUS:
                return R.string.vb_time_bus;
            case TROLLEY:
                return R.string.vb_time_trolley;
            case TRAM:
                return R.string.vb_time_tram;
            default:
                return R.string.vb_time_metro;
        }
    }

    @Override
    public String getText(int textId, Object... args) {
        return resources.getString(textId, args);
    }

}
