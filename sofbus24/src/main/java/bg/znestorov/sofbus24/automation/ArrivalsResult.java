package bg.znestorov.sofbus24.automation;

import java.util.Collections;
import java.util.List;

/**
 * Result of an arrivals query across one explicit stop or all saved stops.
 */
public final class ArrivalsResult {

    private final String status;
    private final String message;
    private final String summaryText;
    private final List<ArrivalRow> arrivals;
    private final List<String> failedStops;

    public ArrivalsResult(String status, String message, String summaryText,
                          List<ArrivalRow> arrivals, List<String> failedStops) {
        this.status = status;
        this.message = message;
        this.summaryText = summaryText;
        this.arrivals = arrivals != null
                ? Collections.unmodifiableList(arrivals) : Collections.emptyList();
        this.failedStops = failedStops != null
                ? Collections.unmodifiableList(failedStops) : Collections.emptyList();
    }

    public String getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }

    public String getSummaryText() {
        return summaryText;
    }

    public List<ArrivalRow> getArrivals() {
        return arrivals;
    }

    public List<String> getFailedStops() {
        return failedStops;
    }

    public boolean isFailure() {
        return !AutomationStatus.OK.equals(status)
                && !AutomationStatus.NO_ARRIVALS.equals(status);
    }
}
