package bg.znestorov.sofbus24.automation;

/**
 * A transit stop row returned by /v1/saved and /v1/stops.
 */
public final class StopRow {

    private final String stop;
    private final String stopName;
    private final String type;
    private final Double lat;
    private final Double lon;

    public StopRow(String stop, String stopName, String type, Double lat, Double lon) {
        this.stop = stop;
        this.stopName = stopName;
        this.type = type;
        this.lat = lat;
        this.lon = lon;
    }

    public String getStop() {
        return stop;
    }

    public String getStopName() {
        return stopName;
    }

    public String getType() {
        return type;
    }

    public Double getLat() {
        return lat;
    }

    public Double getLon() {
        return lon;
    }
}
