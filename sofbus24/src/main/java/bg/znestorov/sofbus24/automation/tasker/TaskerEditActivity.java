package bg.znestorov.sofbus24.automation.tasker;

import android.app.ActionBar;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import bg.znestorov.sofbus24.automation.AutomationNormalizer;
import bg.znestorov.sofbus24.automation.AutomationPreferences;
import bg.znestorov.sofbus24.databases.FavouritesDataSource;
import bg.znestorov.sofbus24.databases.Sofbus24DatabaseUtils;
import bg.znestorov.sofbus24.entity.SortTypeEnum;
import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.favorites.FavouritesPreferences;
import bg.znestorov.sofbus24.main.Preferences;
import bg.znestorov.sofbus24.main.R;
import bg.znestorov.sofbus24.utils.EdgeToEdgeUtils;
import bg.znestorov.sofbus24.utils.LanguageChange;
import bg.znestorov.sofbus24.utils.ThemeChange;

/**
 * Configuration Activity for the Tasker / MacroDroid / Automate Locale plugin.
 * Lets the user pick a saved stop or enter a stop code (or Tasker variable like %stop),
 * optional line number (or %line1), and optional vehicle type.
 */
public class TaskerEditActivity extends FragmentActivity {

    private static final String[] TYPE_VALUES = new String[]{
            "",
            AutomationNormalizer.TYPE_BUS,
            AutomationNormalizer.TYPE_TRAM,
            AutomationNormalizer.TYPE_TROLLEY,
            AutomationNormalizer.TYPE_METRO
    };

    private Spinner savedStopsSpinner;
    private EditText stopInput;
    private EditText lineInput;
    private Spinner typeSpinner;
    private View privacyNoticeContainer;
    private TextView privacyNoticeText;
    private Button openPreferencesBtn;

    private final List<String> savedStopCodes = new ArrayList<>();
    private boolean ignoreSpinnerSelection = true;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeChange.selectTheme(this);
        super.onCreate(savedInstanceState);

        LanguageChange.selectLocale(this);
        setContentView(R.layout.activity_tasker_edit);

        ActionBar actionBar = getActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setTitle(R.string.automation_tasker_plugin_name);
        }

        EdgeToEdgeUtils.fixActionBar(this);

        savedStopsSpinner = findViewById(R.id.tasker_saved_stops_spinner);
        stopInput = findViewById(R.id.tasker_stop_input);
        lineInput = findViewById(R.id.tasker_line_input);
        typeSpinner = findViewById(R.id.tasker_type_spinner);
        privacyNoticeContainer = findViewById(R.id.tasker_privacy_notice_container);
        privacyNoticeText = findViewById(R.id.tasker_privacy_notice_text);
        openPreferencesBtn = findViewById(R.id.tasker_open_preferences_btn);

        Button cancelBtn = findViewById(R.id.tasker_cancel_btn);
        Button saveBtn = findViewById(R.id.tasker_save_btn);

        setupTypeSpinner();
        restoreExistingConfiguration();
        loadSavedStopsAsync();

        stopInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updatePrivacyNoticeVisibility();
            }
        });

        openPreferencesBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(TaskerEditActivity.this, Preferences.class));
            }
        });

        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setResult(RESULT_CANCELED);
                finish();
            }
        });

        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveAndFinish();
            }
        });

        updatePrivacyNoticeVisibility();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updatePrivacyNoticeVisibility();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        dbExecutor.shutdownNow();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            setResult(RESULT_CANCELED);
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void setupTypeSpinner() {
        String[] labels = new String[]{
                getString(R.string.automation_tasker_type_any),
                getString(R.string.automation_tasker_type_bus),
                getString(R.string.automation_tasker_type_tram),
                getString(R.string.automation_tasker_type_trolley),
                getString(R.string.automation_tasker_type_metro)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        typeSpinner.setAdapter(adapter);
    }

    private void restoreExistingConfiguration() {
        Intent intent = getIntent();
        if (intent == null) {
            return;
        }
        Bundle config = intent.getBundleExtra(TaskerProtocol.EXTRA_BUNDLE);
        if (config == null) {
            return;
        }
        String stop = config.getString(TaskerProtocol.KEY_STOP, "");
        String line = config.getString(TaskerProtocol.KEY_LINE, "");
        String type = config.getString(TaskerProtocol.KEY_TYPE, "");

        stopInput.setText(stop != null ? stop : "");
        lineInput.setText(line != null ? line : "");

        for (int i = 0; i < TYPE_VALUES.length; i++) {
            if (TYPE_VALUES[i].equalsIgnoreCase(type != null ? type.trim() : "")) {
                typeSpinner.setSelection(i);
                break;
            }
        }
    }

    private void loadSavedStopsAsync() {
        final Context appContext = getApplicationContext();
        dbExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<String> displayItems = new ArrayList<>();
                final List<String> codes = new ArrayList<>();
                displayItems.add(getString(R.string.automation_tasker_all_saved_stops));
                codes.add("");

                try {
                    Sofbus24DatabaseUtils.ensureSofbus24DatabaseReady(appContext);
                    FavouritesDataSource favDs = new FavouritesDataSource(appContext);
                    favDs.open();
                    try {
                        SortTypeEnum sortType = FavouritesPreferences.getFavouritesSortType(appContext);
                        List<StationEntity> saved = favDs.getAllStationsSorted(sortType);
                        for (StationEntity s : saved) {
                            String code = s.getFormattedNumber();
                            String name = s.getName() != null ? s.getName() : "";
                            displayItems.add(code + " - " + name);
                            codes.add(code);
                        }
                    } finally {
                        favDs.close();
                    }
                } catch (Exception ignored) {
                    // Leave only the default "All saved stops" option
                }

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        savedStopCodes.clear();
                        savedStopCodes.addAll(codes);

                        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                                TaskerEditActivity.this,
                                android.R.layout.simple_spinner_item,
                                displayItems);
                        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                        savedStopsSpinner.setAdapter(adapter);

                        // Pre-select matching saved stop if configured
                        String currentStop = stopInput.getText().toString().trim();
                        String normalized = AutomationNormalizer.normalizeStopCode(currentStop);
                        int preselect = 0;
                        if (normalized != null) {
                            for (int i = 1; i < savedStopCodes.size(); i++) {
                                if (normalized.equals(savedStopCodes.get(i))) {
                                    preselect = i;
                                    break;
                                }
                            }
                        }
                        ignoreSpinnerSelection = true;
                        savedStopsSpinner.setSelection(preselect, false);
                        savedStopsSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                            @Override
                            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                                if (ignoreSpinnerSelection) {
                                    ignoreSpinnerSelection = false;
                                    return;
                                }
                                if (position >= 0 && position < savedStopCodes.size()) {
                                    stopInput.setText(savedStopCodes.get(position));
                                }
                            }

                            @Override
                            public void onNothingSelected(AdapterView<?> parent) {
                            }
                        });
                    }
                });
            }
        });
    }

    private void updatePrivacyNoticeVisibility() {
        boolean usingSavedStops = stopInput.getText().toString().trim().isEmpty();
        boolean allowed = AutomationPreferences.isSavedStopsAccessAllowed(this);
        if (usingSavedStops && !allowed) {
            privacyNoticeContainer.setVisibility(View.VISIBLE);
            privacyNoticeText.setText(R.string.automation_tasker_privacy_warning);
        } else {
            privacyNoticeContainer.setVisibility(View.GONE);
        }
    }

    private void saveAndFinish() {
        String stop = stopInput.getText().toString().trim();
        String line = lineInput.getText().toString().trim();
        int typeIndex = typeSpinner.getSelectedItemPosition();
        String type = (typeIndex >= 0 && typeIndex < TYPE_VALUES.length)
                ? TYPE_VALUES[typeIndex] : "";

        Bundle pluginBundle = new Bundle();
        pluginBundle.putString(TaskerProtocol.KEY_STOP, stop);
        pluginBundle.putString(TaskerProtocol.KEY_LINE, line);
        pluginBundle.putString(TaskerProtocol.KEY_TYPE, type);
        pluginBundle.putString(
                TaskerProtocol.EXTRA_VARIABLE_REPLACE_KEYS,
                TaskerProtocol.VARIABLE_REPLACE_KEYS_VALUE);

        Intent resultIntent = new Intent();
        resultIntent.putExtra(TaskerProtocol.EXTRA_BUNDLE, pluginBundle);
        resultIntent.putExtra(TaskerProtocol.EXTRA_STRING_BLURB, buildBlurb(stop, line, type));
        resultIntent.putExtra(TaskerProtocol.EXTRA_REQUESTED_TIMEOUT,
                TaskerProtocol.DEFAULT_REQUESTED_TIMEOUT_MS);
        resultIntent.putExtra(TaskerProtocol.EXTRA_RELEVANT_VARIABLES,
                TaskerProtocol.RELEVANT_VARIABLES);

        setResult(RESULT_OK, resultIntent);
        finish();
    }

    private String buildBlurb(String stop, String line, String type) {
        StringBuilder sb = new StringBuilder();
        if (stop.isEmpty()) {
            sb.append(getString(R.string.automation_tasker_all_saved_stops));
        } else {
            sb.append(getString(R.string.automation_tasker_blurb_stop, stop));
        }
        if (!line.isEmpty()) {
            sb.append(", ").append(getString(R.string.automation_tasker_blurb_line, line));
        }
        if (!type.isEmpty()) {
            sb.append(" (").append(type).append(')');
        }
        return sb.toString();
    }
}
