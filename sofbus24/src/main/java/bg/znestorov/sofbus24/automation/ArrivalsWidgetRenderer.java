package bg.znestorov.sofbus24.automation;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.text.SpannableString;
import android.text.style.RelativeSizeSpan;
import android.text.style.TypefaceSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import bg.znestorov.sofbus24.main.R;
import bg.znestorov.sofbus24.utils.Constants;

/**
 * Draws the arrivals widget. The layout depends on the size of the widget and on the type of
 * the time, which is chosen in the settings of the application. All sizes are in dp.
 */
class ArrivalsWidgetRenderer {

    private static final int DEFAULT_WIDTH = 280;
    private static final int DEFAULT_HEIGHT = 233;

    /**
     * A vehicle, which is late, is shown for a minute more
     */
    private static final long LATE_MS = TimeUnit.MINUTES.toMillis(1);

    /**
     * The width of a digit compared to the size of the text
     */
    private static final float DIGIT_WIDTH = 0.57f;
    private static final float SMALL_TEXT_DIGIT_WIDTH = 6.8f;

    /**
     * The width of the minutes and the next vehicles in a wide tile
     */
    private static final int MAX_MINUTES_WIDTH = 72;

    private final Context context;
    private final AppAutomationSource source;
    private final ArrivalsWidgetData data;
    private final long now;
    private final List<List<Arrival>> lines;
    private final Set<String> repeatedLines = new HashSet<>();

    private final int width;
    private final int height;
    private final boolean isNarrow;
    private final boolean isArrivalTime;
    private final boolean isBothTimes;
    private final boolean hasDirections;

    private int layoutId;
    private int columns;
    private int rows;

    ArrivalsWidgetRenderer(Context context, ArrivalsWidgetData data, boolean areDirectionsChosen,
                           Bundle options) {
        this.context = context;
        // The language of the application may differ from the system one
        this.source = new AppAutomationSource(context);
        this.data = data;
        this.now = System.currentTimeMillis();

        String timeType = PreferenceManager.getDefaultSharedPreferences(context).getString(
                Constants.PREFERENCE_KEY_TIME_TYPE, Constants.PREFERENCE_DEFAULT_VALUE_TIME_TYPE);
        this.isArrivalTime = Constants.PREFERENCE_DEFAULT_VALUE_TIME_TYPE_ARRIVAL.equals(timeType);
        this.isBothTimes = !isArrivalTime
                && !Constants.PREFERENCE_DEFAULT_VALUE_TIME_TYPE.equals(timeType);

        // The narrowest and highest size is the one in portrait orientation
        Configuration configuration = context.getResources().getConfiguration();
        boolean isPortrait = configuration.orientation != Configuration.ORIENTATION_LANDSCAPE;
        int optionsWidth = options.getInt(isPortrait ? AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH
                : AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH);
        int optionsHeight = options.getInt(isPortrait ? AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT
                : AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT);

        // Some launchers don't set the size. A larger text needs more space.
        float fontScale = Math.max(1, configuration.fontScale);
        this.width = (int) ((optionsWidth == 0 ? DEFAULT_WIDTH : optionsWidth) / fontScale);
        this.height = (int) ((optionsHeight == 0 ? DEFAULT_HEIGHT : optionsHeight) / fontScale);
        this.isNarrow = width < 150;

        boolean areDirectionsShown = areDirectionsChosen && height >= 200 && !isNarrow;
        this.lines = getLines(areDirectionsShown);
        this.hasDirections = areDirectionsShown || !repeatedLines.isEmpty();

        selectLayout();
    }

    boolean isEmpty() {
        return lines.isEmpty();
    }

    RemoteViews createViews(int widgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.arrivals_widget);
        boolean isSmall = isNarrow || height < 130;
        setPadding(views, android.R.id.background, isSmall ? 9 : 5, isSmall ? 6 : 5);
        setPadding(views, R.id.arrivals_widget_header, isSmall ? 3 : 9, 0);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        views.setOnClickPendingIntent(android.R.id.background,
                PendingIntent.getActivity(context, widgetId, createOpenIntent(), flags));

        // The views may be applied on the old ones, so they should be removed
        views.removeAllViews(R.id.arrivals_widget_header);
        if (height >= (isNarrow ? 115 : 68)) {
            RemoteViews header = createHeader();
            header.setOnClickPendingIntent(R.id.arrivals_widget_refresh, PendingIntent.getBroadcast(
                    context, widgetId, ArrivalsWidget.createUpdateIntent(context, widgetId), flags));
            views.addView(R.id.arrivals_widget_header, header);
        }

        views.setTextViewText(R.id.arrivals_widget_text, data.message);
        views.setViewVisibility(R.id.arrivals_widget_text,
                data.message == null ? View.GONE : View.VISIBLE);
        views.setViewVisibility(R.id.arrivals_widget_rows,
                data.message == null ? View.VISIBLE : View.GONE);

        views.removeAllViews(R.id.arrivals_widget_rows);
        for (int row = 0; row < rows && !isEmpty(); row++) {
            RemoteViews rowViews = new RemoteViews(context.getPackageName(), R.layout.arrivals_widget_row);
            for (int i = row * columns; i < (row + 1) * columns; i++) {
                // The missing lines take space too, so all items have the same size
                RemoteViews item = i < lines.size() ? createItem(lines.get(i), i == 0)
                        : new RemoteViews(context.getPackageName(), layoutId);
                item.setViewVisibility(R.id.arrivals_widget_item,
                        i < lines.size() ? View.VISIBLE : View.INVISIBLE);
                rowViews.addView(R.id.arrivals_widget_row, item);
            }
            views.addView(R.id.arrivals_widget_rows, rowViews);
        }

        return views;
    }

    /**
     * Group the vehicles by line, starting from the line that comes first. The trains in both
     * directions stop at the same metro station, so they are always separated. The directions of
     * the other vehicles differ only by their last stop.
     */
    private List<List<Arrival>> getLines(boolean areDirectionsShown) {
        Map<String, List<Arrival>> groups = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (Arrival arrival : data.arrivals) {
            if (arrival.getEpochMs() < now - LATE_MS) {
                continue;
            }

            boolean isSeparated = areDirectionsShown || ApiInput.TYPE_METRO.equals(arrival.getType());
            String key = getName(arrival) + (isSeparated ? "|" + arrival.getDirection() : "");
            if (!groups.containsKey(key)) {
                groups.put(key, new ArrayList<Arrival>());
                if (!names.add(getName(arrival))) {
                    repeatedLines.add(getName(arrival));
                }
            }
            groups.get(key).add(arrival);
        }

        return new ArrayList<>(groups.values());
    }

    private static String getName(Arrival arrival) {
        return arrival.getType() + "|" + arrival.getLine();
    }

    private void selectLayout() {
        // The height without the title and the padding
        int bodyHeight = height - 35;
        boolean isList = false;
        if (isNarrow) {
            layoutId = R.layout.arrivals_widget_line;
            columns = 1;
            rows = height < 115 ? (height - 12) / 31 : (height - 41) / 36;
            isList = true;
        } else if (height < 130) {
            layoutId = R.layout.arrivals_widget_cell;
            columns = width < 250 ? 2 : width < 330 ? 3 : 4;
            rows = bodyHeight / 36;
        } else if (hasDirections) {
            layoutId = R.layout.arrivals_widget_direction;
            columns = width >= 250 && height < 200 ? 2 : 1;
            rows = bodyHeight / 46;
            isList = true;
        } else if (isArrivalTime) {
            layoutId = R.layout.arrivals_widget_time_tile;
            columns = width < 250 ? 1 : 2;
            rows = bodyHeight / (columns == 1 ? 38 : 49);
        } else {
            layoutId = R.layout.arrivals_widget_tile;
            columns = Math.min(5, (width - 10) / 66);
            rows = bodyHeight / 95;
        }
        rows = Math.max(1, rows);

        // The tiles are larger if there are less lines
        if (!isList && !isEmpty()) {
            rows = Math.min(rows, lines.size());
            columns = Math.min(columns, (lines.size() + rows - 1) / rows);
        }
    }

    private Intent createOpenIntent() {
        Uri.Builder link = Uri.parse("sofbus24://stop/" + data.stop).buildUpon();
        if (data.line != null) {
            link.appendQueryParameter("line", data.line);
        }

        return new Intent(Intent.ACTION_VIEW, link.build()).setPackage(context.getPackageName());
    }

    private RemoteViews createHeader() {
        String updatedAt = new SimpleDateFormat("HH:mm", Locale.ENGLISH).format(new Date(data.updatedAt));
        RemoteViews views = new RemoteViews(context.getPackageName(), isNarrow
                ? R.layout.arrivals_widget_header_narrow : R.layout.arrivals_widget_header);
        views.setTextViewText(R.id.arrivals_widget_stop,
                data.stopName.isEmpty() ? data.stop : data.stopName);
        if (isNarrow) {
            // There is no space for the long numbers of the metro stations
            views.setTextViewText(R.id.arrivals_widget_stop_number,
                    (data.stop.length() > 4 ? "" : data.stop + " · ") + updatedAt);
        } else {
            views.setTextViewText(R.id.arrivals_widget_stop_number, data.stop);
            views.setViewVisibility(R.id.arrivals_widget_stop_number,
                    width < 200 || data.stopName.isEmpty() ? View.GONE : View.VISIBLE);
            views.setTextViewText(R.id.arrivals_widget_refresh, updatedAt);
        }
        views.setContentDescription(R.id.arrivals_widget_refresh,
                source.getText(R.string.action_vb_time_refresh) + ", " + updatedAt);

        return views;
    }

    /**
     * Fill the item of a line. All layouts have the same views, but some don't have a direction.
     *
     * @param vehicles the vehicles of the line, starting from the soonest one
     */
    private RemoteViews createItem(List<Arrival> vehicles, boolean isFirst) {
        Arrival arrival = vehicles.get(0);
        int minutes = getMinutes(arrival);
        boolean isTile = layoutId == R.layout.arrivals_widget_tile;
        boolean isCell = layoutId == R.layout.arrivals_widget_cell;
        boolean isLine = layoutId == R.layout.arrivals_widget_line;
        boolean isTimeTile = layoutId == R.layout.arrivals_widget_time_tile;
        boolean isDirection = layoutId == R.layout.arrivals_widget_direction;

        float size;
        int laterWidth;
        int laterLimit = 2;
        if (isTile) {
            laterWidth = (width - 10) / columns - 18;
            size = getTileTextSize(minutes, laterWidth);
        } else if (isTimeTile) {
            size = width < 330 ? 27 : 32;
            laterWidth = (width - 10) / columns - 28 - (int) (size * 2.2f);
        } else if (isDirection) {
            size = isArrivalTime ? 23 : minutes > 99 ? 19 : 26;
            laterWidth = (width - 10) / columns - 120;
        } else {
            size = isArrivalTime ? (isLine ? 17 : 18) : minutes > 99 ? 17 : isLine ? 21 : 20;
            laterWidth = (width - 18) / columns - (isArrivalTime ? 53 : 43);
            laterLimit = 1;
        }

        // There is a place only for one of them next to the minutes
        boolean isMetro = ApiInput.TYPE_METRO.equals(arrival.getType());
        String later;
        if (isTile) {
            int digits = String.valueOf(minutes).length();
            later = getSideMinutes(vehicles, Math.min(MAX_MINUTES_WIDTH, laterWidth) - digits * DIGIT_WIDTH * size - 3);
        } else if (isCell && isMetro) {
            later = arrival.getDirection();
        } else if (isLine && (isArrivalTime || isBothTimes)) {
            later = "";
        } else if (isArrivalTime) {
            later = getLater(vehicles, true, laterLimit, laterWidth);
        } else if (isBothTimes) {
            later = getLater(vehicles, true, 1, laterWidth - 20);
        } else {
            later = getLater(vehicles, false, laterLimit, laterWidth);
        }

        RemoteViews views = new RemoteViews(context.getPackageName(), layoutId);
        int colorId = getColorId(arrival);
        setColor(views, R.id.arrivals_widget_background, "setColorFilter",
                isFirst ? getTintId(arrival) : R.color.arrivals_widget_tile);
        setColor(views, R.id.arrivals_widget_line, "setTextColor", colorId);
        views.setTextViewText(R.id.arrivals_widget_line, arrival.getLine());

        int iconId = getIconId(arrival);
        boolean hasIcon = iconId != 0 && !isLine && !(isCell && (width < 250 || isArrivalTime));
        views.setViewVisibility(R.id.arrivals_widget_icon, hasIcon ? View.VISIBLE : View.GONE);
        if (hasIcon) {
            views.setImageViewResource(R.id.arrivals_widget_icon, iconId);
            setColor(views, R.id.arrivals_widget_icon, "setColorFilter", colorId);
        }

        views.setTextViewText(R.id.arrivals_widget_minutes, isArrivalTime
                ? createTimeText(arrival.getTime()) : String.valueOf(minutes));
        if (!isArrivalTime) {
            views.setContentDescription(R.id.arrivals_widget_minutes,
                    minutes + source.getText(R.string.app_remaining_minutes));
        }
        views.setTextViewTextSize(R.id.arrivals_widget_minutes, TypedValue.COMPLEX_UNIT_DIP, size);
        views.setTextViewText(R.id.arrivals_widget_time, arrival.getTime().substring(2));
        views.setViewVisibility(R.id.arrivals_widget_time,
                isBothTimes && !(isCell && isMetro) ? View.VISIBLE : View.GONE);
        views.setTextViewText(R.id.arrivals_widget_later, later);
        if (isTile) {
            // Keep the next vehicles near the minutes if the tile is wide
            float density = context.getResources().getDisplayMetrics().density;
            views.setViewPadding(R.id.arrivals_widget_later, 0, 0,
                    Math.round(Math.max(0, laterWidth - MAX_MINUTES_WIDTH) * density), 0);
            views.setTextViewText(R.id.arrivals_widget_next_time,
                    getLater(vehicles, true, 2, laterWidth - 20));
            views.setViewVisibility(R.id.arrivals_widget_next_time,
                    isBothTimes ? View.VISIBLE : View.GONE);
        }
        if (isDirection || isLine) {
            views.setTextViewText(R.id.arrivals_widget_direction, arrival.getDirection());
            views.setViewVisibility(R.id.arrivals_widget_direction,
                    isDirection || isMetro ? View.VISIBLE : View.GONE);
        }
        if (isDirection || isCell || isTimeTile) {
            views.setViewVisibility(R.id.arrivals_widget_later,
                    later.isEmpty() ? View.GONE : View.VISIBLE);
        }

        return views;
    }

    /**
     * Get the largest size of the minutes, with which everything fits in a tile. It is the same
     * for one and two digits, so the tiles look the same.
     */
    private float getTileTextSize(int minutes, int contentWidth) {
        // The line and the padding take 28dp and the exact time 14dp more
        float contentHeight = (height - 35f) / rows - 28 - (isBothTimes ? 14 : 0);
        float digits = Math.max(2, String.valueOf(minutes).length()) * DIGIT_WIDTH;

        return Math.min(32, Math.min(contentHeight / 1.17f,
                (contentWidth - 2 * SMALL_TEXT_DIGIT_WIDTH - 4) / digits));
    }

    /**
     * Get the minutes of the next two vehicles, one below the other
     */
    private String getSideMinutes(List<Arrival> vehicles, float maxWidth) {
        boolean isNarrowSide = maxWidth < 3 * SMALL_TEXT_DIGIT_WIDTH;
        int previous = getMinutes(vehicles.get(0));
        StringBuilder side = new StringBuilder();
        for (int i = 1; i <= 2 && i < vehicles.size(); i++) {
            // Show 99 only once if there is no space for a third digit
            if (isNarrowSide && previous >= 99) {
                break;
            }
            previous = getMinutes(vehicles.get(i));
            side.append(i == 1 ? "" : "\n").append(isNarrowSide ? Math.min(99, previous) : previous);
        }

        return side.toString();
    }

    private int getMinutes(Arrival arrival) {
        return (int) Math.max(0, Math.ceil((arrival.getEpochMs() - now) / 60000.0));
    }

    /**
     * Get the vehicles after the first one, for which there is enough space
     */
    private String getLater(List<Arrival> vehicles, boolean isTime, int limit, int maxWidth) {
        String later = "";
        for (int i = 1; i <= limit && i < vehicles.size(); i++) {
            String text = isTime ? getShortTime(vehicles.get(i - 1), vehicles.get(i))
                    : String.valueOf(getMinutes(vehicles.get(i)));
            String longer = later.isEmpty() ? text : later + (isTime ? " " : ", ") + text;
            // The punctuation is two times narrower than the digits
            int digits = longer.replaceAll("[^0-9]", "").length();
            if ((digits + (longer.length() - digits) / 2f) * SMALL_TEXT_DIGIT_WIDTH > maxWidth) {
                break;
            }
            later = longer;
        }

        return later;
    }

    /**
     * Get only the minutes (":03"), because the hour is clear from the previous vehicle. It isn't
     * if the next one is after more than an hour.
     */
    private static String getShortTime(Arrival previous, Arrival arrival) {
        boolean isClear = arrival.getEpochMs() - previous.getEpochMs() < TimeUnit.HOURS.toMillis(1);
        return isClear ? arrival.getTime().substring(2) : arrival.getTime();
    }

    private static CharSequence createTimeText(String time) {
        SpannableString text = new SpannableString(time);
        text.setSpan(new RelativeSizeSpan(0.68f), 0, 2, 0);
        text.setSpan(new TypefaceSpan("sans-serif"), 0, 2, 0);
        return text;
    }

    private void setPadding(RemoteViews views, int viewId, int horizontal, int vertical) {
        float density = context.getResources().getDisplayMetrics().density;
        int horizontalPx = Math.round(horizontal * density);
        int verticalPx = Math.round(vertical * density);
        views.setViewPadding(viewId, horizontalPx, verticalPx, horizontalPx, verticalPx);
    }

    /**
     * On Android 12+ the launcher changes the color itself when the dark mode is turned on
     */
    private void setColor(RemoteViews views, int viewId, String method, int colorId) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColor(viewId, method, colorId);
        } else {
            views.setInt(viewId, method, context.getColor(colorId));
        }
    }

    private static int getIconId(Arrival arrival) {
        switch (arrival.getType()) {
            case ApiInput.TYPE_BUS:
                return R.drawable.arrivals_widget_bus;
            case ApiInput.TYPE_TROLLEY:
                return R.drawable.arrivals_widget_trolley;
            case ApiInput.TYPE_TRAM:
                return R.drawable.arrivals_widget_tram;
            default:
                return 0;
        }
    }

    private static int getColorId(Arrival arrival) {
        switch (arrival.getType()) {
            case ApiInput.TYPE_BUS:
                return R.color.arrivals_widget_bus;
            case ApiInput.TYPE_TROLLEY:
                return R.color.arrivals_widget_trolley;
            case ApiInput.TYPE_TRAM:
                return R.color.arrivals_widget_tram;
            default:
                String line = arrival.getLine();
                return line.endsWith("1") ? R.color.arrivals_widget_metro_1
                        : line.endsWith("2") ? R.color.arrivals_widget_metro_2
                        : line.endsWith("3") ? R.color.arrivals_widget_metro_3
                        : R.color.arrivals_widget_metro_4;
        }
    }

    /**
     * Get the background of the first line
     */
    private static int getTintId(Arrival arrival) {
        switch (arrival.getType()) {
            case ApiInput.TYPE_BUS:
                return R.color.arrivals_widget_bus_tint;
            case ApiInput.TYPE_TROLLEY:
                return R.color.arrivals_widget_trolley_tint;
            case ApiInput.TYPE_TRAM:
                return R.color.arrivals_widget_tram_tint;
            default:
                String line = arrival.getLine();
                return line.endsWith("1") ? R.color.arrivals_widget_metro_1_tint
                        : line.endsWith("2") ? R.color.arrivals_widget_metro_2_tint
                        : line.endsWith("3") ? R.color.arrivals_widget_metro_3_tint
                        : R.color.arrivals_widget_metro_4_tint;
        }
    }

}
