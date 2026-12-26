package bg.znestorov.sofbus24.automation;

/**
 * Public constants for the Sofbus 24 read-only automation ContentProvider.
 */
public final class Sofbus24ApiContract {

    public static final String AUTHORITY_SUFFIX = ".api";
    public static final String DEFAULT_AUTHORITY = "bg.znestorov.sofbus24.main.api";

    public static final String PATH_V1 = "v1";
    public static final String PATH_ARRIVALS = "arrivals";
    public static final String PATH_SAVED = "saved";
    public static final String PATH_STOPS = "stops";

    public static final String PARAM_STOP = "stop";
    public static final String PARAM_LINE = "line";
    public static final String PARAM_TYPE = "type";
    public static final String PARAM_LIMIT = "limit";
    public static final String PARAM_QUERY = "query";

    // Arrivals columns
    public static final String COL_STOP = "stop";
    public static final String COL_STOP_NAME = "stop_name";
    public static final String COL_LINE = "line";
    public static final String COL_TYPE = "type";
    public static final String COL_DIRECTION = "direction";
    public static final String COL_MINUTES = "minutes";
    public static final String COL_TIME = "time";
    public static final String COL_EPOCH_MS = "epoch_ms";
    public static final String COL_TEXT = "text";

    // Additional stops columns
    public static final String COL_LAT = "lat";
    public static final String COL_LON = "lon";

    public static final String[] ARRIVALS_COLUMNS = new String[]{
            COL_STOP,
            COL_STOP_NAME,
            COL_LINE,
            COL_TYPE,
            COL_DIRECTION,
            COL_MINUTES,
            COL_TIME,
            COL_EPOCH_MS,
            COL_TEXT
    };

    public static final String[] STOPS_COLUMNS = new String[]{
            COL_STOP,
            COL_STOP_NAME,
            COL_TYPE,
            COL_LAT,
            COL_LON
    };

    // Cursor extras keys
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_MESSAGE = "message";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_COUNT = "count";
    public static final String EXTRA_FAILED_STOPS = "failed_stops";

    // Optional ContentProvider.call() method for inspecting status/message via Bundle
    public static final String METHOD_QUERY = "query";

    public static final String MIME_ARRIVALS_DIR =
            "vnd.android.cursor.dir/vnd.bg.znestorov.sofbus24.arrivals";
    public static final String MIME_STOPS_DIR =
            "vnd.android.cursor.dir/vnd.bg.znestorov.sofbus24.stops";

    private Sofbus24ApiContract() {
    }
}
