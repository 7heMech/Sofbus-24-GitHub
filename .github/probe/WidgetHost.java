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
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;

/**
 * A minimal launcher: binds the widget of Sofbus 24, opens its settings and shows it. A tap
 * on the background changes its height - 200dp, 90dp, 150dp. With "--ez delete true" all widgets are deleted.
 */
public class WidgetHost extends Activity {

    private AppWidgetHost host;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        host = new AppWidgetHost(this, 1);
        if (getIntent().getBooleanExtra("delete", false)) {
            host.deleteHost();
            finish();
            return;
        }

        int id = host.allocateAppWidgetId();
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        ComponentName provider = new ComponentName("bg.znestorov.sofbus24.main",
                "bg.znestorov.sofbus24.automation.ArrivalsWidget");
        Log.i("WidgetHost", "bound=" + manager.bindAppWidgetIdIfAllowed(id, provider));
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);

        float density = getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF4A7A9C);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams((int) (300 * density), (int) (200 * density));
        params.topMargin = (int) (110 * density);
        params.leftMargin = (int) (10 * density);
        AppWidgetHostView view = host.createView(getApplicationContext(), id, info);
        root.addView(view, params);
        root.setOnClickListener(new View.OnClickListener() {
            private int height = 200;

            @Override
            public void onClick(View v) {
                height = height == 200 ? 90 : height == 90 ? 150 : 200;
                params.height = (int) (height * density);
                view.setLayoutParams(params);
                view.updateAppWidgetSize(null, 300, height, 300, height);
            }
        });
        setContentView(root);
        host.startListening();

        Bundle options = Build.VERSION.SDK_INT < 34 ? null : ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle();
        host.startAppWidgetConfigureActivityForResult(this, id, 0, 7, options);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        Log.i("WidgetHost", "configured=" + result);
    }
}
