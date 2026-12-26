package bg.znestorov.sofbus24.automation.tasker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import bg.znestorov.sofbus24.automation.ArrivalsResult;
import bg.znestorov.sofbus24.automation.AutomationStatus;
import bg.znestorov.sofbus24.automation.AutomationTextFormatter;
import bg.znestorov.sofbus24.automation.Sofbus24AutomationEngine;
import bg.znestorov.sofbus24.utils.LanguageChange;

/**
 * Locale / Tasker / MacroDroid / Automate FIRE_SETTING BroadcastReceiver.
 * Uses {@link #goAsync()} with a strict broadcast deadline so it works with the screen off
 * and when Sofbus 24 is not running, without starting background services or hitting ANRs.
 */
public class TaskerFireReceiver extends BroadcastReceiver {

    private static final ExecutorService RECEIVER_EXECUTOR = Executors.newFixedThreadPool(
            2,
            new ThreadFactory() {
                private final AtomicInteger counter = new AtomicInteger(1);

                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "sofbus24-tasker-fire-" + counter.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            });

    @Override
    public void onReceive(final Context context, final Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!TaskerProtocol.ACTION_FIRE_SETTING.equals(intent.getAction())) {
            return;
        }

        final Context appContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        final boolean ordered = isOrderedBroadcast();
        final PendingResult pendingResult = goAsync();

        RECEIVER_EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                int resultCode = TaskerProtocol.RESULT_CODE_FAILED;
                Bundle varsBundle = new Bundle();
                try {
                    Bundle config = intent.getBundleExtra(TaskerProtocol.EXTRA_BUNDLE);
                    String stop = trimToNull(config != null ? config.getString(TaskerProtocol.KEY_STOP) : null);
                    String line = trimToNull(config != null ? config.getString(TaskerProtocol.KEY_LINE) : null);
                    String type = trimToNull(config != null ? config.getString(TaskerProtocol.KEY_TYPE) : null);
                    String limit = trimToNull(config != null ? config.getString(TaskerProtocol.KEY_LIMIT) : null);

                    Sofbus24AutomationEngine engine = Sofbus24AutomationEngine.create(appContext);
                    ArrivalsResult result = engine.getArrivals(
                            stop, line, type, limit,
                            Sofbus24AutomationEngine.BROADCAST_DEADLINE_MS);

                    varsBundle = TaskerProtocol.buildVariablesBundle(result);
                    resultCode = result.isFailure()
                            ? TaskerProtocol.RESULT_CODE_FAILED
                            : TaskerProtocol.RESULT_CODE_OK;
                } catch (Throwable t) {
                    String language = LanguageChange.getUserLocale(appContext);
                    String msg = AutomationTextFormatter.badRequestMessage(t.getMessage(), language);
                    varsBundle = new Bundle();
                    varsBundle.putString(TaskerProtocol.VAR_STATUS, AutomationStatus.BAD_REQUEST);
                    varsBundle.putString(TaskerProtocol.VAR_MESSAGE, msg);
                    varsBundle.putString(TaskerProtocol.VAR_COUNT, "0");
                    varsBundle.putString(TaskerProtocol.VAR_TEXT, msg);
                    varsBundle.putString(TaskerProtocol.VAR_ERRMSG, msg);
                    resultCode = TaskerProtocol.RESULT_CODE_FAILED;
                } finally {
                    try {
                        if (ordered) {
                            Bundle resultExtras = pendingResult.getResultExtras(true);
                            if (resultExtras == null) {
                                resultExtras = new Bundle();
                            }
                            resultExtras.putBundle(TaskerProtocol.EXTRA_VARIABLES_BUNDLE, varsBundle);
                            pendingResult.setResultCode(resultCode);
                            pendingResult.setResultExtras(resultExtras);
                        } else {
                            TaskerProtocol.signalFinish(appContext, intent, resultCode, varsBundle);
                        }
                    } finally {
                        pendingResult.finish();
                    }
                }
            }
        });
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
