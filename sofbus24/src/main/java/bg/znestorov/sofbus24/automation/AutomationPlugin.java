package bg.znestorov.sofbus24.automation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The protocol between the plugin and the automation applications. The base is the Locale
 * plugin protocol (supported by Tasker, MacroDroid, Automate and others) and the variables
 * are the Tasker extension of it.
 */
class AutomationPlugin {

    static final String ACTION_FIRE_SETTING = "com.twofortyfouram.locale.intent.action.FIRE_SETTING";
    static final String EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE";
    static final String EXTRA_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB";

    static final String EXTRA_VARIABLES = "net.dinglisch.android.tasker.extras.VARIABLES";
    static final String EXTRA_VARIABLE_REPLACE_KEYS = "net.dinglisch.android.tasker.extras.VARIABLE_REPLACE_KEYS";
    static final String EXTRA_REQUESTED_TIMEOUT = "net.dinglisch.android.tasker.extras.REQUESTED_TIMEOUT";
    static final String EXTRA_RELEVANT_VARIABLES = "net.dinglisch.android.tasker.RELEVANT_VARIABLES";
    static final int RESULT_CODE_FAILED = 2;

    /**
     * The settings of the plugin (an empty stop means all saved stops and an empty line means
     * all lines)
     */
    static final String BUNDLE_STOP = "bg.znestorov.sofbus24.automation.STOP";
    static final String BUNDLE_LINE = "bg.znestorov.sofbus24.automation.LINE";

    static final String VARIABLE_STATUS = "%status";
    static final String VARIABLE_COUNT = "%count";
    static final String VARIABLE_TEXT = "%text";
    static final String VARIABLE_ERROR = "%errmsg";
    static final String VARIABLE_MINUTES = "%minutes";
    static final String VARIABLE_TIME = "%time";
    static final String VARIABLE_LINE = "%line";
    static final String VARIABLE_STOP = "%stop";
    static final String VARIABLE_STOP_NAME = "%stop_name";
    static final String VARIABLE_DIRECTION = "%direction";

    /**
     * It is supposed to be spoken or shown in a notification, so it shouldn't be too long
     */
    private static final int MAX_TEXT_ARRIVALS = 3;

    private AutomationPlugin() {
    }

    /**
     * Create the variables returned to the automation application
     */
    static Map<String, String> createVariables(ApiResult<Arrival> result) {
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put(VARIABLE_STATUS, result.getStatus().getCode());
        if (!result.getStatus().isAnswer()) {
            variables.put(VARIABLE_ERROR, result.getMessage());
            return variables;
        }

        List<Arrival> arrivals = result.getRows();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < arrivals.size(); i++) {
            Arrival arrival = arrivals.get(i);
            if (i < MAX_TEXT_ARRIVALS) {
                text.append(i == 0 ? "" : "\n").append(arrival.getText());
            }

            // The arrays are returned as separate variables - %minutes1, %minutes2 and so on
            int index = i + 1;
            variables.put(VARIABLE_MINUTES + index, String.valueOf(arrival.getMinutes()));
            variables.put(VARIABLE_TIME + index, arrival.getTime());
            variables.put(VARIABLE_LINE + index, arrival.getLine());
            variables.put(VARIABLE_STOP + index, arrival.getStop());
            variables.put(VARIABLE_STOP_NAME + index, arrival.getStopName());
            variables.put(VARIABLE_DIRECTION + index, arrival.getDirection());
        }

        variables.put(VARIABLE_COUNT, String.valueOf(arrivals.size()));
        variables.put(VARIABLE_TEXT, arrivals.isEmpty() ? result.getMessage() : text.toString());
        return variables;
    }

}
