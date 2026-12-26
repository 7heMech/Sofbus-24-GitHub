package bg.znestorov.sofbus24.automation;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import java.util.Map;

/**
 * Executes the action of the Tasker/Locale plugin. The result is returned via the ordered
 * broadcast.
 */
public class AutomationPluginReceiver extends BroadcastReceiver {

    private static final String TAG = "AutomationPlugin";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!AutomationPlugin.ACTION_FIRE_SETTING.equals(intent.getAction())) {
            return;
        }

        final Context appContext = context.getApplicationContext();
        final String stop = getSetting(intent, AutomationPlugin.BUNDLE_STOP);
        final String line = getSetting(intent, AutomationPlugin.BUNDLE_LINE);
        final boolean hasResult = isOrderedBroadcast();
        final PendingResult pendingResult = goAsync();

        // The system keeps the device awake until the pending result is finished
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    ApiResult<Arrival> result = new AutomationApi(appContext)
                            .getArrivals(stop, line, null, null);
                    if (hasResult) {
                        setResult(pendingResult, result);
                    }
                } finally {
                    pendingResult.finish();
                }
            }
        }).start();
    }

    private static void setResult(PendingResult pendingResult, ApiResult<Arrival> result) {
        Bundle variables = new Bundle();
        for (Map.Entry<String, String> variable : AutomationPlugin.createVariables(result).entrySet()) {
            variables.putString(variable.getKey(), variable.getValue());
        }

        Bundle extras = pendingResult.getResultExtras(true);
        extras.putBundle(AutomationPlugin.EXTRA_VARIABLES, variables);
        pendingResult.setResultExtras(extras);
        pendingResult.setResultCode(result.getStatus().isAnswer()
                ? Activity.RESULT_OK : AutomationPlugin.RESULT_CODE_FAILED);
    }

    /**
     * Get a setting chosen in {@link AutomationPluginActivity} or null if it is empty
     */
    static String getSetting(Intent intent, String key) {
        try {
            Bundle settings = intent.getBundleExtra(AutomationPlugin.EXTRA_BUNDLE);
            String value = settings == null ? null : settings.getString(key);
            return value == null || value.trim().isEmpty() ? null : value.trim();
        } catch (RuntimeException e) {
            // The extras are created by another application and may contain unknown classes
            Log.w(TAG, "The settings can't be read", e);
            return null;
        }
    }

}
