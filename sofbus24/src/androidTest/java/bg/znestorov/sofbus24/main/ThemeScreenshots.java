package bg.znestorov.sofbus24.main;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Takes a picture of every screen of ThemeScreens on a device
 */
public class ThemeScreenshots extends Instrumentation {

    private Bundle arguments;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        this.arguments = arguments;
        start();
    }

    @Override
    public void onStart() {
        super.onStart();
        int errors = 0;
        File folder = new File(getTargetContext().getFilesDir(), "shots");
        folder.mkdirs();
        String chosen = arguments.getString("screens", "");

        Activity first = startActivitySync(new Intent(getTargetContext(), About.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        if (arguments.containsKey("warmup")) {
            runOnMainSync(() -> ThemeScreens.prepare(first, arguments.getString("warmup")));
            for (ThemeScreens.Screen screen : ThemeScreens.create(getTargetContext().getResources().getBoolean(R.bool.isPhone))) {
                if (Arrays.asList("start-loading", "main-schedule", "metro", "arrivals", "map-route-metro").contains(screen.name)) {
                    Activity activity = startActivitySync(screen.open(getTargetContext())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                    waitForLoading();
                    for (Consumer<Activity> step : screen.steps) {
                        runOnMainSync(() -> step.accept(activity));
                        waitForLoading();
                    }
                    SystemClock.sleep(1000);
                    finish(activity);
                }
            }
        }
        runOnMainSync(() -> ThemeScreens.prepare(first, arguments.getString("theme")));
        finish(first);

        List<ThemeScreens.Screen> screens = ThemeScreens.create(getTargetContext().getResources().getBoolean(R.bool.isPhone));
        screens.removeIf(screen -> !chosen.isEmpty() && !Arrays.asList(chosen.split(",")).contains(screen.name));
        Bundle names = new Bundle();
        names.putString("stream", "SCREENS " + screens.stream().map(screen -> screen.name).collect(Collectors.joining(",")) + "\n");
        sendStatus(0, names);
        for (ThemeScreens.Screen screen : screens) {
            Bundle status = new Bundle();
            try {
                status.putString("stream", screen.name + ": " + takePicture(screen, new File(folder, screen.name + ".png")) + "\n");
            } catch (Throwable e) {
                errors++;
                status.putString("stream", screen.name + ": ERROR " + e + " " + Arrays.toString(e.getStackTrace()).substring(0, 400) + "\n");
            }
            sendStatus(0, status);
        }
        Bundle result = new Bundle();
        result.putString("stream", "ERRORS " + errors + "\n");
        finish(Activity.RESULT_OK, result);
    }

    private String takePicture(ThemeScreens.Screen screen, File file) throws Exception {
        // The same second for all screens
        shell("su 0 date 122912002026.05");
        // Without it the first row of a list is sometimes focused
        setInTouchMode(true);
        Activity activity = startActivitySync(screen.open(getTargetContext())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        try {
            waitForLoading();
            for (Consumer<Activity> step : screen.steps) {
                Throwable[] error = new Throwable[1];
                runOnMainSync(() -> {
                    try {
                        step.accept(activity);
                    } catch (Throwable e) {
                        error[0] = e;
                    }
                });
                if (error[0] != null) {
                    throw new IllegalStateException(error[0]);
                }
                waitForLoading();
            }
            // The map shows a dialog or a message a little later
            SystemClock.sleep(screen.name.startsWith("map") ? 5000 : 300);
            stopAnimations();

            Bitmap picture = getUiAutomation().takeScreenshot();
            for (int i = 1; i <= 30; i++) {
                SystemClock.sleep(200);
                stopAnimations();
                Bitmap next = getUiAutomation().takeScreenshot();
                if (picture != null && next != null && next.sameAs(picture)) {
                    save(next, file);
                    drawWindows(file);
                    return "still after " + i;
                }
                picture = next;
            }
            throw new IllegalStateException("The screen moves all the time");
        } finally {
            finish(activity);
        }
    }

    /**
     * Draw every window also without the graphics card, because it is always the same
     */
    private void drawWindows(File file) throws Exception {
        List<Bitmap> pictures = new ArrayList<>();
        runOnMainSync(() -> {
            for (View window : ThemeScreens.getWindows()) {
                if (window.isShown() && window.getWidth() > 0 && window.getHeight() > 0) {
                    Bitmap picture = Bitmap.createBitmap(window.getWidth(), window.getHeight(), Bitmap.Config.ARGB_8888);
                    window.draw(new Canvas(picture));
                    pictures.add(picture);
                }
            }
        });
        for (int i = 0; i < pictures.size(); i++) {
            save(pictures.get(i), new File(file.getPath().replace(".png", "@" + i + ".png")));
        }
    }

    private static void save(Bitmap picture, File file) throws Exception {
        try (OutputStream out = new FileOutputStream(file)) {
            picture.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private void waitForLoading() {
        waitForIdleSync();
        boolean[] isLoading = new boolean[1];
        for (int i = 0; i < 30; i++) {
            runOnMainSync(() -> {
                isLoading[0] = false;
                for (View window : ThemeScreens.getWindows()) {
                    isLoading[0] |= !ThemeScreens.findLoading(window).isEmpty();
                }
            });
            if (!isLoading[0]) {
                return;
            }
            SystemClock.sleep(100);
        }
    }

    private void stopAnimations() {
        runOnMainSync(() -> {
            for (View window : ThemeScreens.getWindows()) {
                ThemeScreens.hideCursors(window);
                List<ProgressBar> loading = ThemeScreens.findLoading(window);
                for (ProgressBar bar : loading) {
                    bar.setVisibility(View.INVISIBLE);
                }
                hideScrollBars(window);
            }
        });
    }

    private static void hideScrollBars(View view) {
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.invalidate();
        if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                hideScrollBars(((ViewGroup) view).getChildAt(i));
            }
        }
    }

    private void finish(Activity activity) {
        runOnMainSync(activity::finish);
        waitForIdleSync();
    }

    private void shell(String command) throws Exception {
        try (ParcelFileDescriptor output = getUiAutomation().executeShellCommand(command);
             InputStream in = new FileInputStream(output.getFileDescriptor())) {
            while (in.read() >= 0) {
                // Wait for the end
            }
        }
    }
}
