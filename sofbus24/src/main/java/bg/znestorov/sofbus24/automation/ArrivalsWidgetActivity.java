package bg.znestorov.sofbus24.automation;

import android.app.ActionBar;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.text.Editable;
import android.text.Html;
import android.text.TextWatcher;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

import bg.znestorov.sofbus24.entity.VehicleEntity;
import bg.znestorov.sofbus24.main.R;
import bg.znestorov.sofbus24.utils.Constants;
import bg.znestorov.sofbus24.utils.EdgeToEdgeUtils;
import bg.znestorov.sofbus24.utils.LanguageChange;
import bg.znestorov.sofbus24.utils.ThemeChange;

/**
 * The settings of the arrivals widget. The user chooses a stop from the favourite ones or
 * searches for it, and then may choose one of its lines.
 */
public class ArrivalsWidgetActivity extends Activity {

    private static final long SEARCH_DELAY_MS = 200;
    private static final int LINES_COLUMNS = 4;

    private int widgetId;
    private ArrivalsWidgetStop stop;
    /**
     * The chosen line or null for all lines
     */
    private VehicleEntity line;

    private View searchView;
    private EditText queryView;
    private ListView stopsView;
    private View chosenView;
    private GridLayout linesView;

    private final Runnable searchTask = new Runnable() {
        @Override
        public void run() {
            search();
        }
    };

    /**
     * The colors of the widget follow the system, but here they should follow the theme that is
     * chosen in the application
     */
    @Override
    protected void attachBaseContext(Context context) {
        String theme = PreferenceManager.getDefaultSharedPreferences(context).getString(
                Constants.PREFERENCE_KEY_APP_THEME, Constants.PREFERENCE_DEFAULT_VALUE_APP_THEME);
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (Constants.PREFERENCE_DEFAULT_VALUE_APP_THEME.equals(theme)
                ? Configuration.UI_MODE_NIGHT_NO : Configuration.UI_MODE_NIGHT_YES);
        configuration.setLocale(new Locale(LanguageChange.getUserLocale(context)));

        super.attachBaseContext(context.createConfigurationContext(configuration));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeChange.selectTheme(this);
        super.onCreate(savedInstanceState);

        widgetId = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID);
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }

        setContentView(R.layout.activity_arrivals_widget);
        ActionBar actionBar = getActionBar();
        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setTitle(getString(R.string.automation_plugin_title));

        initViews();

        // Resolve the issue of the action bar overlapping on Android 16+
        EdgeToEdgeUtils.fixActionBar(this);
        fixKeyboard();

        // The settings of an existing widget can be changed on Android 9+
        SharedPreferences settings = ArrivalsWidget.getSettings(this);
        boolean isNew = !settings.contains(ArrivalsWidget.KEY_STOP + widgetId);
        ((TextView) findViewById(R.id.arrivals_widget_setup_save)).setText(
                isNew ? R.string.arrivals_widget_add : R.string.app_button_save);

        if (savedInstanceState != null) {
            loadStop(savedInstanceState.getString(ArrivalsWidget.KEY_STOP),
                    savedInstanceState.getString(ArrivalsWidget.KEY_LINE),
                    savedInstanceState.getString(ArrivalsWidget.KEY_TYPE));
        } else if (!isNew) {
            loadStop(settings.getString(ArrivalsWidget.KEY_STOP + widgetId, null),
                    settings.getString(ArrivalsWidget.KEY_LINE + widgetId, null),
                    settings.getString(ArrivalsWidget.KEY_TYPE + widgetId, null));
        }
        search();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (stop != null) {
            state.putString(ArrivalsWidget.KEY_STOP, stop.number);
        }
        if (line != null) {
            state.putString(ArrivalsWidget.KEY_LINE, line.getNumber());
            state.putString(ArrivalsWidget.KEY_TYPE, ApiInput.getVehicleType(line.getType()));
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    private void initViews() {
        searchView = findViewById(R.id.arrivals_widget_setup_search);
        queryView = (EditText) findViewById(R.id.arrivals_widget_setup_query);
        stopsView = (ListView) findViewById(R.id.arrivals_widget_setup_stops);
        chosenView = findViewById(R.id.arrivals_widget_setup_chosen);
        linesView = (GridLayout) findViewById(R.id.arrivals_widget_setup_stop_lines);

        findViewById(R.id.arrivals_widget_setup_field).setBackground(
                createBackground(this, R.color.arrivals_widget_tile, 0, 26, 26));
        final View clearView = findViewById(R.id.arrivals_widget_setup_clear);
        clearView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                queryView.setText("");
            }
        });
        queryView.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                clearView.setVisibility(text.length() == 0 ? View.GONE : View.VISIBLE);
                queryView.removeCallbacks(searchTask);
                queryView.postDelayed(searchTask, SEARCH_DELAY_MS);
            }
        });
        stopsView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                line = null;
                showStop((ArrivalsWidgetStop) parent.getItemAtPosition(position));
            }
        });

        findViewById(R.id.arrivals_widget_setup_change).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                stop = null;
                line = null;
                chosenView.setVisibility(View.GONE);
                searchView.setVisibility(View.VISIBLE);
            }
        });
        View saveView = findViewById(R.id.arrivals_widget_setup_save);
        saveView.setBackground(createBackground(this, R.color.arrivals_widget_trolley, 0, 26, 26));
        saveView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                save();
            }
        });
    }

    /**
     * On Android 15+ the application is behind the keyboard, so the last stops would be hidden
     */
    private void fixKeyboard() {
        findViewById(R.id.arrivals_widget_setup).setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
                    @Override
                    public WindowInsets onApplyWindowInsets(View view, WindowInsets insets) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                            int systemBars = insets.getInsets(WindowInsets.Type.systemBars()).bottom;
                            view.setPadding(0, 0, 0, Math.max(0, keyboard - systemBars));
                        }
                        return insets;
                    }
                });
    }

    /**
     * Find the stops in the background. The favourite ones are shown if nothing is searched.
     */
    private void search() {
        final String query = getQuery();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<ArrivalsWidgetStop> stops = ArrivalsWidgetStop.find(
                        ArrivalsWidgetActivity.this, query);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        // The text may be changed meanwhile
                        if (!isDestroyed() && query.equals(getQuery())) {
                            showStops(query, stops);
                        }
                    }
                });
            }
        }).start();
    }

    private String getQuery() {
        return queryView.getText().toString().trim();
    }

    private void showStops(String query, List<ArrivalsWidgetStop> stops) {
        stopsView.setAdapter(new ArrivalsWidgetStopAdapter(this, stops, query.isEmpty()));

        TextView emptyView = (TextView) findViewById(R.id.arrivals_widget_setup_empty);
        emptyView.setVisibility(stops.isEmpty() ? View.VISIBLE : View.GONE);
        emptyView.setText(query.isEmpty() ? getString(R.string.arrivals_widget_search_info)
                : Html.fromHtml(getString(R.string.vb_item_empty_list, Html.escapeHtml(query))));

        // There is nothing to choose without a search
        if (stops.isEmpty() && query.isEmpty() && searchView.getVisibility() == View.VISIBLE) {
            queryView.requestFocus();
            getInputMethodManager().showSoftInput(queryView, 0);
        }
    }

    private InputMethodManager getInputMethodManager() {
        return (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    /**
     * Load the stop that is already chosen
     */
    private void loadStop(final String stopNumber, final String lineNumber, final String lineType) {
        if (stopNumber == null) {
            return;
        }

        searchView.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ArrivalsWidgetStop loadedStop = ArrivalsWidgetStop.get(
                        ArrivalsWidgetActivity.this, stopNumber);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed()) {
                            return;
                        }

                        // The stop may be removed from the database
                        if (loadedStop == null) {
                            searchView.setVisibility(View.VISIBLE);
                        } else {
                            line = loadedStop.findLine(lineNumber, lineType);
                            showStop(loadedStop);
                        }
                    }
                });
            }
        }).start();
    }

    private void showStop(ArrivalsWidgetStop chosenStop) {
        stop = chosenStop;
        getInputMethodManager().hideSoftInputFromWindow(queryView.getWindowToken(), 0);
        searchView.setVisibility(View.GONE);
        chosenView.setVisibility(View.VISIBLE);

        ((TextView) findViewById(R.id.arrivals_widget_setup_stop_name)).setText(stop.name);
        ((TextView) findViewById(R.id.arrivals_widget_setup_stop_number)).setText(stop.isMetro
                ? getString(R.string.sch_search_tab_metro) : stop.direction.isEmpty() ? stop.number
                : stop.number + " · " + getString(R.string.arrivals_widget_to, stop.direction));
        showLines();
    }

    /**
     * Show all lines of the stop as buttons. There is nothing to choose if it has a single line.
     */
    private void showLines() {
        TextView allLinesView = (TextView) findViewById(R.id.arrivals_widget_setup_all_lines);
        boolean hasChoice = stop.lines.size() > 1;
        allLinesView.setVisibility(hasChoice ? View.VISIBLE : View.GONE);
        allLinesView.setBackground(createLineBackground(line == null,
                R.color.arrivals_widget_trolley_tint, R.color.arrivals_widget_trolley));
        allLinesView.setSelected(line == null);
        allLinesView.setOnClickListener(createLineListener(null));

        linesView.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; hasChoice && (i < stop.lines.size() || i % LINES_COLUMNS != 0); i++) {
            // The empty views keep the size of the buttons on the last row
            View view = i < stop.lines.size() ? createLineView(stop.lines.get(i)) : new View(this);
            GridLayout.LayoutParams params = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            int margin = Math.round(4 * density);
            params.width = 0;
            params.height = Math.round(48 * density);
            params.setMargins(margin, margin, margin, margin);
            linesView.addView(view, params);
        }
    }

    private View createLineView(VehicleEntity vehicle) {
        String type = ApiInput.getVehicleType(vehicle.getType());
        int colorId = ArrivalsWidgetRenderer.getColorId(type, vehicle.getNumber());
        int iconId = ArrivalsWidgetRenderer.getIconId(type);

        View view = getLayoutInflater().inflate(R.layout.activity_arrivals_widget_line, linesView, false);
        TextView numberView = (TextView) view.findViewById(R.id.arrivals_widget_setup_line_number);
        numberView.setText(vehicle.getNumber());
        numberView.setTextColor(getColor(colorId));
        ImageView iconView = (ImageView) view.findViewById(R.id.arrivals_widget_setup_line_icon);
        iconView.setVisibility(iconId == 0 ? View.GONE : View.VISIBLE);
        if (iconId != 0) {
            iconView.setImageResource(iconId);
            iconView.setColorFilter(getColor(colorId));
            iconView.setContentDescription(getString(getTypeNameId(type)));
        }

        view.setBackground(createLineBackground(vehicle == line,
                ArrivalsWidgetRenderer.getTintId(type, vehicle.getNumber()), colorId));
        view.setSelected(vehicle == line);
        view.setOnClickListener(createLineListener(vehicle));
        return view;
    }

    private static int getTypeNameId(String type) {
        switch (type) {
            case ApiInput.TYPE_BUS:
                return R.string.sch_search_tab_bus;
            case ApiInput.TYPE_TROLLEY:
                return R.string.sch_search_tab_trolley;
            default:
                return R.string.sch_search_tab_tram;
        }
    }

    private View.OnClickListener createLineListener(final VehicleEntity chosenLine) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                line = chosenLine;
                showLines();
            }
        };
    }

    private Drawable createLineBackground(boolean isSelected, int tintId, int colorId) {
        return createBackground(this, isSelected ? tintId : R.color.arrivals_widget_tile,
                isSelected ? colorId : 0, 14, 14);
    }

    /**
     * Create a rounded background, which shows when it is touched
     *
     * @param strokeId     the color of the border or 0 if there isn't one
     * @param topRadius    the radius of the top corners in dp
     * @param bottomRadius the radius of the bottom corners in dp
     */
    static Drawable createBackground(Context context, int colorId, int strokeId, int topRadius,
                                     int bottomRadius) {
        float density = context.getResources().getDisplayMetrics().density;
        float top = topRadius * density;
        float bottom = bottomRadius * density;

        GradientDrawable shape = new GradientDrawable();
        shape.setColor(context.getColor(colorId));
        shape.setCornerRadii(new float[]{top, top, top, top, bottom, bottom, bottom, bottom});
        if (strokeId != 0) {
            shape.setStroke(Math.round(2 * density), context.getColor(strokeId));
        }

        return new RippleDrawable(ColorStateList.valueOf(0x22808080), shape, null);
    }

    private void save() {
        ArrivalsWidget.getSettings(this).edit()
                .putString(ArrivalsWidget.KEY_STOP + widgetId, stop.number)
                .putString(ArrivalsWidget.KEY_LINE + widgetId, line == null ? null : line.getNumber())
                .putString(ArrivalsWidget.KEY_TYPE + widgetId,
                        line == null ? null : ApiInput.getVehicleType(line.getType()))
                .apply();
        sendBroadcast(ArrivalsWidget.createUpdateIntent(this, widgetId));

        setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId));
        finish();
    }

}
