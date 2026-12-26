# Sofbus 24 automation API

Sofbus 24 exposes live Sofia public transport arrivals, stop lookup, and saved stops through a read-only ContentProvider, a Tasker/MacroDroid/Automate plugin, `sofbus24://` deep links, and Android 16 AppFunctions.

## Privacy opt-in for saved stops

Saved stops can reveal places like home or work. Queries that read saved stops (`/v1/saved`, `/v1/arrivals` without `stop`, `/v1/arrivals?line=...` without `stop`, and the matching Tasker and AppFunction actions) are off by default.

To allow them, open Sofbus 24, go to **Preferences -> Automation**, and turn on **Share saved stops with other apps** (Bulgarian: **Споделяне на любимите спирки**).

When this switch is off, saved-stop queries return an empty result with status `access_disabled` and a message naming the switch. Queries for an explicit stop code (for example `stop=0012`) and stop search (`/v1/stops?query=...`) use public data and work without enabling the switch.

## ContentProvider

Authority: `bg.znestorov.sofbus24.main.api` (exported, read-only).

### Endpoints

| URI | Description |
| --- | --- |
| `content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012` | All arrivals at stop `0012` (`12` and `0012` are equivalent) |
| `content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012&line=76` | Line `76` at stop `0012` |
| `content://bg.znestorov.sofbus24.main.api/v1/arrivals?line=76` | Line `76` at all saved stops (requires opt-in) |
| `content://bg.znestorov.sofbus24.main.api/v1/arrivals` | All arrivals at all saved stops (requires opt-in) |
| `content://bg.znestorov.sofbus24.main.api/v1/saved` | Saved stops (requires opt-in) |
| `content://bg.znestorov.sofbus24.main.api/v1/stops?query=орлов` | Stop lookup by name (Bulgarian or Latin) or number |

Optional query parameters:

- `limit`: positive integer capping returned rows (for example `limit=5`).
- `type`: `bus`, `tram`, `trolley`, or `metro` to disambiguate lines that share a number.

### Columns

Arrivals (`/v1/arrivals`), one row per vehicle, soonest first:

`stop`, `stop_name`, `line`, `type`, `direction`, `minutes` (int), `time` (`HH:mm`), `epoch_ms` (long), `text` (spoken sentence in the app language).

Stops (`/v1/saved`, `/v1/stops`):

`stop`, `stop_name`, `type`, `lat`, `lon`.

### Statuses in `cursor.getExtras()`

Every cursor includes `status` and a localized `message` in `cursor.getExtras()`. Arrivals cursors also include a spoken `text` summary and, on partial failure across multiple saved stops, a `failed_stops` string array.

- `ok`: one or more rows returned.
- `no_arrivals`: query succeeded, but no matching vehicles are arriving.
- `stop_not_found`: the requested stop code or search query matched no stop.
- `no_saved_stops`: saved-stop access is enabled, but the Favorites list is empty.
- `network_error`: sofiatraffic.bg could not be reached or returned an invalid reply.
- `access_disabled`: saved-stop sharing is turned off in Preferences.
- `bad_request`: invalid URI, stop code, `type`, `limit`, or missing `query`.

### adb examples

```bash
# Search stops by name or number
adb shell content query --uri "content://bg.znestorov.sofbus24.main.api/v1/stops?query=орлов&limit=5"

# Live arrivals at stop 0012
adb shell content query --uri "content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012"

# Tram 6 at stop 0012
adb shell content query --uri "content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012&line=6&type=tram"

# List saved stops (requires opt-in in Preferences)
adb shell content query --uri "content://bg.znestorov.sofbus24.main.api/v1/saved"

# Inspect cursor status and message directly from adb
adb shell content call --uri "content://bg.znestorov.sofbus24.main.api" --method query --arg "/v1/saved"
```

### Kotlin example

```kotlin
val uri = Uri.parse("content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012&line=6&type=tram")
contentResolver.query(uri, null, null, null, null)?.use { cursor ->
    val status = cursor.extras?.getString("status")
    val message = cursor.extras?.getString("message")
    if (status != "ok") {
        Log.i("Sofbus24", "$status: $message")
        return
    }
    val lineCol = cursor.getColumnIndexOrThrow("line")
    val minCol = cursor.getColumnIndexOrThrow("minutes")
    val timeCol = cursor.getColumnIndexOrThrow("time")
    val textCol = cursor.getColumnIndexOrThrow("text")
    while (cursor.moveToNext()) {
        Log.i("Sofbus24", "Line ${cursor.getString(lineCol)} in ${cursor.getInt(minCol)}m (${cursor.getString(timeCol)}): ${cursor.getString(textCol)}")
    }
}
```

### Java example

```java
Uri uri = Uri.parse("content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012");
try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
    if (cursor != null) {
        Bundle extras = cursor.getExtras();
        String status = extras != null ? extras.getString("status") : null;
        String message = extras != null ? extras.getString("message") : null;
        if (!"ok".equals(status)) {
            Log.i("Sofbus24", status + ": " + message);
            return;
        }
        int textCol = cursor.getColumnIndexOrThrow("text");
        while (cursor.moveToNext()) {
            Log.i("Sofbus24", cursor.getString(textCol));
        }
    }
}
```

## Tasker, MacroDroid, and Automate plugin

Sofbus 24 registers a Locale plugin action named **Sofbus 24: Get Arrivals** (`Sofbus 24: Пристигания`).

1. In Tasker, add an action: **Plugin -> Sofbus 24: Get Arrivals**.
2. Tap the configuration pencil. Pick a saved stop from the list, type a stop code (or a Tasker variable like `%stop`), or leave the stop field empty to query all saved stops.
3. Optionally enter a line number (or a variable like `%line1`) and pick a transport type.
4. Save the action. In later actions in your task, use these output variables:
   - `%sofbus_text`: ready-to-speak summary of the next arrivals.
   - `%sofbus_status`: status code (`ok`, `no_arrivals`, `stop_not_found`, `no_saved_stops`, `network_error`, `access_disabled`, `bad_request`).
   - `%sofbus_message`: human-readable status or error message.
   - `%sofbus_count`: number of arrivals returned.
   - `%sofbus_minutes()`, `%sofbus_line()`, `%sofbus_stop()`, `%sofbus_stop_name()`, `%sofbus_time()`, `%sofbus_type()`, `%sofbus_direction()`: 1-indexed arrays, soonest first (for example `%sofbus_minutes(1)` and `%sofbus_line(1)`).
   - On failure (`stop_not_found`, `network_error`, `access_disabled`, `no_saved_stops`, `bad_request`), Tasker sets `%err` and `%errmsg`.

Example Tasker task to speak when your line 76 is coming:

1. **Variable Set**: `%line1` to `76`.
2. **Sofbus 24: Get Arrivals**: Stop = *(empty)*, Line = `%line1`.
3. **Say**: `%sofbus_text`.

## Deep links

Open the live arrivals screen directly, including from a cold start:

```bash
adb shell am start -a android.intent.action.VIEW -d "sofbus24://stop/0012"
adb shell am start -a android.intent.action.VIEW -d "sofbus24://stop/0012?line=76"
```

## Android 16 AppFunctions (Gemini)

On Android 16 (API 36) and newer, Sofbus 24 exposes three AppFunctions via `Sofbus24AppFunctionService`:

- `listSavedStops`: returns saved stops (requires the Preferences privacy switch).
- `getArrivals`: returns live arrivals for an optional `stop`, optional `line`, optional `type`, and optional `limit` (omitting `stop` queries saved stops and requires the privacy switch).
- `findStops`: looks up public stops by name or code.

Inspect indexed functions on Android 16+:

```bash
adb shell dumpsys app_function
adb shell cmd app_function list-app-functions --package bg.znestorov.sofbus24.main
```
