package bg.znestorov.sofbus24.automation;

import java.util.Collections;
import java.util.List;

/**
 * Result of a stop list or stop search query (/v1/saved or /v1/stops).
 */
public final class StopsResult {

    private final String status;
    private final String message;
    private final List<StopRow> stops;

    public StopsResult(String status, String message, List<StopRow> stops) {
        this.status = status;
        this.message = message;
        this.stops = stops != null
                ? Collections.unmodifiableList(stops) : Collections.emptyList();
    }

    public String getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }

    public List<StopRow> getStops() {
        return stops;
    }

    public boolean isFailure() {
        return !AutomationStatus.OK.equals(status);
    }
}
