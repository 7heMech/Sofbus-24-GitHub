package bg.znestorov.sofbus24.automation;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;

import java.util.List;

import bg.znestorov.sofbus24.entity.GlobalEntity;
import bg.znestorov.sofbus24.main.Preferences;
import bg.znestorov.sofbus24.main.PreferencesDialog;
import bg.znestorov.sofbus24.main.R;
import bg.znestorov.sofbus24.utils.EdgeToEdgeUtils;
import bg.znestorov.sofbus24.utils.LanguageChange;
import bg.znestorov.sofbus24.utils.ThemeChange;

/**
 * The settings of the Tasker/Locale plugin - which stop and which line
 */
public class AutomationPluginActivity extends Activity {

    private static final int REQUESTED_TIMEOUT_MS = 10 * 1000;

    EditText stopView;
    EditText lineView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeChange.selectTheme(this);
        super.onCreate(savedInstanceState);

        LanguageChange.selectLocale(this);
        setContentView(R.layout.activity_automation_plugin);

        ActionBar actionBar = getActionBar();
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setTitle(getString(R.string.automation_plugin_title));

        stopView = (EditText) findViewById(R.id.automation_plugin_stop);
        lineView = (EditText) findViewById(R.id.automation_plugin_line);
        if (savedInstanceState == null) {
            stopView.setText(AutomationPluginReceiver.getSetting(getIntent(), AutomationPlugin.BUNDLE_STOP));
            lineView.setText(AutomationPluginReceiver.getSetting(getIntent(), AutomationPlugin.BUNDLE_LINE));
        }

        findViewById(R.id.automation_plugin_choose_stop).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                chooseSavedStop();
            }
        });
        findViewById(R.id.automation_plugin_save).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                save();
            }
        });

        // Resolve the issue of the action bar overlapping on Android 16+
        EdgeToEdgeUtils.fixActionBar(this);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    /**
     * Load the saved stops and show them. The same rules as for the other applications are
     * applied, because the chosen stop is sent to them.
     */
    private void chooseSavedStop() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ApiResult<Stop> result = new AutomationApi(AutomationPluginActivity.this)
                        .getSavedStops(null, null);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing() && !isDestroyed()) {
                            showSavedStops(result);
                        }
                    }
                });
            }
        }).start();
    }

    private void showSavedStops(ApiResult<Stop> result) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(R.string.automation_plugin_choose_stop)
                .setNegativeButton(R.string.app_button_cancel, null);

        if (result.getStatus() == ApiStatus.OK) {
            final List<Stop> stops = result.getRows();
            String[] captions = new String[stops.size()];
            for (int i = 0; i < captions.length; i++) {
                captions[i] = String.format("%s (%s)", stops.get(i).getName(), stops.get(i).getNumber());
            }

            builder.setItems(captions, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    stopView.setText(stops.get(which).getNumber());
                    stopView.setError(null);
                }
            });
        } else {
            builder.setMessage(result.getMessage());
        }

        if (result.getStatus() == ApiStatus.ACCESS_DISABLED) {
            builder.setPositiveButton(R.string.pref_title, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    boolean isPhoneDevice = ((GlobalEntity) getApplicationContext()).isPhoneDevice();
                    startActivity(new Intent(AutomationPluginActivity.this,
                            isPhoneDevice ? Preferences.class : PreferencesDialog.class));
                }
            });
        }

        builder.show();
    }

    private void save() {
        String stop = stopView.getText().toString().trim();
        String line = lineView.getText().toString().trim();
        if (!isValid(stopView, stop, true) || !isValid(lineView, line, false)) {
            return;
        }

        save(stop, line);
    }

    void save(String stop, String line) {
        Bundle settings = new Bundle();
        settings.putString(AutomationPlugin.BUNDLE_STOP, stop);
        settings.putString(AutomationPlugin.BUNDLE_LINE, line);
        settings.putString(AutomationPlugin.EXTRA_VARIABLE_REPLACE_KEYS,
                AutomationPlugin.BUNDLE_STOP + " " + AutomationPlugin.BUNDLE_LINE);

        Intent result = new Intent();
        result.putExtra(AutomationPlugin.EXTRA_BUNDLE, settings);
        result.putExtra(AutomationPlugin.EXTRA_BLURB, getString(R.string.automation_plugin_blurb,
                stop.isEmpty() ? getString(R.string.automation_plugin_all_stops) : stop,
                line.isEmpty() ? getString(R.string.automation_plugin_all_lines) : line));
        result.putExtra(AutomationPlugin.EXTRA_REQUESTED_TIMEOUT, REQUESTED_TIMEOUT_MS);
        result.putExtra(AutomationPlugin.EXTRA_RELEVANT_VARIABLES, new String[]{
                getVariableInfo(AutomationPlugin.VARIABLE_TEXT, R.string.automation_plugin_variable_text),
                getVariableInfo(AutomationPlugin.VARIABLE_COUNT, R.string.automation_plugin_variable_count),
                getVariableInfo(AutomationPlugin.VARIABLE_STATUS, R.string.automation_plugin_variable_status),
                getVariableInfo(AutomationPlugin.VARIABLE_ERROR, R.string.automation_plugin_variable_error),
                getVariableInfo(AutomationPlugin.VARIABLE_MINUTES + "()", R.string.automation_plugin_variable_minutes),
                getVariableInfo(AutomationPlugin.VARIABLE_TIME + "()", R.string.automation_plugin_variable_time),
                getVariableInfo(AutomationPlugin.VARIABLE_LINE + "()", R.string.automation_plugin_variable_line),
                getVariableInfo(AutomationPlugin.VARIABLE_DIRECTION + "()", R.string.automation_plugin_variable_direction),
                getVariableInfo(AutomationPlugin.VARIABLE_STOP + "()", R.string.automation_plugin_variable_stop),
                getVariableInfo(AutomationPlugin.VARIABLE_STOP_NAME + "()", R.string.automation_plugin_variable_stop_name)
        });
        setResult(RESULT_OK, result);
        finish();
    }

    /**
     * Check if the value is accepted without a validation. The variables can't be checked,
     * because they are replaced when the plugin is executed.
     */
    boolean isAlwaysValid(String value, boolean isStop) {
        return value.isEmpty() || value.contains("%");
    }

    /**
     * Check the value and show an error if needed
     */
    private boolean isValid(EditText view, String value, boolean isStop) {
        if (isAlwaysValid(value, isStop)) {
            return true;
        }

        try {
            if (isStop) {
                ApiInput.getStop(value);
            } else {
                ApiInput.getLine(value);
            }
            return true;
        } catch (ApiException e) {
            view.setError(getString(e.getMessageId(), e.getMessageArgs()));
            view.requestFocus();
            return false;
        }
    }

    /**
     * Describe a variable, so it can be chosen in Tasker
     */
    private String getVariableInfo(String name, int descriptionId) {
        return name + "\n" + getString(descriptionId) + "\n";
    }

}
