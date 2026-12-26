package bg.znestorov.sofbus24.automation;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.RemoteViews;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.main.R;

/**
 * A home screen widget with the next arrivals at one stop. It is updated by the system on
 * every 30 minutes and when the user taps on the refresh button.
 */
public class ArrivalsWidget extends AppWidgetProvider {

    static final String KEY_STOP = "stop_";
    static final String KEY_LINE = "line_";

    private static final int LINES_LIMIT = 4;

    /**
     * The height of the title and 4 rows
     */
    private static final int ROWS_MIN_HEIGHT_DP = 170;

    /**
     * The height of the title and the tiles, in which the time is below the minutes
     */
    private static final int TILES_MIN_HEIGHT_DP = 125;

    /**
     * Get the chosen stops and lines. The id of the widget is added to the keys.
     */
    static SharedPreferences getSettings(Context context) {
        return context.getSharedPreferences("arrivals_widget", Context.MODE_PRIVATE);
    }

    static Intent createUpdateIntent(Context context, int widgetId) {
        return new Intent(context, ArrivalsWidget.class)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, new int[]{widgetId});
    }

    @Override
    public void onUpdate(final Context context, final AppWidgetManager manager, final int[] widgetIds) {
        final PendingResult pendingResult = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    for (int widgetId : widgetIds) {
                        String stop = getSettings(context).getString(KEY_STOP + widgetId, null);
                        String line = getSettings(context).getString(KEY_LINE + widgetId, null);

                        // The widget may be updated before the stop is chosen
                        if (stop != null) {
                            RemoteViews views = createViews(context, widgetId, stop, line);
                            selectLayout(context, views, manager.getAppWidgetOptions(widgetId));
                            manager.updateAppWidget(widgetId, views);
                        }
                    }
                } finally {
                    pendingResult.finish();
                }
            }
        }).start();
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int widgetId,
                                          Bundle options) {
        // Both layouts are already filled, so there is no need to load the arrivals again
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.arrivals_widget);
        selectLayout(context, views, options);
        manager.partiallyUpdateAppWidget(widgetId, views);
    }

    @Override
    public void onDeleted(Context context, int[] widgetIds) {
        SharedPreferences.Editor editor = getSettings(context).edit();
        for (int widgetId : widgetIds) {
            editor.remove(KEY_STOP + widgetId).remove(KEY_LINE + widgetId);
        }
        editor.apply();
    }

    private static RemoteViews createViews(Context context, int widgetId, String stop, String line) {
        AutomationApi api = new AutomationApi(context);
        ApiResult<StationEntity> station = api.getStation(stop, line);
        ApiResult<Arrival> arrivals = api.getArrivals(stop, line, null, null);

        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.arrivals_widget);
        views.setTextViewText(R.id.arrivals_widget_stop, station.getStatus() == ApiStatus.OK
                ? String.format("%s (%s)", station.getRows().get(0).getName(),
                station.getRows().get(0).getNumber()) : stop);
        views.setTextViewText(R.id.arrivals_widget_refresh,
                new SimpleDateFormat("HH:mm", Locale.ENGLISH).format(new Date()));
        views.setTextViewText(R.id.arrivals_widget_text, arrivals.getMessage());
        views.setViewVisibility(R.id.arrivals_widget_text,
                arrivals.getStatus() == ApiStatus.OK ? View.GONE : View.VISIBLE);

        views.removeAllViews(R.id.arrivals_widget_rows);
        views.removeAllViews(R.id.arrivals_widget_tiles);
        views.removeAllViews(R.id.arrivals_widget_small_tiles);
        for (List<Arrival> vehicles : getLines(arrivals.getRows())) {
            views.addView(R.id.arrivals_widget_rows,
                    createArrivalView(context, R.layout.arrivals_widget_row, vehicles, 2));
            views.addView(R.id.arrivals_widget_tiles,
                    createArrivalView(context, R.layout.arrivals_widget_tile, vehicles, 2));
            views.addView(R.id.arrivals_widget_small_tiles,
                    createArrivalView(context, R.layout.arrivals_widget_small_tile, vehicles, 1));
        }

        Uri.Builder link = Uri.parse("sofbus24://stop/" + stop).buildUpon();
        if (line != null) {
            link.appendQueryParameter("line", line);
        }
        Intent openIntent = new Intent(Intent.ACTION_VIEW, link.build())
                .setPackage(context.getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        views.setOnClickPendingIntent(android.R.id.background,
                PendingIntent.getActivity(context, widgetId, openIntent, flags));
        views.setOnClickPendingIntent(R.id.arrivals_widget_refresh, PendingIntent.getBroadcast(
                context, widgetId, createUpdateIntent(context, widgetId), flags));

        return views;
    }

    /**
     * Show the arrivals as rows if there is enough height and as tiles if there isn't
     */
    private static void selectLayout(Context context, RemoteViews views, Bundle options) {
        // The maximum height is the one in portrait orientation
        boolean isPortrait = context.getResources().getConfiguration().orientation
                != Configuration.ORIENTATION_LANDSCAPE;
        int height = options.getInt(isPortrait ? AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT
                : AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT);

        // Some launchers don't set the height
        boolean isTall = height == 0 || height >= ROWS_MIN_HEIGHT_DP;
        boolean isSmall = !isTall && height < TILES_MIN_HEIGHT_DP;
        views.setViewVisibility(R.id.arrivals_widget_rows, isTall ? View.VISIBLE : View.GONE);
        views.setViewVisibility(R.id.arrivals_widget_tiles,
                isTall || isSmall ? View.GONE : View.VISIBLE);
        views.setViewVisibility(R.id.arrivals_widget_small_tiles,
                isSmall ? View.VISIBLE : View.GONE);

        float density = context.getResources().getDisplayMetrics().density;
        int horizontal = Math.round(14 * density);
        int vertical = Math.round((isSmall ? 5 : 10) * density);
        views.setViewPadding(android.R.id.background, horizontal, vertical, horizontal, vertical);
    }

    /**
     * Group the vehicles by line and direction, starting from the line that comes first
     */
    private static List<List<Arrival>> getLines(List<Arrival> arrivals) {
        Map<String, List<Arrival>> lines = new LinkedHashMap<>();
        for (Arrival arrival : arrivals) {
            String key = arrival.getType() + "|" + arrival.getLine() + "|" + arrival.getDirection();
            if (!lines.containsKey(key)) {
                lines.put(key, new ArrayList<Arrival>());
            }
            lines.get(key).add(arrival);
        }

        List<List<Arrival>> result = new ArrayList<>(lines.values());
        return result.subList(0, Math.min(LINES_LIMIT, result.size()));
    }

    /**
     * Fill a row or a tile (it is the same, but without the direction)
     *
     * @param vehicles   the vehicles of a line, starting from the soonest one
     * @param laterLimit the maximum number of vehicles after the first one
     */
    private static RemoteViews createArrivalView(Context context, int layoutId,
                                                 List<Arrival> vehicles, int laterLimit) {
        Arrival arrival = vehicles.get(0);
        StringBuilder later = new StringBuilder();
        for (int i = 1; i <= laterLimit && i < vehicles.size(); i++) {
            later.append(i == 1 ? "" : ", ").append(vehicles.get(i).getMinutes());
        }

        // There is no space for 3 digits in the lowest widget, but the time is shown too
        int firstMinutes = layoutId == R.layout.arrivals_widget_small_tile
                ? Math.min(99, arrival.getMinutes()) : arrival.getMinutes();

        // The language of the application may differ from the system one
        SpannableString minutes = new SpannableString(firstMinutes
                + new AppAutomationSource(context).getText(R.string.app_remaining_minutes));
        int digits = String.valueOf(firstMinutes).length();
        minutes.setSpan(new RelativeSizeSpan(1.7f), 0, digits, 0);
        minutes.setSpan(new StyleSpan(Typeface.BOLD), 0, digits, 0);

        int color = context.getColor(getColorId(arrival));
        RemoteViews views = new RemoteViews(context.getPackageName(), layoutId);
        views.setInt(R.id.arrivals_widget_badge, "setColorFilter", color);
        views.setTextColor(R.id.arrivals_widget_line,
                Color.luminance(color) > 0.4 ? Color.BLACK : Color.WHITE);
        views.setTextViewText(R.id.arrivals_widget_line, arrival.getLine());
        // The hour is clear if the vehicle comes in less than an hour, so ":52" is enough
        SpannableString time = new SpannableString(arrival.getMinutes() < 60
                ? arrival.getTime().substring(2) : arrival.getTime());
        if (arrival.getMinutes() >= 60) {
            time.setSpan(new RelativeSizeSpan(0.8f), 0, time.length(), 0);
        }
        views.setTextViewText(R.id.arrivals_widget_time, time);
        views.setTextViewText(R.id.arrivals_widget_minutes, minutes);
        views.setTextViewText(R.id.arrivals_widget_later, later.toString());
        if (layoutId == R.layout.arrivals_widget_row) {
            views.setTextViewText(R.id.arrivals_widget_direction, arrival.getDirection());
        }

        return views;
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

}
