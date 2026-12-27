package bg.znestorov.sofbus24.automation;

import android.content.Context;

import com.google.gson.Gson;

import java.util.List;

import bg.znestorov.sofbus24.entity.StationEntity;

/**
 * The last loaded arrivals of a widget. They are saved, so the widget can be drawn again
 * without loading them (when its size or the settings of the application are changed).
 */
class ArrivalsWidgetData {

    final String stop;
    final String line;
    final String stopName;
    final long updatedAt;
    /**
     * The reason why there are no arrivals or null if there are some
     */
    final String message;
    final List<Arrival> arrivals;

    private ArrivalsWidgetData(String stop, String line, String stopName, String message,
                               List<Arrival> arrivals) {
        this.stop = stop;
        this.line = line;
        this.stopName = stopName;
        this.updatedAt = System.currentTimeMillis();
        this.message = message;
        this.arrivals = arrivals;
    }

    static ArrivalsWidgetData load(Context context, String stop, String line, String type) {
        AutomationApi api = new AutomationApi(context);
        ApiResult<StationEntity> station = api.getStation(stop, line);
        ApiResult<Arrival> arrivals = api.getArrivals(stop, line, type, null);
        boolean isStationFound = station.getStatus() == ApiStatus.OK;

        return new ArrivalsWidgetData(
                isStationFound ? station.getRows().get(0).getNumber() : stop, line,
                isStationFound ? station.getRows().get(0).getName() : "",
                arrivals.getStatus() == ApiStatus.OK ? null : arrivals.getMessage(),
                arrivals.getRows());
    }

    static ArrivalsWidgetData fromJson(String json) {
        return new Gson().fromJson(json, ArrivalsWidgetData.class);
    }

    String toJson() {
        return new Gson().toJson(this);
    }

}
