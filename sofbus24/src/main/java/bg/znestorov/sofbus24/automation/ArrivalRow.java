package bg.znestorov.sofbus24.automation;

import java.util.Locale;

/**
 * A single vehicle arrival row returned by the automation API.
 * Natural ordering is soonest first (ascending minutes), with deterministic tie-breakers.
 */
public final class ArrivalRow implements Comparable<ArrivalRow> {

    private final String stop;
    private final String stopName;
    private final String line;
    private final String type;
    private final String direction;
    private final int minutes;
    private final String time;
    private final long epochMs;
    private final String text;

    public ArrivalRow(String stop, String stopName, String line, String type,
                      String direction, int minutes, String time, long epochMs, String text) {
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

    public String getType() {
        return type;
    }

    public String getDirection() {
        return direction;
    }

    public int getMinutes() {
        return minutes;
    }

    public String getTime() {
        return time;
    }

    public long getEpochMs() {
        return epochMs;
    }

    public String getText() {
        return text;
    }

    @Override
    public int compareTo(ArrivalRow other) {
        int cmp = Integer.compare(this.minutes, other.minutes);
        if (cmp != 0) {
            return cmp;
        }
        cmp = AutomationNormalizer.compareLines(this.line, other.line);
        if (cmp != 0) {
            return cmp;
        }
        cmp = safeCompare(this.stop, other.stop);
        if (cmp != 0) {
            return cmp;
        }
        cmp = safeCompare(this.type, other.type);
        if (cmp != 0) {
            return cmp;
        }
        return safeCompare(this.direction, other.direction);
    }

    private static int safeCompare(String a, String b) {
        String sa = a == null ? "" : a;
        String sb = b == null ? "" : b;
        return sa.toLowerCase(Locale.ROOT).compareTo(sb.toLowerCase(Locale.ROOT));
    }
}
