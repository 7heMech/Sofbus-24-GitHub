package bg.znestorov.sofbus24.automation;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.RemoteViews;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.main.R;

/**
 * A home screen widget with the next arrivals at one stop. It is updated by the system on
 * every 30 minutes and when the user taps on the refresh button.
 */
public class ArrivalsWidget extends AppWidgetProvider {

    static final String KEY_STOP = "stop_";
    static final String KEY_LINE = "line_";

    private static final String ARRIVALS_LIMIT = "4";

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
                            manager.updateAppWidget(widgetId, createViews(context, widgetId, stop, line));
                        }
                    }
                } finally {
                    pendingResult.finish();
                }
            }
        }).start();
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
        ApiResult<Arrival> arrivals = api.getArrivals(stop, line, null, ARRIVALS_LIMIT);

        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.arrivals_widget);
        views.setTextViewText(R.id.arrivals_widget_stop, station.getStatus() == ApiStatus.OK
                ? String.format("%s (%s)", station.getRows().get(0).getName(),
                station.getRows().get(0).getNumber()) : stop);
        views.setTextViewText(R.id.arrivals_widget_refresh,
                new SimpleDateFormat("HH:mm", Locale.ENGLISH).format(new Date()));
        views.setTextViewText(R.id.arrivals_widget_text, arrivals.getStatus() == ApiStatus.OK
                ? getRows(context, arrivals) : arrivals.getMessage());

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
     * Get the arrivals, one per line. The time is also shown, because the minutes are correct
     * only at the moment of the update.
     */
    private static String getRows(Context context, ApiResult<Arrival> arrivals) {
        // The language of the application may differ from the system one
        AppAutomationSource source = new AppAutomationSource(context);

        StringBuilder rows = new StringBuilder();
        for (Arrival arrival : arrivals.getRows()) {
            rows.append(rows.length() == 0 ? "" : "\n").append(source.getText(
                    R.string.arrivals_widget_row, arrival.getLine(), arrival.getDirection(),
                    arrival.getMinutes(), arrival.getTime()));
        }

        return rows.toString();
    }

}
