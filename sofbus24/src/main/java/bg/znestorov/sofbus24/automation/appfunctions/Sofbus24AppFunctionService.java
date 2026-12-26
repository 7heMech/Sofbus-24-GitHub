package bg.znestorov.sofbus24.automation.appfunctions;

import android.app.appfunctions.AppFunctionException;
import android.app.appfunctions.AppFunctionService;
import android.app.appfunctions.ExecuteAppFunctionRequest;
import android.app.appfunctions.ExecuteAppFunctionResponse;
import android.app.appsearch.GenericDocument;
import android.content.Context;
import android.content.pm.SigningInfo;
import android.os.CancellationSignal;
import android.os.OutcomeReceiver;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import bg.znestorov.sofbus24.automation.ArrivalRow;
import bg.znestorov.sofbus24.automation.ArrivalsResult;
import bg.znestorov.sofbus24.automation.AutomationStatus;
import bg.znestorov.sofbus24.automation.Sofbus24ApiContract;
import bg.znestorov.sofbus24.automation.Sofbus24AutomationEngine;
import bg.znestorov.sofbus24.automation.StopRow;
import bg.znestorov.sofbus24.automation.StopsResult;

/**
 * Android 16+ (API 36) platform {@link AppFunctionService} exposing Sofbus 24 transit queries
 * to Gemini and other authorized system agents, backed by the shared {@link Sofbus24AutomationEngine}.
 */
@RequiresApi(36)
public class Sofbus24AppFunctionService extends AppFunctionService {

    public static final String SERVICE_ID_PREFIX =
            "bg.znestorov.sofbus24.automation.appfunctions.Sofbus24AppFunctionService#";
    public static final String FN_LIST_SAVED_STOPS = SERVICE_ID_PREFIX + "listSavedStops";
    public static final String FN_GET_ARRIVALS = SERVICE_ID_PREFIX + "getArrivals";
    public static final String FN_FIND_STOPS = SERVICE_ID_PREFIX + "findStops";

    private static final String NAMESPACE = "";
    private static final String SCHEMA_ARRIVALS_RESPONSE =
            "bg.znestorov.sofbus24.automation.appfunctions.ArrivalsResponse";
    private static final String SCHEMA_ARRIVAL_ITEM =
            "bg.znestorov.sofbus24.automation.appfunctions.ArrivalItem";
    private static final String SCHEMA_STOPS_RESPONSE =
            "bg.znestorov.sofbus24.automation.appfunctions.StopsResponse";
    private static final String SCHEMA_STOP_ITEM =
            "bg.znestorov.sofbus24.automation.appfunctions.StopItem";

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(
            2,
            new ThreadFactory() {
                private final AtomicInteger counter = new AtomicInteger(1);

                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "sofbus24-appfn-" + counter.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            });

    @Override
    public void onExecuteFunction(
            @NonNull final ExecuteAppFunctionRequest request,
            @NonNull String callingPackage,
            @NonNull SigningInfo callingPackageSigningInfo,
            @NonNull final CancellationSignal cancellationSignal,
            @NonNull final OutcomeReceiver<ExecuteAppFunctionResponse, AppFunctionException> callback) {

        final Context appContext = getApplicationContext();
        final Future<?> task = EXECUTOR.submit(new Runnable() {
            @Override
            public void run() {
                if (cancellationSignal.isCanceled()) {
                    callback.onError(new AppFunctionException(
                            AppFunctionException.ERROR_CANCELLED, "Request cancelled."));
                    return;
                }
                try {
                    String functionId = request.getFunctionIdentifier();
                    GenericDocument params = request.getParameters();
                    Sofbus24AutomationEngine engine = Sofbus24AutomationEngine.create(appContext);

                    if (FN_LIST_SAVED_STOPS.equals(functionId)) {
                        handleListSavedStops(engine, params, callback);
                    } else if (FN_GET_ARRIVALS.equals(functionId)) {
                        handleGetArrivals(engine, params, callback);
                    } else if (FN_FIND_STOPS.equals(functionId)) {
                        handleFindStops(engine, params, callback);
                    } else {
                        callback.onError(new AppFunctionException(
                                AppFunctionException.ERROR_FUNCTION_NOT_FOUND,
                                "Unknown AppFunction: " + functionId));
                    }
                } catch (Exception e) {
                    callback.onError(new AppFunctionException(
                            AppFunctionException.ERROR_APP_UNKNOWN_ERROR,
                            e.getMessage() != null ? e.getMessage() : "Unexpected error."));
                }
            }
        });

        cancellationSignal.setOnCancelListener(new CancellationSignal.OnCancelListener() {
            @Override
            public void onCancel() {
                task.cancel(true);
            }
        });
    }

    private void handleListSavedStops(
            Sofbus24AutomationEngine engine,
            GenericDocument params,
            OutcomeReceiver<ExecuteAppFunctionResponse, AppFunctionException> callback) {
        String type = readOptionalString(params, Sofbus24ApiContract.PARAM_TYPE);
        String limit = readOptionalLimit(params, Sofbus24ApiContract.PARAM_LIMIT);

        StopsResult result = engine.getSavedStops(type, limit);
        deliverStopsResult(result, callback);
    }

    private void handleFindStops(
            Sofbus24AutomationEngine engine,
            GenericDocument params,
            OutcomeReceiver<ExecuteAppFunctionResponse, AppFunctionException> callback) {
        String query = readOptionalString(params, Sofbus24ApiContract.PARAM_QUERY);
        String type = readOptionalString(params, Sofbus24ApiContract.PARAM_TYPE);
        String limit = readOptionalLimit(params, Sofbus24ApiContract.PARAM_LIMIT);

        StopsResult result = engine.findStops(query, type, limit);
        deliverStopsResult(result, callback);
    }

    private void handleGetArrivals(
            Sofbus24AutomationEngine engine,
            GenericDocument params,
            OutcomeReceiver<ExecuteAppFunctionResponse, AppFunctionException> callback) {
        String stop = readOptionalString(params, Sofbus24ApiContract.PARAM_STOP);
        String line = readOptionalString(params, Sofbus24ApiContract.PARAM_LINE);
        String type = readOptionalString(params, Sofbus24ApiContract.PARAM_TYPE);
        String limit = readOptionalLimit(params, Sofbus24ApiContract.PARAM_LIMIT);

        ArrivalsResult result = engine.getArrivals(
                stop, line, type, limit, Sofbus24AutomationEngine.DEFAULT_DEADLINE_MS);

        if (AutomationStatus.ACCESS_DISABLED.equals(result.getStatus())) {
            callback.onError(new AppFunctionException(
                    AppFunctionException.ERROR_DENIED, result.getMessage()));
            return;
        }
        if (AutomationStatus.BAD_REQUEST.equals(result.getStatus())) {
            callback.onError(new AppFunctionException(
                    AppFunctionException.ERROR_INVALID_ARGUMENT, result.getMessage()));
            return;
        }
        if (AutomationStatus.NETWORK_ERROR.equals(result.getStatus())) {
            callback.onError(new AppFunctionException(
                    AppFunctionException.ERROR_APP_UNKNOWN_ERROR, result.getMessage()));
            return;
        }

        List<ArrivalRow> rows = result.getArrivals();
        GenericDocument[] itemDocs = new GenericDocument[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            ArrivalRow row = rows.get(i);
            itemDocs[i] = new GenericDocument.Builder<>(NAMESPACE, "arrival_" + i, SCHEMA_ARRIVAL_ITEM)
                    .setPropertyString(Sofbus24ApiContract.COL_STOP, row.getStop())
                    .setPropertyString(Sofbus24ApiContract.COL_STOP_NAME, row.getStopName())
                    .setPropertyString(Sofbus24ApiContract.COL_LINE, row.getLine())
                    .setPropertyString(Sofbus24ApiContract.COL_TYPE, row.getType())
                    .setPropertyString(Sofbus24ApiContract.COL_DIRECTION, row.getDirection())
                    .setPropertyLong(Sofbus24ApiContract.COL_MINUTES, row.getMinutes())
                    .setPropertyString(Sofbus24ApiContract.COL_TIME, row.getTime())
                    .setPropertyLong(Sofbus24ApiContract.COL_EPOCH_MS, row.getEpochMs())
                    .setPropertyString(Sofbus24ApiContract.COL_TEXT, row.getText())
                    .build();
        }

        GenericDocument.Builder<?> payloadBuilder = new GenericDocument.Builder<>(
                NAMESPACE, "arrivals_response", SCHEMA_ARRIVALS_RESPONSE)
                .setPropertyString(Sofbus24ApiContract.EXTRA_STATUS, result.getStatus())
                .setPropertyString(Sofbus24ApiContract.EXTRA_MESSAGE, result.getMessage())
                .setPropertyString("summary", result.getSummaryText());
        if (itemDocs.length > 0) {
            payloadBuilder.setPropertyDocument("arrivals", itemDocs);
        }

        GenericDocument resultDoc = new GenericDocument.Builder<>(NAMESPACE, "", "")
                .setPropertyDocument(
                        ExecuteAppFunctionResponse.PROPERTY_RETURN_VALUE,
                        payloadBuilder.build())
                .build();
        callback.onResult(new ExecuteAppFunctionResponse(resultDoc));
    }

    private void deliverStopsResult(
            StopsResult result,
            OutcomeReceiver<ExecuteAppFunctionResponse, AppFunctionException> callback) {
        if (AutomationStatus.ACCESS_DISABLED.equals(result.getStatus())) {
            callback.onError(new AppFunctionException(
                    AppFunctionException.ERROR_DENIED, result.getMessage()));
            return;
        }
        if (AutomationStatus.BAD_REQUEST.equals(result.getStatus())) {
            callback.onError(new AppFunctionException(
                    AppFunctionException.ERROR_INVALID_ARGUMENT, result.getMessage()));
            return;
        }

        List<StopRow> stops = result.getStops();
        GenericDocument[] stopDocs = new GenericDocument[stops.size()];
        for (int i = 0; i < stops.size(); i++) {
            StopRow row = stops.get(i);
            GenericDocument.Builder<?> b = new GenericDocument.Builder<>(
                    NAMESPACE, "stop_" + i, SCHEMA_STOP_ITEM)
                    .setPropertyString(Sofbus24ApiContract.COL_STOP, row.getStop())
                    .setPropertyString(Sofbus24ApiContract.COL_STOP_NAME, row.getStopName())
                    .setPropertyString(Sofbus24ApiContract.COL_TYPE, row.getType());
            if (row.getLat() != null) {
                b.setPropertyDouble(Sofbus24ApiContract.COL_LAT, row.getLat());
            }
            if (row.getLon() != null) {
                b.setPropertyDouble(Sofbus24ApiContract.COL_LON, row.getLon());
            }
            stopDocs[i] = b.build();
        }

        GenericDocument.Builder<?> payloadBuilder = new GenericDocument.Builder<>(
                NAMESPACE, "stops_response", SCHEMA_STOPS_RESPONSE)
                .setPropertyString(Sofbus24ApiContract.EXTRA_STATUS, result.getStatus())
                .setPropertyString(Sofbus24ApiContract.EXTRA_MESSAGE, result.getMessage());
        if (stopDocs.length > 0) {
            payloadBuilder.setPropertyDocument("stops", stopDocs);
        }

        GenericDocument resultDoc = new GenericDocument.Builder<>(NAMESPACE, "", "")
                .setPropertyDocument(
                        ExecuteAppFunctionResponse.PROPERTY_RETURN_VALUE,
                        payloadBuilder.build())
                .build();
        callback.onResult(new ExecuteAppFunctionResponse(resultDoc));
    }

    private static String readOptionalString(GenericDocument params, String key) {
        if (params == null) {
            return null;
        }
        String value = params.getPropertyString(key);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String readOptionalLimit(GenericDocument params, String key) {
        if (params == null) {
            return null;
        }
        long[] longVals = params.getPropertyLongArray(key);
        if (longVals != null && longVals.length > 0) {
            return String.valueOf(longVals[0]);
        }
        return readOptionalString(params, key);
    }
}
