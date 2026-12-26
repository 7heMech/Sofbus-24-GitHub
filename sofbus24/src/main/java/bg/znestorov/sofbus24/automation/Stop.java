package bg.znestorov.sofbus24.automation;

/**
 * A stop of the public transport
 */
public class Stop {

    private final String number;
    private final String name;
    private final String type;
    private final Double lat;
    private final Double lon;

    Stop(String number, String name, String type, Double lat, Double lon) {
        this.number = number;
        this.name = name;
        this.type = type;
        this.lat = lat;
        this.lon = lon;
    }

    public String getNumber() {
        return number;
    }

    public String getName() {
        return name;
    }

    /**
     * Get the types of the vehicles passing through the stop, separated by a comma - bus,
     * tram, trolley or metro
     */
    public String getType() {
        return type;
    }

    /**
     * Get the latitude or null if it is unknown
     */
    public Double getLat() {
        return lat;
    }

    /**
     * Get the longitude or null if it is unknown
     */
    public Double getLon() {
        return lon;
    }

}
