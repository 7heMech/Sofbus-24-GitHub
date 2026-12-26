package bg.znestorov.sofbus24.automation;

import androidx.annotation.StringRes;

import java.util.List;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleTypeEnum;
import bg.znestorov.sofbus24.virtualboards.VirtualBoardsLine;

/**
 * Everything that {@link AutomationApi} needs from the application (databases, settings and
 * texts in the application language)
 */
interface AutomationSource {

    /**
     * Prepare the databases. The application may have never been opened.
     */
    void prepare();

    /**
     * Check if the user has allowed the access to the saved stops
     */
    boolean areSavedStopsAllowed();

    /**
     * Get the saved stops in the order chosen by the user
     */
    List<StationEntity> getSavedStops();

    /**
     * Get a stop by its number or null if there is no such stop
     */
    StationEntity getStop(String number);

    List<StationEntity> findStops(String query);

    /**
     * Get the type of the vehicles passing through a stop
     */
    VehicleTypeEnum getVehicleTypes(StationEntity station);

    String getDirection(VirtualBoardsLine line);

    String getArrivalText(VirtualBoardsLine line, String direction, String stopName, int minutes);

    String getText(@StringRes int textId, Object... args);

}
