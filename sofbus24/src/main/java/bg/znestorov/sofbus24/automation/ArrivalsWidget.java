package bg.znestorov.sofbus24.automation;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;

/**
 * A home screen widget with the next arrivals at one stop. It is updated by the system on
 * every 30 minutes and when the user taps on the refresh button.
 */
public class ArrivalsWidget extends AppWidgetProvider {

    static final String KEY_STOP = "stop_";
    static final String KEY_LINE = "line_";
    static final String KEY_TYPE = "type_";
    private static final String KEY_DATA = "data_";

    /**
     * Get the settings and the arrivals of the widgets. The id of the widget is added to the keys.
     */
    static SharedPreferences getSettings(Context context) {
        return context.getSharedPreferences("arrivals_widget", Context.MODE_PRIVATE);
    }

    static Intent createUpdateIntent(Context context, int widgetId) {
        return new Intent(context, ArrivalsWidget.class)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, new int[]{widgetId});
    }

    /**
     * Draw all widgets again, because a setting of the application is changed
     */
    public static void drawAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        // It is null on the devices without widgets
        if (manager != null) {
            for (int widgetId : manager.getAppWidgetIds(new ComponentName(context, ArrivalsWidget.class))) {
                draw(context, manager, widgetId);
            }
        }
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
                        String type = getSettings(context).getString(KEY_TYPE + widgetId, null);

                        // The widget may be updated before the stop is chosen
                        if (stop != null) {
                            String data = ArrivalsWidgetData.load(context, stop, line, type).toJson();
                            // The widget may be deleted meanwhile
                            if (getSettings(context).contains(KEY_STOP + widgetId)) {
                                getSettings(context).edit().putString(KEY_DATA + widgetId, data).apply();
                                draw(context, manager, widgetId);
                            }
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
        draw(context, manager, widgetId);
    }

    @Override
    public void onDeleted(Context context, int[] widgetIds) {
        SharedPreferences.Editor editor = getSettings(context).edit();
        for (int widgetId : widgetIds) {
            editor.remove(KEY_STOP + widgetId)
                    .remove(KEY_LINE + widgetId)
                    .remove(KEY_TYPE + widgetId)
                    .remove(KEY_DATA + widgetId);
        }
        editor.apply();
    }

    /**
     * Draw the last loaded arrivals
     */
    private static void draw(Context context, AppWidgetManager manager, int widgetId) {
        String json = getSettings(context).getString(KEY_DATA + widgetId, null);
        if (json == null) {
            return;
        }

        ArrivalsWidgetData data = ArrivalsWidgetData.fromJson(json);
        ArrivalsWidgetRenderer renderer = new ArrivalsWidgetRenderer(context, data,
                manager.getAppWidgetOptions(widgetId));
        if (data.message == null && renderer.isEmpty()) {
            // All vehicles have already left
            context.sendBroadcast(createUpdateIntent(context, widgetId));
        } else {
            manager.updateAppWidget(widgetId, renderer.createViews(widgetId));
        }
    }

}
