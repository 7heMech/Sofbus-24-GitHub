package bg.znestorov.sofbus24.automation;

/**
 * Status codes returned by the Sofbus 24 public automation API.
 */
public final class AutomationStatus {

    public static final String OK = "ok";
    public static final String NO_ARRIVALS = "no_arrivals";
    public static final String STOP_NOT_FOUND = "stop_not_found";
    public static final String NO_SAVED_STOPS = "no_saved_stops";
    public static final String NETWORK_ERROR = "network_error";
    public static final String ACCESS_DISABLED = "access_disabled";
    public static final String BAD_REQUEST = "bad_request";

    private AutomationStatus() {
    }
}
