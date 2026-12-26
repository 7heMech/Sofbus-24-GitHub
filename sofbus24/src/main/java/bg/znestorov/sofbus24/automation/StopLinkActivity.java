package bg.znestorov.sofbus24.automation;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Date;

import bg.znestorov.sofbus24.entity.GlobalEntity;
import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.entity.VehicleEntity;
import bg.znestorov.sofbus24.entity.VirtualBoardsStationEntity;
import bg.znestorov.sofbus24.main.VirtualBoardsTime;
import bg.znestorov.sofbus24.main.VirtualBoardsTimeDialog;
import bg.znestorov.sofbus24.utils.Constants;
import bg.znestorov.sofbus24.utils.LanguageChange;

/**
 * Open the arrivals screen from a link - sofbus24://stop/0012 or sofbus24://stop/0012?line=76
 * (the line is shown on top of the others)
 */
public class StopLinkActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LanguageChange.selectLocale(this);

        // The link may be anything, because the activity can be started directly
        Uri uri = getIntent().getData();
        boolean isLink = uri != null && uri.isHierarchical() && uri.getPathSegments().size() == 1;
        final String stop = isLink ? uri.getPathSegments().get(0) : "";
        final String line = isLink ? uri.getQueryParameter("line") : null;

        new Thread(new Runnable() {
            @Override
            public void run() {
                final ApiResult<StationEntity> result = new AutomationApi(StopLinkActivity.this)
                        .getStation(stop, line);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        openStation(result, line);
                    }
                });
            }
        }).start();
    }

    private void openStation(ApiResult<StationEntity> result, String line) {

        // The activity is closed by the user or it is already recreated
        if (isFinishing() || isDestroyed()) {
            return;
        }

        if (result.getStatus() == ApiStatus.OK) {
            Date currentDate = new Date();
            VirtualBoardsStationEntity station = new VirtualBoardsStationEntity(
                    result.getRows().get(0), currentDate, currentDate, new ArrayList<VehicleEntity>());
            station.setFirstLine(line);

            boolean isPhoneDevice = ((GlobalEntity) getApplicationContext()).isPhoneDevice();
            Intent intent = new Intent(this,
                    isPhoneDevice ? VirtualBoardsTime.class : VirtualBoardsTimeDialog.class);
            intent.putExtra(Constants.BUNDLE_VIRTUAL_BOARDS_TIME_STATION, station);
            intent.putExtra(Constants.BUNDLE_VIRTUAL_BOARDS_TIME_RETRIEVE, true);
            startActivity(intent);
        } else {
            Toast.makeText(this, result.getMessage(), Toast.LENGTH_LONG).show();
        }

        finish();
    }

}
