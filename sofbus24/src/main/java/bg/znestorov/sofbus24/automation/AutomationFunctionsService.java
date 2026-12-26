package bg.znestorov.sofbus24.automation;

import android.app.appfunctions.AppFunctionException;
import android.app.appfunctions.AppFunctionService;
import android.app.appfunctions.ExecuteAppFunctionRequest;
import android.app.appfunctions.ExecuteAppFunctionResponse;
import android.app.appsearch.GenericDocument;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.OutcomeReceiver;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import java.util.List;

/**
 * The functions for Gemini and the other assistants on Android 16+ (AppFunctions). They are
 * described in assets/app_functions_v2.xml, so the names of the functions, the parameters
 * and the properties should be the same there.
 * <p/>
 * The platform API is used directly, because the Jetpack library needs Kotlin and a newer
 * Android Gradle Plugin.
 */
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
public class AutomationFunctionsService extends AppFunctionService {

    private static final String TAG = "AutomationFunctions";

    private static final String FUNCTION_GET_ARRIVALS = "getArrivals";
    private static final String FUNCTION_GET_SAVED_STOPS = "getSavedStops";
    private static final String FUNCTION_FIND_STOPS = "findStops";

    private static final String TYPE_ARRIVALS_RESULT = "ArrivalsResult";
    private static final String TYPE_ARRIVAL = "Arrival";
    private static final String TYPE_STOPS_RESULT = "StopsResult";
    private static final String TYPE_STOP = "Stop";

    private static final String DEFAULT_LIMIT = "20";

    @Override
    public void onExecuteFunction(@NonNull final ExecuteAppFunctionRequest request,
                                  @NonNull String callingPackage,
                                  @NonNull SigningInfo callingPackageSigningInfo,
                                  @NonNull CancellationSignal cancellationSignal,
                                  @NonNull final OutcomeReceiver<ExecuteAppFunctionResponse,
                                          AppFunctionException> callback) {

        // The method is called on the main thread
        new Thread(new Runnable() {
            @Override
            public void run() {
                ExecuteAppFunctionResponse response;
                try {
                    response = execute(request.getFunctionIdentifier(), request.getParameters());
                } catch (AppFunctionException e) {
                    callback.onError(e);
                    return;
                } catch (RuntimeException e) {
                    Log.e(TAG, "The function can't be executed", e);
                    callback.onError(new AppFunctionException(
                            AppFunctionException.ERROR_APP_UNKNOWN_ERROR, e.getMessage()));
                    return;
                }
                callback.onResult(response);
            }
        }).start();
    }

    private ExecuteAppFunctionResponse execute(String functionId, GenericDocument params)
            throws AppFunctionException {

        AutomationApi api = new AutomationApi(this);
        GenericDocument result;
        switch (functionId.substring(functionId.indexOf('#') + 1)) {
            case FUNCTION_GET_ARRIVALS:
                result = createArrivalsResult(api.getArrivals(getParam(params, "stop"),
                        getParam(params, "line"), getParam(params, "type"), getLimit(params)));
                break;
            case FUNCTION_GET_SAVED_STOPS:
                result = createStopsResult(api.getSavedStops(null, null));
                break;
            case FUNCTION_FIND_STOPS:
                result = createStopsResult(api.findStops(getParam(params, "query"), null,
                        getLimit(params)));
                break;
            default:
                throw new AppFunctionException(AppFunctionException.ERROR_FUNCTION_NOT_FOUND,
                        "Unknown function: " + functionId);
        }

        return new ExecuteAppFunctionResponse(createBuilder("")
                .setPropertyDocument(ExecuteAppFunctionResponse.PROPERTY_RETURN_VALUE, result)
                .build());
    }

    /**
     * Get a parameter or null if it is not set (the assistants may send an empty text)
     */
    private static String getParam(GenericDocument params, String name) {
        String value = params.getPropertyString(name);
        return value == null || value.trim().isEmpty() ? null : value;
    }

    /**
     * Get the maximum number of results (0 means that the parameter is not set)
     */
    private static String getLimit(GenericDocument params) {
        long limit = params.getPropertyLong("limit");
        return limit == 0 ? DEFAULT_LIMIT : String.valueOf(limit);
    }

    private static GenericDocument createArrivalsResult(ApiResult<Arrival> result) {
        List<Arrival> arrivals = result.getRows();
        GenericDocument[] documents = new GenericDocument[arrivals.size()];
        for (int i = 0; i < documents.length; i++) {
            Arrival arrival = arrivals.get(i);
            documents[i] = createBuilder(TYPE_ARRIVAL)
                    .setPropertyString("stop", arrival.getStop())
                    .setPropertyString("stopName", arrival.getStopName())
                    .setPropertyString("line", arrival.getLine())
                    .setPropertyString("type", arrival.getType())
                    .setPropertyString("direction", arrival.getDirection())
                    .setPropertyLong("minutes", arrival.getMinutes())
                    .setPropertyString("time", arrival.getTime())
                    .setPropertyString("text", arrival.getText())
                    .build();
        }

        return createResult(TYPE_ARRIVALS_RESULT, result, "arrivals", documents);
    }

    private static GenericDocument createStopsResult(ApiResult<Stop> result) {
        List<Stop> stops = result.getRows();
        GenericDocument[] documents = new GenericDocument[stops.size()];
        for (int i = 0; i < documents.length; i++) {
            Stop stop = stops.get(i);
            GenericDocument.Builder<?> builder = createBuilder(TYPE_STOP)
                    .setPropertyString("stop", stop.getNumber())
                    .setPropertyString("stopName", stop.getName())
                    .setPropertyString("type", stop.getType());
            if (stop.getLat() != null && stop.getLon() != null) {
                builder.setPropertyDouble("lat", stop.getLat());
                builder.setPropertyDouble("lon", stop.getLon());
            }
            documents[i] = builder.build();
        }

        return createResult(TYPE_STOPS_RESULT, result, "stops", documents);
    }

    /**
     * The failures are returned as a normal result, so the assistant can tell the user what
     * to do
     */
    private static GenericDocument createResult(String type, ApiResult<?> result,
                                                String rowsProperty, GenericDocument[] rows) {
        return createBuilder(type)
                .setPropertyString("status", result.getStatus().getCode())
                .setPropertyString("message", result.getMessage())
                .setPropertyDocument(rowsProperty, rows)
                .build();
    }

    private static GenericDocument.Builder<?> createBuilder(String type) {
        return new GenericDocument.Builder<>("", "",
                type.isEmpty() ? "" : AutomationFunctionsService.class.getPackage().getName() + "." + type);
    }

}
