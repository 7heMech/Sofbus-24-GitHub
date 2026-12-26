package bg.znestorov.sofbus24.automation;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import bg.znestorov.sofbus24.utils.LanguageChange;

/**
 * Exported, read-only ContentProvider exposing live arrivals, saved stops, and stop lookup.
 *
 * Authority: {@code ${applicationId}.api} (e.g. {@code bg.znestorov.sofbus24.main.api}).
 */
public class Sofbus24ApiProvider extends ContentProvider {

    private static final int ROUTE_UNKNOWN = 0;
    private static final int ROUTE_ARRIVALS = 1;
    private static final int ROUTE_SAVED = 2;
    private static final int ROUTE_STOPS = 3;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
                        @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        Context context = getContext();
        if (context == null) {
            return emptyCursor(Sofbus24ApiContract.ARRIVALS_COLUMNS,
                    AutomationStatus.BAD_REQUEST, "Provider context is unavailable.", null);
        }

        try {
            Sofbus24AutomationEngine engine = Sofbus24AutomationEngine.create(context);
            int route = matchRoute(uri);

            switch (route) {
                case ROUTE_ARRIVALS: {
                    String stop = uri.getQueryParameter(Sofbus24ApiContract.PARAM_STOP);
                    String line = uri.getQueryParameter(Sofbus24ApiContract.PARAM_LINE);
                    String type = uri.getQueryParameter(Sofbus24ApiContract.PARAM_TYPE);
                    String limit = uri.getQueryParameter(Sofbus24ApiContract.PARAM_LIMIT);
                    ArrivalsResult result = engine.getArrivals(
                            stop, line, type, limit, Sofbus24AutomationEngine.DEFAULT_DEADLINE_MS);
                    return buildArrivalsCursor(result, projection);
                }
                case ROUTE_SAVED: {
                    String type = uri.getQueryParameter(Sofbus24ApiContract.PARAM_TYPE);
                    String limit = uri.getQueryParameter(Sofbus24ApiContract.PARAM_LIMIT);
                    StopsResult result = engine.getSavedStops(type, limit);
                    return buildStopsCursor(result, projection);
                }
                case ROUTE_STOPS: {
                    String query = uri.getQueryParameter(Sofbus24ApiContract.PARAM_QUERY);
                    String type = uri.getQueryParameter(Sofbus24ApiContract.PARAM_TYPE);
                    String limit = uri.getQueryParameter(Sofbus24ApiContract.PARAM_LIMIT);
                    StopsResult result = engine.findStops(query, type, limit);
                    return buildStopsCursor(result, projection);
                }
                default: {
                    String language = LanguageChange.getUserLocale(context);
                    String msg = AutomationTextFormatter.isBulgarian(language)
                            ? "Непознат адрес: " + uri.getPath()
                            + ". Поддържани адреси: /v1/arrivals, /v1/saved, /v1/stops."
                            : "Unknown endpoint: " + uri.getPath()
                            + ". Supported endpoints: /v1/arrivals, /v1/saved, /v1/stops.";
                    return emptyCursor(Sofbus24ApiContract.ARRIVALS_COLUMNS,
                            AutomationStatus.BAD_REQUEST, msg, null);
                }
            }
        } catch (Exception e) {
            String language = LanguageChange.getUserLocale(context);
            return emptyCursor(Sofbus24ApiContract.ARRIVALS_COLUMNS,
                    AutomationStatus.BAD_REQUEST,
                    AutomationTextFormatter.badRequestMessage(e.getMessage(), language),
                    null);
        }
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        Context context = getContext();
        Bundle out = new Bundle();
        if (context == null) {
            out.putString(Sofbus24ApiContract.EXTRA_STATUS, AutomationStatus.BAD_REQUEST);
            out.putString(Sofbus24ApiContract.EXTRA_MESSAGE, "Provider context is unavailable.");
            out.putInt(Sofbus24ApiContract.EXTRA_COUNT, 0);
            return out;
        }

        if (!Sofbus24ApiContract.METHOD_QUERY.equals(method)) {
            out.putString(Sofbus24ApiContract.EXTRA_STATUS, AutomationStatus.BAD_REQUEST);
            out.putString(Sofbus24ApiContract.EXTRA_MESSAGE, "Unknown method: " + method);
            out.putInt(Sofbus24ApiContract.EXTRA_COUNT, 0);
            return out;
        }

        try {
            Uri targetUri;
            if (arg == null || arg.trim().isEmpty()) {
                targetUri = Uri.parse("content://" + context.getPackageName()
                        + Sofbus24ApiContract.AUTHORITY_SUFFIX + "/v1/arrivals");
            } else if (arg.startsWith("content://")) {
                targetUri = Uri.parse(arg);
            } else {
                String path = arg.startsWith("/") ? arg : "/" + arg;
                targetUri = Uri.parse("content://" + context.getPackageName()
                        + Sofbus24ApiContract.AUTHORITY_SUFFIX + path);
            }

            try (Cursor cursor = query(targetUri, null, null, null, null)) {
                if (cursor != null) {
                    Bundle cursorExtras = cursor.getExtras();
                    if (cursorExtras != null) {
                        out.putAll(cursorExtras);
                    }
                    out.putInt(Sofbus24ApiContract.EXTRA_COUNT, cursor.getCount());
                } else {
                    out.putString(Sofbus24ApiContract.EXTRA_STATUS, AutomationStatus.BAD_REQUEST);
                    out.putInt(Sofbus24ApiContract.EXTRA_COUNT, 0);
                }
            }
        } catch (Exception e) {
            out.putString(Sofbus24ApiContract.EXTRA_STATUS, AutomationStatus.BAD_REQUEST);
            out.putString(Sofbus24ApiContract.EXTRA_MESSAGE, e.getMessage());
            out.putInt(Sofbus24ApiContract.EXTRA_COUNT, 0);
        }
        return out;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        switch (matchRoute(uri)) {
            case ROUTE_ARRIVALS:
                return Sofbus24ApiContract.MIME_ARRIVALS_DIR;
            case ROUTE_SAVED:
            case ROUTE_STOPS:
                return Sofbus24ApiContract.MIME_STOPS_DIR;
            default:
                return null;
        }
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        throw new UnsupportedOperationException("Sofbus 24 API ContentProvider is read-only");
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection,
                      @Nullable String[] selectionArgs) {
        throw new UnsupportedOperationException("Sofbus 24 API ContentProvider is read-only");
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values,
                      @Nullable String selection, @Nullable String[] selectionArgs) {
        throw new UnsupportedOperationException("Sofbus 24 API ContentProvider is read-only");
    }

    private static int matchRoute(Uri uri) {
        if (uri == null) {
            return ROUTE_UNKNOWN;
        }
        List<String> segments = uri.getPathSegments();
        if (segments == null || segments.size() != 2) {
            return ROUTE_UNKNOWN;
        }
        if (!Sofbus24ApiContract.PATH_V1.equals(segments.get(0))) {
            return ROUTE_UNKNOWN;
        }
        String endpoint = segments.get(1);
        if (Sofbus24ApiContract.PATH_ARRIVALS.equals(endpoint)) {
            return ROUTE_ARRIVALS;
        }
        if (Sofbus24ApiContract.PATH_SAVED.equals(endpoint)) {
            return ROUTE_SAVED;
        }
        if (Sofbus24ApiContract.PATH_STOPS.equals(endpoint)) {
            return ROUTE_STOPS;
        }
        return ROUTE_UNKNOWN;
    }

    private static Cursor buildArrivalsCursor(ArrivalsResult result, @Nullable String[] projection) {
        String[] columns = (projection != null && projection.length > 0)
                ? projection : Sofbus24ApiContract.ARRIVALS_COLUMNS;
        MatrixCursor cursor = new MatrixCursor(columns, result.getArrivals().size());

        for (ArrivalRow row : result.getArrivals()) {
            Object[] values = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                values[i] = extractArrivalColumn(row, columns[i]);
            }
            cursor.addRow(values);
        }

        Bundle extras = new Bundle();
        extras.putString(Sofbus24ApiContract.EXTRA_STATUS, result.getStatus());
        extras.putString(Sofbus24ApiContract.EXTRA_MESSAGE, result.getMessage());
        extras.putString(Sofbus24ApiContract.EXTRA_TEXT, result.getSummaryText());
        if (!result.getFailedStops().isEmpty()) {
            extras.putStringArray(Sofbus24ApiContract.EXTRA_FAILED_STOPS,
                    result.getFailedStops().toArray(new String[0]));
        }
        cursor.setExtras(extras);
        return cursor;
    }

    private static Cursor buildStopsCursor(StopsResult result, @Nullable String[] projection) {
        String[] columns = (projection != null && projection.length > 0)
                ? projection : Sofbus24ApiContract.STOPS_COLUMNS;
        MatrixCursor cursor = new MatrixCursor(columns, result.getStops().size());

        for (StopRow row : result.getStops()) {
            Object[] values = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                values[i] = extractStopColumn(row, columns[i]);
            }
            cursor.addRow(values);
        }

        Bundle extras = new Bundle();
        extras.putString(Sofbus24ApiContract.EXTRA_STATUS, result.getStatus());
        extras.putString(Sofbus24ApiContract.EXTRA_MESSAGE, result.getMessage());
        cursor.setExtras(extras);
        return cursor;
    }

    private static Object extractArrivalColumn(ArrivalRow row, String col) {
        if (col == null) {
            return null;
        }
        switch (col) {
            case Sofbus24ApiContract.COL_STOP:
                return row.getStop();
            case Sofbus24ApiContract.COL_STOP_NAME:
                return row.getStopName();
            case Sofbus24ApiContract.COL_LINE:
                return row.getLine();
            case Sofbus24ApiContract.COL_TYPE:
                return row.getType();
            case Sofbus24ApiContract.COL_DIRECTION:
                return row.getDirection();
            case Sofbus24ApiContract.COL_MINUTES:
                return row.getMinutes();
            case Sofbus24ApiContract.COL_TIME:
                return row.getTime();
            case Sofbus24ApiContract.COL_EPOCH_MS:
                return row.getEpochMs();
            case Sofbus24ApiContract.COL_TEXT:
                return row.getText();
            default:
                return null;
        }
    }

    private static Object extractStopColumn(StopRow row, String col) {
        if (col == null) {
            return null;
        }
        switch (col) {
            case Sofbus24ApiContract.COL_STOP:
                return row.getStop();
            case Sofbus24ApiContract.COL_STOP_NAME:
                return row.getStopName();
            case Sofbus24ApiContract.COL_TYPE:
                return row.getType();
            case Sofbus24ApiContract.COL_LAT:
                return row.getLat();
            case Sofbus24ApiContract.COL_LON:
                return row.getLon();
            default:
                return null;
        }
    }

    private static Cursor emptyCursor(String[] defaultColumns, String status, String message,
                                      @Nullable String summaryText) {
        MatrixCursor cursor = new MatrixCursor(defaultColumns, 0);
        Bundle extras = new Bundle();
        extras.putString(Sofbus24ApiContract.EXTRA_STATUS, status);
        extras.putString(Sofbus24ApiContract.EXTRA_MESSAGE, message);
        if (summaryText != null) {
            extras.putString(Sofbus24ApiContract.EXTRA_TEXT, summaryText);
        }
        cursor.setExtras(extras);
        return cursor;
    }
}
