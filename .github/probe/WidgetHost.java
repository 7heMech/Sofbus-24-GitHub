package probe.app;

import android.app.Activity;
import android.app.ActivityOptions;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Chronometer;
import android.widget.FrameLayout;

/**
 * A minimal launcher: binds the widget of Sofbus 24, opens its settings and shows it. The size
 * in dp is changed with "--ei w 280 --ei h 150". With "--ez delete true" all widgets are deleted.
 */
public class WidgetHost extends Activity {

    private AppWidgetHost host;
    private AppWidgetHostView view;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        host = new AppWidgetHost(this, 1);
        if (getIntent().getBooleanExtra("delete", false)) {
            host.deleteHost();
            finish();
            return;
        }
        if (getIntent().getBooleanExtra("countdown", false)) {
            showCountdown();
            return;
        }

        int id = host.allocateAppWidgetId();
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        ComponentName provider = new ComponentName("bg.znestorov.sofbus24.main",
                "bg.znestorov.sofbus24.widget.ArrivalsWidget");
        Log.i("WidgetHost", "bound=" + manager.bindAppWidgetIdIfAllowed(id, provider));
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF4A7A9C);
        view = host.createView(getApplicationContext(), id, info);
        root.addView(view);
        resize(getIntent());
        setContentView(root);
        host.startListening();

        Bundle options = Build.VERSION.SDK_INT < 34 ? null : ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle();
        host.startAppWidgetConfigureActivityForResult(this, id, 0, 7, options);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (view != null && intent.hasExtra("w")) {
            resize(intent);
        } else if (view != null && intent.hasExtra("again")) {
            // The same as a launcher that is created again: the last views of the widget are
            // applied with the current orientation and mode, without asking the application
            FrameLayout root = (FrameLayout) view.getParent();
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
            int id = view.getAppWidgetId();
            root.removeAllViews();
            view = host.createView(getApplicationContext(), id, AppWidgetManager.getInstance(this).getAppWidgetInfo(id));
            root.addView(view, params);
        }
    }

    /**
     * The padding is added to the size, because it is not a part of the widget
     */
    private void resize(Intent intent) {
        int width = intent.getIntExtra("w", 280);
        int height = intent.getIntExtra("h", 233);
        float density = getResources().getDisplayMetrics().density;
        int horizontal = view.getPaddingLeft() + view.getPaddingRight();
        int vertical = view.getPaddingTop() + view.getPaddingBottom();

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                Math.round(width * density) + horizontal, Math.round(height * density) + vertical);
        params.topMargin = Math.round(110 * density) - view.getPaddingTop();
        params.leftMargin = Math.round(10 * density) - view.getPaddingLeft();
        view.setLayoutParams(params);

        int fullWidth = width + Math.round(horizontal / density);
        int fullHeight = height + Math.round(vertical / density);
        // The size in landscape orientation may be different: --ei lw 350 --ei lh 74
        int landscapeWidth = intent.getIntExtra("lw", width) + fullWidth - width;
        int landscapeHeight = intent.getIntExtra("lh", height) + fullHeight - height;
        view.updateAppWidgetSize(null, fullWidth, landscapeHeight, landscapeWidth, fullHeight);
        Bundle options = AppWidgetManager.getInstance(this).getAppWidgetOptions(view.getAppWidgetId());
        Log.i("WidgetHost", "size=" + options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                + "x" + options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT));
    }

    /**
     * Check what the only view for widgets that counts down by itself shows, when 5 minutes
     * are left and when the vehicle has left 10 seconds ago
     */
    private void showCountdown() {
        final Chronometer chronometer = new Chronometer(this);
        chronometer.setTextSize(40);
        chronometer.setCountDown(true);
        chronometer.setBase(SystemClock.elapsedRealtime() + 5 * 60 * 1000 + 500);
        chronometer.start();
        setContentView(chronometer);
        chronometer.postDelayed(new Runnable() {
            @Override
            public void run() {
                Log.i("WidgetHost", "countdown=" + chronometer.getText());
                chronometer.setBase(SystemClock.elapsedRealtime() - 10 * 1000);
                Log.i("WidgetHost", "countdown after=" + chronometer.getText());
            }
        }, 1500);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        Log.i("WidgetHost", "configured=" + result);
    }
}
