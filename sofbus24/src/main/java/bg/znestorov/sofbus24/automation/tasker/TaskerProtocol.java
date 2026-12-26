package bg.znestorov.sofbus24.automation.tasker;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import bg.znestorov.sofbus24.automation.ArrivalRow;
import bg.znestorov.sofbus24.automation.ArrivalsResult;

/**
 * Constants and helpers for the Locale / Tasker / MacroDroid / Automate plugin protocol.
 */
public final class TaskerProtocol {

    // Locale plugin protocol
    public static final String ACTION_EDIT_SETTING =
            "com.twofortyfouram.locale.intent.action.EDIT_SETTING";
    public static final String ACTION_FIRE_SETTING =
            "com.twofortyfouram.locale.intent.action.FIRE_SETTING";
    public static final String EXTRA_BUNDLE =
            "com.twofortyfouram.locale.intent.extra.BUNDLE";
    public static final String EXTRA_STRING_BLURB =
            "com.twofortyfouram.locale.intent.extra.BLURB";

    // Tasker extensions
    private static final String TASKER_BASE = "net.dinglisch.android.tasker";
    private static final String TASKER_EXTRAS = TASKER_BASE + ".extras.";

    public static final String EXTRA_VARIABLES_BUNDLE = TASKER_EXTRAS + "VARIABLES";
    public static final String EXTRA_VARIABLE_REPLACE_KEYS = TASKER_EXTRAS + "VARIABLE_REPLACE_KEYS";
    public static final String EXTRA_REQUESTED_TIMEOUT = TASKER_EXTRAS + "REQUESTED_TIMEOUT";
    public static final String EXTRA_RELEVANT_VARIABLES = TASKER_BASE + ".RELEVANT_VARIABLES";
    public static final String EXTRA_PLUGIN_COMPLETION_INTENT = TASKER_EXTRAS + "COMPLETION_INTENT";
    public static final String EXTRA_RESULT_CODE = TASKER_EXTRAS + "RESULT_CODE";
    public static final String EXTRA_CALL_SERVICE_PACKAGE = TASKER_BASE + ".EXTRA_CALL_SERVICE_PACKAGE";
    public static final String EXTRA_CALL_SERVICE = TASKER_BASE + ".EXTRA_CALL_SERVICE";
    public static final String EXTRA_CALL_SERVICE_FOREGROUND = TASKER_BASE + ".EXTRA_CALL_SERVICE_FOREGROUND";

    public static final int RESULT_CODE_OK = Activity.RESULT_OK;
    public static final int RESULT_CODE_FAILED = Activity.RESULT_FIRST_USER + 1;

    public static final int DEFAULT_REQUESTED_TIMEOUT_MS = 15_000;

    public static final String VAR_ERRMSG = "%errmsg";
    public static final String VAR_TEXT = "%sofbus_text";
    public static final String VAR_STATUS = "%sofbus_status";
    public static final String VAR_MESSAGE = "%sofbus_message";
    public static final String VAR_COUNT = "%sofbus_count";
    public static final String VAR_MINUTES_PREFIX = "%sofbus_minutes";
    public static final String VAR_LINE_PREFIX = "%sofbus_line";
    public static final String VAR_STOP_PREFIX = "%sofbus_stop";
    public static final String VAR_STOP_NAME_PREFIX = "%sofbus_stop_name";
    public static final String VAR_TIME_PREFIX = "%sofbus_time";
    public static final String VAR_TYPE_PREFIX = "%sofbus_type";
    public static final String VAR_DIRECTION_PREFIX = "%sofbus_direction";

    // Configuration bundle keys
    public static final String KEY_STOP = "stop";
    public static final String KEY_LINE = "line";
    public static final String KEY_TYPE = "type";
    public static final String KEY_LIMIT = "limit";

    public static final String VARIABLE_REPLACE_KEYS_VALUE =
            KEY_STOP + " " + KEY_LINE + " " + KEY_TYPE + " " + KEY_LIMIT;

    public static final String[] RELEVANT_VARIABLES = new String[]{
            VAR_TEXT + "\nArrivals summary\nReady-to-speak summary of upcoming arrivals",
            VAR_STATUS + "\nStatus\nQuery status (ok, no_arrivals, stop_not_found, no_saved_stops, network_error, access_disabled, bad_request)",
            VAR_MESSAGE + "\nStatus message\nHuman-readable status or error message",
            VAR_COUNT + "\nArrivals count\nNumber of returned vehicle arrivals",
            VAR_MINUTES_PREFIX + "()\nArrival minutes\nMinutes until each vehicle arrives (soonest first)",
            VAR_LINE_PREFIX + "()\nLine numbers\nLine numbers (e.g. 76, 6, M1)",
            VAR_STOP_PREFIX + "()\nStop codes\nStop codes (e.g. 0012)",
            VAR_STOP_NAME_PREFIX + "()\nStop names\nStop names",
            VAR_TIME_PREFIX + "()\nArrival times\nArrival times in HH:mm format",
            VAR_TYPE_PREFIX + "()\nVehicle types\nVehicle types (bus, tram, trolley, metro)",
            VAR_DIRECTION_PREFIX + "()\nDirections\nDestination / direction of each vehicle"
    };

    private TaskerProtocol() {
    }

    /**
     * Pure Java conversion of an ArrivalsResult into Tasker output variables.
     * Tasker arrays are 1-indexed keys (e.g. %sofbus_minutes1, %sofbus_minutes2, ...).
     */
    public static Map<String, String> buildVariablesMap(ArrivalsResult result) {
        Map<String, String> vars = new LinkedHashMap<>();
        List<ArrivalRow> arrivals = result.getArrivals();

        vars.put(VAR_STATUS, result.getStatus());
        vars.put(VAR_MESSAGE, result.getMessage());
        vars.put(VAR_COUNT, String.valueOf(arrivals.size()));
        vars.put(VAR_TEXT, result.getSummaryText());

        for (int i = 0; i < arrivals.size(); i++) {
            ArrivalRow row = arrivals.get(i);
            int idx = i + 1;
            vars.put(VAR_MINUTES_PREFIX + idx, String.valueOf(row.getMinutes()));
            vars.put(VAR_LINE_PREFIX + idx, row.getLine());
            vars.put(VAR_STOP_PREFIX + idx, row.getStop());
            vars.put(VAR_STOP_NAME_PREFIX + idx, row.getStopName());
            vars.put(VAR_TIME_PREFIX + idx, row.getTime());
            vars.put(VAR_TYPE_PREFIX + idx, row.getType());
            vars.put(VAR_DIRECTION_PREFIX + idx, row.getDirection());
        }

        if (result.isFailure()) {
            vars.put(VAR_ERRMSG, result.getMessage());
        }

        return vars;
    }

    /**
     * Convert an ArrivalsResult into a Tasker variables Bundle.
     */
    public static Bundle buildVariablesBundle(ArrivalsResult result) {
        Bundle bundle = new Bundle();
        for (Map.Entry<String, String> entry : buildVariablesMap(result).entrySet()) {
            bundle.putString(entry.getKey(), entry.getValue());
        }
        return bundle;
    }

    /**
     * Signal asynchronous completion to a host that supplied EXTRA_PLUGIN_COMPLETION_INTENT
     * via a non-ordered broadcast.
     */
    public static boolean signalFinish(Context context, Intent originalFireIntent,
                                       int resultCode, Bundle vars) {
        if (originalFireIntent == null) {
            return false;
        }
        String completionIntentString = originalFireIntent.getStringExtra(EXTRA_PLUGIN_COMPLETION_INTENT);
        if (completionIntentString == null || completionIntentString.isEmpty()) {
            return false;
        }
        try {
            Intent completionIntent = Intent.parseUri(completionIntentString, Intent.URI_INTENT_SCHEME);
            completionIntent.putExtra(EXTRA_RESULT_CODE, resultCode);
            if (vars != null) {
                completionIntent.putExtra(EXTRA_VARIABLES_BUNDLE, vars);
            }
            String callServicePackage = completionIntent.getStringExtra(EXTRA_CALL_SERVICE_PACKAGE);
            String callService = completionIntent.getStringExtra(EXTRA_CALL_SERVICE);
            boolean hasForeground = completionIntent.hasExtra(EXTRA_CALL_SERVICE_FOREGROUND);
            boolean foreground = completionIntent.getBooleanExtra(EXTRA_CALL_SERVICE_FOREGROUND, false);

            if (callServicePackage != null && callService != null && hasForeground) {
                completionIntent.setComponent(new ComponentName(callServicePackage, callService));
                if (foreground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(completionIntent);
                } else {
                    context.startService(completionIntent);
                }
            } else {
                context.sendBroadcast(completionIntent);
            }
            return true;
        } catch (URISyntaxException | RuntimeException e) {
            return false;
        }
    }
}
