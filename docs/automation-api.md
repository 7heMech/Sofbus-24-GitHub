# Automation API

Other applications (Tasker, MacroDroid, Gemini, your own app, adb) can ask Sofbus 24 what is
coming without opening it.

| Question | Query |
|---|---|
| What are my saved stops? | `/v1/saved` |
| When is line 76 coming to stop 0012? | `/v1/arrivals?stop=0012&line=76` |
| When is my 76 coming? (at any of my saved stops) | `/v1/arrivals?line=76` |
| What is coming at my saved stops? | `/v1/arrivals` |
| What is coming at stop 0012? | `/v1/arrivals?stop=0012` |
| What is the number of the stop "Орлов мост"? | `/v1/stops?query=орлов` |

**Privacy.** The saved stops (Favourites) may reveal where the user lives and works, so everything
based on them is turned off by default. The user turns it on from *Settings > Automation > Share
favorite stops*. It is a single switch for all applications. The queries with a stop number and
the search work without it.

## ContentProvider

All queries start with `content://bg.znestorov.sofbus24.main.api`. No permission is needed, but on
Android 11+ your application should declare that it uses the provider:

```xml
<queries>
    <provider android:authorities="bg.znestorov.sofbus24.main.api" />
</queries>
```

### Parameters

| Parameter | Used in | Description |
|---|---|---|
| `stop` | arrivals | Stop number, `12` and `0012` are the same. All saved stops if it is missing. |
| `line` | arrivals | Line number - `76`, `N1`, `9A`, `M2`. Latin and Cyrillic letters are the same. |
| `type` | all | `bus`, `tram`, `trolley` or `metro`, because some lines share a number. |
| `limit` | all | Maximum number of rows. By default only the search is limited (50). |
| `query` | stops | Part of the name (in Cyrillic or Latin) or of the number. |

An unknown or an empty parameter is a `bad_request`. `selection` and `sortOrder` are ignored.

### Results

Arrivals - one row per vehicle, the soonest one is first:

| Column | Type | Example |
|---|---|---|
| `stop` | text | `0012` |
| `stop_name` | text | `140-ТО СОУ` |
| `line` | text | `6` |
| `type` | text | `tram` |
| `direction` | text | `Ж.К. ОБЕЛЯ-2` |
| `minutes` | integer | `10` |
| `time` | text, HH:mm | `14:35` |
| `epoch_ms` | long | `1798288500000` |
| `text` | text, in the language of the application | `Трамвай 6 към Ж.К. ОБЕЛЯ-2 пристига на спирка 140-ТО СОУ след 10 минути.` |

Stops (`/v1/saved` and `/v1/stops`): `stop`, `stop_name`, `type` (all types at the stop, for example
`bus,tram`), `lat`, `lon` (may be null).

### Status

`cursor.getExtras()` always contains `status` and `message`. The message is in the language of the
application and tells the user what to do.

| Status | Meaning |
|---|---|
| `ok` | There are rows. If some of the saved stops failed, the message says which ones. |
| `no_arrivals` | Nothing is coming at the moment. This is an answer, not an error. |
| `stop_not_found` | There is no such stop or nothing is found. |
| `no_saved_stops` | There are no saved stops. |
| `network_error` | The information can't be retrieved. |
| `access_disabled` | The access to the saved stops is turned off (see Privacy). |
| `bad_request` | The query is wrong. |

The arrivals are cached for 30 seconds, so there is no need to ask more often.

### adb

```sh
adb shell "content query --uri 'content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012&line=6'"
adb shell "content query --uri 'content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012' --projection minutes:text"
```

`content query` doesn't print the extras. This is how to see the status, the message and the count:

```sh
adb shell "content call --uri content://bg.znestorov.sofbus24.main.api --method status --arg '/v1/arrivals?line=76'"
```

### Kotlin

Call it from a background thread, as it may wait for the network up to 7 seconds.

```kotlin
val uri = Uri.parse("content://bg.znestorov.sofbus24.main.api/v1/arrivals?stop=0012&line=6")
contentResolver.query(uri, null, null, null, null)?.use { cursor ->
    if (cursor.extras.getString("status") != "ok") {
        println(cursor.extras.getString("message"))
    }
    while (cursor.moveToNext()) {
        println(cursor.getString(cursor.getColumnIndexOrThrow("text")))
    }
}
```

### Java

```java
Uri uri = Uri.parse("content://bg.znestorov.sofbus24.main.api/v1/arrivals?line=76");
try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
    if (cursor != null && cursor.moveToFirst()) {
        int minutes = cursor.getInt(cursor.getColumnIndexOrThrow("minutes"));
    }
}
```

## Tasker, MacroDroid and Automate

1. Add an action *Plugin > Софбус 24: Пристигания* (*Sofbus 24: Arrivals*).
2. Enter a stop number or choose one of the saved stops. Leave it empty for all saved stops.
3. Enter a line or leave it empty for all lines. Variables like `%line1` can be used in both fields.

The plugin returns these variables (in applications that support the Tasker variables):

| Variable | Description |
|---|---|
| `%text` | The first 3 vehicles as sentences or "nothing is coming" |
| `%count` | Number of vehicles |
| `%minutes()`, `%time()`, `%line()`, `%direction()`, `%stop()`, `%stop_name()` | One element per vehicle, the soonest one is first |
| `%status` | See the table above |
| `%errmsg` | What is wrong. The action also fails, so turn on *Continue Task After Error* to use it. |

For example, to hear when your 76 is coming: the plugin with an empty stop and line `76`, followed by
*Alert > Say* with the text `%text`.

If it returns `network_error` only when the screen has been off for a long time, turn off the battery
optimization of Sofbus 24. Android stops the network of the optimized applications in Doze.

## Links

These links open the arrivals screen (the chosen line is on top):

```
sofbus24://stop/0012
sofbus24://stop/0012?line=6
```

```sh
adb shell "am start -a android.intent.action.VIEW -d 'sofbus24://stop/0012?line=6'"
```

## Gemini (AppFunctions)

On Android 16+ the same questions are available as
[AppFunctions](https://developer.android.com/ai/appfunctions) - `getArrivals`, `getSavedStops` and
`findStops`. The system assistants find them by their descriptions (`assets/app_functions_v2.xml`).
The results contain the same `status` and `message`, and the switch from Privacy is respected.

Which applications are allowed to be used is decided by Google. At the moment Gemini needs the
developer to be approved for its preview program.

```sh
adb shell cmd app_function list-app-functions --package bg.znestorov.sofbus24.main
adb shell "cmd app_function execute-app-function --package bg.znestorov.sofbus24.main \
  --function 'bg.znestorov.sofbus24.automation.AutomationFunctionsService#getArrivals' \
  --parameters '{\"stop\": \"0012\"}'"
```
