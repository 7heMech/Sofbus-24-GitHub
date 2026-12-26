package bg.znestorov.sofbus24.automation;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import java.util.Arrays;

import bg.znestorov.sofbus24.main.R;

/**
 * Read only access for other applications. The authority is the application id, followed by
 * ".api". See docs/automation-api.md for the queries and the results.
 */
public class AutomationProvider extends ContentProvider {

    private static final String PATH_ARRIVALS = "/v1/arrivals";
    private static final String PATH_SAVED = "/v1/saved";
    private static final String PATH_STOPS = "/v1/stops";

    private static final String PARAM_STOP = "stop";
    private static final String PARAM_LINE = "line";
    private static final String PARAM_TYPE = "type";
    private static final String PARAM_LIMIT = "limit";
    private static final String PARAM_QUERY = "query";

    private static final String EXTRA_STATUS = "status";
    private static final String EXTRA_MESSAGE = "message";
    private static final String EXTRA_COUNT = "count";

    /**
     * The "content" tool of adb doesn't print the extras of the cursor, so the status can be
     * retrieved via "content call" too
     */
    private static final String METHOD_STATUS = "status";

    private static final String[] ARRIVALS_COLUMNS = {"stop", "stop_name", "line", "type",
            "direction", "minutes", "time", "epoch_ms", "text"};
    private static final String[] STOPS_COLUMNS = {"stop", "stop_name", "type", "lat", "lon"};

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(@NonNull Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {

        // The selection and the sort order are ignored
        AutomationApi api = new AutomationApi(getContext());
        String path = getPath(uri);
        String[] allColumns = PATH_ARRIVALS.equals(path) ? ARRIVALS_COLUMNS : STOPS_COLUMNS;

        if (projection == null || projection.length == 0) {
            projection = allColumns;
        }
        for (String column : projection) {
            if (!Arrays.asList(allColumns).contains(column)) {
                return createCursor(api.getBadRequest(R.string.automation_bad_param, column,
                        join(allColumns)), allColumns);
            }
        }

        if (PATH_ARRIVALS.equals(path)) {
            ApiResult<Arrival> result = checkParams(api, uri,
                    PARAM_STOP, PARAM_LINE, PARAM_TYPE, PARAM_LIMIT);
            if (result == null) {
                result = api.getArrivals(uri.getQueryParameter(PARAM_STOP),
                        uri.getQueryParameter(PARAM_LINE),
                        uri.getQueryParameter(PARAM_TYPE),
                        uri.getQueryParameter(PARAM_LIMIT));
            }
            return createArrivalsCursor(result, projection);
        }

        ApiResult<Stop> result;
        if (PATH_SAVED.equals(path)) {
            result = checkParams(api, uri, PARAM_TYPE, PARAM_LIMIT);
            if (result == null) {
                result = api.getSavedStops(uri.getQueryParameter(PARAM_TYPE),
                        uri.getQueryParameter(PARAM_LIMIT));
            }
        } else if (PATH_STOPS.equals(path)) {
            result = checkParams(api, uri, PARAM_QUERY, PARAM_TYPE, PARAM_LIMIT);
            if (result == null) {
                result = api.findStops(uri.getQueryParameter(PARAM_QUERY),
                        uri.getQueryParameter(PARAM_TYPE),
                        uri.getQueryParameter(PARAM_LIMIT));
            }
        } else {
            result = api.getBadRequest(R.string.automation_bad_path, path);
        }
        return createStopsCursor(result, projection);
    }

    /**
     * Get the path without the trailing slash
     */
    private static String getPath(Uri uri) {
        StringBuilder path = new StringBuilder();
        for (String segment : uri.getPathSegments()) {
            path.append("/").append(segment);
        }

        return path.toString();
    }

    /**
     * Check for unknown parameters. Ignoring a misspelled one would return a wrong answer
     * instead of an error.
     *
     * @return the error or null if everything is fine
     */
    private static <T> ApiResult<T> checkParams(AutomationApi api, Uri uri, String... allowedParams) {
        for (String param : uri.getQueryParameterNames()) {
            if (!Arrays.asList(allowedParams).contains(param)) {
                return api.getBadRequest(R.string.automation_bad_param, param,
                        join(allowedParams));
            }
        }

        return null;
    }

    private static Cursor createArrivalsCursor(ApiResult<Arrival> result, String[] projection) {
        MatrixCursor cursor = createCursor(result, projection);
        for (Arrival arrival : result.getRows()) {
            // The columns that are not in the projection are skipped by the cursor
            cursor.newRow()
                    .add("stop", arrival.getStop())
                    .add("stop_name", arrival.getStopName())
                    .add("line", arrival.getLine())
                    .add("type", arrival.getType())
                    .add("direction", arrival.getDirection())
                    .add("minutes", arrival.getMinutes())
                    .add("time", arrival.getTime())
                    .add("epoch_ms", arrival.getEpochMs())
                    .add("text", arrival.getText());
        }

        return cursor;
    }

    private static Cursor createStopsCursor(ApiResult<Stop> result, String[] projection) {
        MatrixCursor cursor = createCursor(result, projection);
        for (Stop stop : result.getRows()) {
            cursor.newRow()
                    .add("stop", stop.getNumber())
                    .add("stop_name", stop.getName())
                    .add("type", stop.getType())
                    .add("lat", stop.getLat())
                    .add("lon", stop.getLon());
        }

        return cursor;
    }

    private static MatrixCursor createCursor(ApiResult<?> result, String[] projection) {
        Bundle extras = new Bundle();
        extras.putString(EXTRA_STATUS, result.getStatus().getCode());
        extras.putString(EXTRA_MESSAGE, result.getMessage());

        MatrixCursor cursor = new MatrixCursor(projection);
        cursor.setExtras(extras);
        return cursor;
    }

    private static String join(String[] names) {
        return TextUtils.join(", ", names);
    }

    @Override
    public Bundle call(@NonNull String method, String arg, Bundle extras) {
        if (!METHOD_STATUS.equals(method) || arg == null) {
            return super.call(method, arg, extras);
        }

        Uri uri = Uri.parse("content://" + getContext().getPackageName() + ".api" + arg);
        try (Cursor cursor = query(uri, null, null, null, null)) {
            Bundle result = new Bundle(cursor.getExtras());
            result.putInt(EXTRA_COUNT, cursor.getCount());
            return result;
        }
    }

    @Override
    public String getType(@NonNull Uri uri) {
        return "vnd.android.cursor.dir/vnd.sofbus24."
                + (PATH_ARRIVALS.equals(getPath(uri)) ? "arrival" : "stop");
    }

    @Override
    public Uri insert(@NonNull Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("The API is read only");
    }

    @Override
    public int delete(@NonNull Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("The API is read only");
    }

    @Override
    public int update(@NonNull Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        throw new UnsupportedOperationException("The API is read only");
    }

}
