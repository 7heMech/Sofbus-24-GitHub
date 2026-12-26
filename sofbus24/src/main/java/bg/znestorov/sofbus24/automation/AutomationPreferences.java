package bg.znestorov.sofbus24.automation;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import bg.znestorov.sofbus24.utils.Constants;

/**
 * Privacy opt-in preference helper for exposing saved stops via external automation surfaces.
 */
public final class AutomationPreferences {

    private AutomationPreferences() {
    }

    /**
     * Returns true only if the user explicitly enabled sharing saved stops in Preferences.
     * Off by default.
     */
    public static boolean isSavedStopsAccessAllowed(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(
                Constants.PREFERENCE_KEY_AUTOMATION_SAVED_STOPS,
                Constants.PREFERENCE_DEFAULT_VALUE_AUTOMATION_SAVED_STOPS);
    }
}
