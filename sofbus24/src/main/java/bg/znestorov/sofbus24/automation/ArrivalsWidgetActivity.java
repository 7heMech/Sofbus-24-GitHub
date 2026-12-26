package bg.znestorov.sofbus24.automation;

import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import bg.znestorov.sofbus24.main.R;

/**
 * The settings of the widget. The screen is the same as the one of the Tasker plugin, but the
 * stop is required and there are no variables.
 */
public class ArrivalsWidgetActivity extends AutomationPluginActivity {

    private int widgetId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        widgetId = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID);
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }

        stopView.setHint(null);
        findViewById(R.id.automation_plugin_info).setVisibility(View.GONE);

        // The settings of an existing widget can be changed on Android 9+
        if (savedInstanceState == null) {
            stopView.setText(ArrivalsWidget.getSettings(this).getString(ArrivalsWidget.KEY_STOP + widgetId, null));
            lineView.setText(ArrivalsWidget.getSettings(this).getString(ArrivalsWidget.KEY_LINE + widgetId, null));
        }
    }

    @Override
    boolean isAlwaysValid(String value, boolean isStop) {
        return value.isEmpty();
    }

    @Override
    void save(String stop, String line) {
        // An error in the field would cover the button for choosing a stop
        if (stop.isEmpty()) {
            Toast.makeText(this, getString(R.string.automation_bad_stop, stop), Toast.LENGTH_LONG).show();
            return;
        }

        ArrivalsWidget.getSettings(this).edit()
                .putString(ArrivalsWidget.KEY_STOP + widgetId, stop)
                .putString(ArrivalsWidget.KEY_LINE + widgetId, line.isEmpty() ? null : line)
                .apply();
        sendBroadcast(ArrivalsWidget.createUpdateIntent(this, widgetId));

        setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId));
        finish();
    }

}
