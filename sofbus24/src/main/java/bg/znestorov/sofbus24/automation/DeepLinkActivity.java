package bg.znestorov.sofbus24.automation;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import bg.znestorov.sofbus24.databases.Sofbus24DatabaseUtils;
import bg.znestorov.sofbus24.entity.GlobalEntity;
import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleEntity;
import bg.znestorov.sofbus24.entity.VirtualBoardsStationEntity;
import bg.znestorov.sofbus24.main.VirtualBoardsTime;
import bg.znestorov.sofbus24.main.VirtualBoardsTimeDialog;
import bg.znestorov.sofbus24.utils.Constants;
import bg.znestorov.sofbus24.utils.LanguageChange;
import bg.znestorov.sofbus24.virtualboards.ProcessVirtualBoardsApi;

/**
 * Handles {@code sofbus24://stop/0012} and {@code sofbus24://stop/0012?line=76} deep links.
 * Works on a cold start (ensures sofbus24.db is ready before querying) and opens the existing
 * {@link VirtualBoardsTime} arrivals screen without crashing on malformed input.
 */
public class DeepLinkActivity extends Activity {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LanguageChange.selectLocale(this);

        final Context appContext = getApplicationContext();
        final String language = LanguageChange.getUserLocale(appContext);

        Uri data = getIntent() != null ? getIntent().getData() : null;
        if (data == null) {
            showToastAndFinish(AutomationTextFormatter.badRequestMessage(null, language));
            return;
        }

        final DeepLinkParser.ParsedDeepLink parsed;
        try {
            parsed = DeepLinkParser.parse(
                    data.getScheme(),
                    data.getHost(),
                    data.getPathSegments(),
                    data.getQueryParameter(Sofbus24ApiContract.PARAM_LINE),
                    data.getQueryParameter(Sofbus24ApiContract.PARAM_TYPE));
        } catch (Exception e) {
            showToastAndFinish(AutomationTextFormatter.badRequestMessage(e.getMessage(), language));
            return;
        }

        if (!parsed.isValid()) {
            showToastAndFinish(AutomationTextFormatter.badRequestMessage(parsed.getError(), language));
            return;
        }

        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Sofbus24DatabaseUtils.ensureSofbus24DatabaseReady(appContext);
                    Sofbus24AutomationEngine engine = Sofbus24AutomationEngine.create(appContext);
                    StationEntity station = engine.findStation(parsed.getStopCode());

                    if (station == null) {
                        showToastOnUiAndFinish(
                                AutomationTextFormatter.stopNotFoundMessage(parsed.getStopCode(), language));
                        return;
                    }

                    VirtualBoardsStationEntity vbStation = null;
                    String emptyMsg = "";

                    try {
                        String json = VirtualBoardsClient.fetchVirtualBoardsJson(station, true);
                        if (json != null && !json.trim().isEmpty()) {
                            ProcessVirtualBoardsApi processor =
                                    new ProcessVirtualBoardsApi(appContext, station, null, json);
                            StationEntity processed = processor.getStationVehiclesFromJson();
                            if (processed instanceof VirtualBoardsStationEntity) {
                                vbStation = (VirtualBoardsStationEntity) processed;
                            }
                        }
                    } catch (Exception ignored) {
                        // Fall through to open the arrivals screen with network error message
                    }

                    if (vbStation == null) {
                        vbStation = new VirtualBoardsStationEntity(station);
                        emptyMsg = AutomationTextFormatter.networkErrorMessage(language);
                    } else {
                        filterStationVehicles(vbStation, parsed.getLine(), parsed.getType());
                        if (vbStation.getVehiclesList().isEmpty()) {
                            String stopLabel = station.getName() != null && !station.getName().isEmpty()
                                    ? station.getName() + " (" + station.getFormattedNumber() + ")"
                                    : station.getFormattedNumber();
                            emptyMsg = AutomationTextFormatter.noArrivalsMessage(
                                    stopLabel, parsed.getLine(), language);
                        }
                    }

                    final VirtualBoardsStationEntity finalStation = vbStation;
                    final String finalEmptyMsg = emptyMsg;

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) {
                                return;
                            }
                            GlobalEntity globalContext = (GlobalEntity) getApplicationContext();
                            Intent target = new Intent(
                                    DeepLinkActivity.this,
                                    globalContext.isPhoneDevice()
                                            ? VirtualBoardsTime.class
                                            : VirtualBoardsTimeDialog.class);
                            target.putExtra(Constants.BUNDLE_VIRTUAL_BOARDS_TIME_STATION, finalStation);
                            target.putExtra(Constants.BUNDLE_VIRTUAL_BOARDS_TIME_VEHICLE, (VehicleEntity) null);
                            if (finalEmptyMsg != null && !finalEmptyMsg.isEmpty()) {
                                target.putExtra(Constants.BUNDLE_VIRTUAL_BOARDS_TIME_EMPTY_LIST, finalEmptyMsg);
                            }
                            if (parsed.getLine() != null) {
                                target.putExtra(Constants.BUNDLE_VIRTUAL_BOARDS_TIME_LINE_FILTER, parsed.getLine());
                            }
                            if (parsed.getType() != null) {
                                target.putExtra(Constants.BUNDLE_VIRTUAL_BOARDS_TIME_TYPE_FILTER, parsed.getType());
                            }
                            startActivity(target);
                            finish();
                        }
                    });
                } catch (Exception e) {
                    showToastOnUiAndFinish(
                            AutomationTextFormatter.badRequestMessage(e.getMessage(), language));
                }
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    /**
     * Filter a VirtualBoardsStationEntity's vehicles list by optional line and canonical type.
     */
    public static void filterStationVehicles(VirtualBoardsStationEntity vbStation,
                                             String lineFilter, String typeFilter) {
        if (vbStation == null || vbStation.getVehiclesList() == null) {
            return;
        }
        if (lineFilter == null && typeFilter == null) {
            return;
        }
        ArrayList<VehicleEntity> filtered = new ArrayList<>();
        List<VehicleEntity> original = vbStation.getVehiclesList();
        for (VehicleEntity v : original) {
            if (lineFilter != null && !AutomationNormalizer.linesMatch(v.getNumber(), lineFilter)) {
                continue;
            }
            if (typeFilter != null
                    && !typeFilter.equals(AutomationNormalizer.canonicalVehicleType(v.getType()))) {
                continue;
            }
            filtered.add(v);
        }
        vbStation.setVehiclesList(filtered);
    }

    private void showToastOnUiAndFinish(final String message) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing()) {
                    showToastAndFinish(message);
                }
            }
        });
    }

    private void showToastAndFinish(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }
}
