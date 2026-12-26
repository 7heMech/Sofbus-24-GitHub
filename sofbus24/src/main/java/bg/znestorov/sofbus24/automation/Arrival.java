package bg.znestorov.sofbus24.automation;

/**
 * A single vehicle that is expected at a stop
 */
public class Arrival {

    private final String stop;
    private final String stopName;
    private final String line;
    private final String type;
    private final String direction;
    private final int minutes;
    private final String time;
    private final long epochMs;
    private final String text;

    Arrival(String stop, String stopName, String line, String type, String direction,
            int minutes, String time, long epochMs, String text) {
        this.stop = stop;
        this.stopName = stopName;
        this.line = line;
        this.type = type;
        this.direction = direction;
        this.minutes = minutes;
        this.time = time;
        this.epochMs = epochMs;
        this.text = text;
    }

    public String getStop() {
        return stop;
    }

    public String getStopName() {
        return stopName;
    }

    public String getLine() {
        return line;
    }

    /**
     * Get the type of the vehicle - bus, tram, trolley or metro
     */
    public String getType() {
        return type;
    }

    public String getDirection() {
        return direction;
    }

    public int getMinutes() {
        return minutes;
    }

    /**
     * Get the time of arrival in format HH:mm
     */
    public String getTime() {
        return time;
    }

    public long getEpochMs() {
        return epochMs;
    }

    /**
     * Get a sentence in the application language, which is ready to be spoken
     */
    public String getText() {
        return text;
    }

}
