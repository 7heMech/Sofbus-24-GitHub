package probe.app;

import android.app.Instrumentation;
import android.app.appfunctions.AppFunctionException;
import android.app.appfunctions.AppFunctionManager;
import android.app.appfunctions.ExecuteAppFunctionRequest;
import android.app.appfunctions.ExecuteAppFunctionResponse;
import android.app.appsearch.GenericDocument;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OutcomeReceiver;

import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Another application that uses the API of Sofbus 24, only for the emulator checks:
 * am instrument -w -e mode cursor|fire|function ... probe.app/probe.app.Probe
 */
public class Probe extends Instrumentation {

    private static final String PKG = "bg.znestorov.sofbus24.main";
    private static final String CLS = "bg.znestorov.sofbus24.automation.";
    private Bundle args;

    @Override
    public void onCreate(Bundle args) {
        this.args = args;
        start();
    }

    @Override
    public void onStart() {
        String result;
        try {
            switch (args.getString("mode")) {
                case "cursor": result = cursor(); break;
                case "fire": result = fire(); break;
                default: result = Functions.execute(this, args); break;
            }
        } catch (Throwable e) {
            result = "EXCEPTION " + e;
        }
        Bundle bundle = new Bundle();
        bundle.putString("probe", result);
        finish(0, bundle);
    }

    private String cursor() {
        StringBuilder out = new StringBuilder();
        try (Cursor c = getContext().getContentResolver().query(Uri.parse(args.getString("uri")), null, null, null, null)) {
            out.append("status=").append(c.getExtras().getString("status"))
                    .append(" message=").append(c.getExtras().getString("message"))
                    .append(" count=").append(c.getCount()).append(" types=");
            if (c.moveToFirst()) {
                for (int i = 0; i < c.getColumnCount(); i++) {
                    out.append(c.getColumnName(i)).append(':').append(c.getType(i)).append(' ');
                }
            }
        }
        return out.toString();
    }

    private String fire() throws Exception {
        Bundle settings = new Bundle();
        settings.putString(CLS + "STOP", args.getString("stop", ""));
        settings.putString(CLS + "LINE", args.getString("line", ""));
        Intent intent = new Intent("com.twofortyfouram.locale.intent.action.FIRE_SETTING")
                .setClassName(PKG, CLS + "AutomationPluginReceiver")
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                .putExtra("com.twofortyfouram.locale.intent.extra.BUNDLE", settings);
        CompletableFuture<String> result = new CompletableFuture<>();
        long start = System.currentTimeMillis();
        getContext().sendOrderedBroadcast(intent, null, new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent i) {
                StringBuilder out = new StringBuilder("code=" + getResultCode() + " ms=" + (System.currentTimeMillis() - start));
                Bundle variables = getResultExtras(true).getBundle("net.dinglisch.android.tasker.extras.VARIABLES");
                for (String key : new TreeSet<>(variables.keySet())) {
                    out.append(' ').append(key).append('=').append(variables.getString(key));
                }
                result.complete(out.toString().replace('\n', '|'));
            }
        }, null, 99, null, null);
        return result.get(30, TimeUnit.SECONDS);
    }

    /** It is a separate class, because the API is not available before Android 16 */
    private static class Functions {
        static String execute(Instrumentation instrumentation, Bundle args) throws Exception {
            instrumentation.getUiAutomation().adoptShellPermissionIdentity();
            GenericDocument.Builder<?> params = new GenericDocument.Builder<>("", "", "");
            for (String name : new String[]{"stop", "line", "type", "query"}) {
                if (args.getString(name) != null) params.setPropertyString(name, args.getString(name));
            }
            if (args.getString("limit") != null) params.setPropertyLong("limit", Long.parseLong(args.getString("limit")));
            CompletableFuture<String> result = new CompletableFuture<>();
            instrumentation.getContext().getSystemService(AppFunctionManager.class).executeAppFunction(
                    new ExecuteAppFunctionRequest.Builder(PKG, CLS + "AutomationFunctionsService#" + args.getString("function"))
                            .setParameters(params.build()).build(),
                    Runnable::run, new CancellationSignal(),
                    new OutcomeReceiver<ExecuteAppFunctionResponse, AppFunctionException>() {
                        @Override
                        public void onResult(ExecuteAppFunctionResponse response) {
                            GenericDocument value = response.getResultDocument().getPropertyDocument(
                                    ExecuteAppFunctionResponse.PROPERTY_RETURN_VALUE);
                            result.complete(value.toString().replace('\n', ' ').replaceAll(" +", " "));
                        }

                        @Override
                        public void onError(AppFunctionException e) {
                            result.complete("ERROR " + e.getErrorCode() + " " + e.getErrorMessage());
                        }
                    });
            return result.get(30, TimeUnit.SECONDS);
        }
    }
}
