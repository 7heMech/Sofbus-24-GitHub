package bg.znestorov.sofbus24.automation;

import java.util.List;
import java.util.Locale;

/**
 * Pure Java formatter producing human-readable spoken sentences and status messages
 * in the app's configured language (Bulgarian "bg" or English "en").
 */
public final class AutomationTextFormatter {

    public static final String SWITCH_NAME_BG = "Споделяне на любимите спирки";
    public static final String SWITCH_NAME_EN = "Share saved stops with other apps";

    private static final int MAX_SUMMARY_ITEMS = 5;

    private AutomationTextFormatter() {
    }

    public static boolean isBulgarian(String language) {
        return language == null || language.trim().isEmpty() || "bg".equalsIgnoreCase(language.trim());
    }

    public static String vehicleTypeLabel(String canonicalType, String language) {
        boolean bg = isBulgarian(language);
        if (AutomationNormalizer.TYPE_TRAM.equals(canonicalType)) {
            return bg ? "Трамвай" : "Tram";
        }
        if (AutomationNormalizer.TYPE_TROLLEY.equals(canonicalType)) {
            return bg ? "Тролей" : "Trolley";
        }
        if (AutomationNormalizer.TYPE_METRO.equals(canonicalType)) {
            return bg ? "Метро" : "Metro";
        }
        return bg ? "Автобус" : "Bus";
    }

    /**
     * Format a single arrival as a natural spoken sentence in the app language.
     */
    public static String formatArrivalText(String canonicalType, String line, String direction,
                                           String stopName, String stopCode, int minutes,
                                           String timeHHmm, String language) {
        boolean bg = isBulgarian(language);
        String typeLabel = vehicleTypeLabel(canonicalType, language);
        String cleanDir = stripDirectionArrow(direction);
        String stopLabel = buildStopLabel(stopName, stopCode);

        StringBuilder sb = new StringBuilder();
        sb.append(typeLabel).append(' ').append(line);

        if (!cleanDir.isEmpty()) {
            sb.append(bg ? " за " : " to ").append(cleanDir);
        }

        if (!stopLabel.isEmpty()) {
            sb.append(bg ? " на спирка " : " at ").append(stopLabel);
        }

        if (minutes <= 0) {
            sb.append(bg ? " пристига сега" : " arriving now");
        } else if (minutes == 1) {
            sb.append(bg ? " след 1 минута" : " in 1 minute");
        } else {
            sb.append(bg ? " след " : " in ")
                    .append(minutes)
                    .append(bg ? " минути" : " minutes");
        }

        if (timeHHmm != null && !timeHHmm.isEmpty()) {
            sb.append(" (").append(timeHHmm).append(')');
        }
        return sb.toString();
    }

    /**
     * Build a concise spoken summary from a list of arrival rows.
     */
    public static String formatArrivalsSummary(List<ArrivalRow> arrivals, String fallbackMessage,
                                               String language) {
        if (arrivals == null || arrivals.isEmpty()) {
            return fallbackMessage != null ? fallbackMessage : "";
        }
        boolean bg = isBulgarian(language);
        int count = Math.min(arrivals.size(), MAX_SUMMARY_ITEMS);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(". ");
            }
            sb.append(arrivals.get(i).getText());
        }
        int remaining = arrivals.size() - count;
        if (remaining > 0) {
            if (bg) {
                sb.append(String.format(Locale.US, ". И още %d.", remaining));
            } else {
                sb.append(String.format(Locale.US, ". And %d more.", remaining));
            }
        } else {
            sb.append('.');
        }
        return sb.toString();
    }

    public static String accessDisabledMessage(String language) {
        if (isBulgarian(language)) {
            return "Достъпът до любимите спирки е изключен. Включете „" + SWITCH_NAME_BG
                    + "“ в Настройки на Sofbus 24, за да разрешите заявки по любими спирки.";
        }
        return "Access to saved stops is disabled. Enable '" + SWITCH_NAME_EN
                + "' in Sofbus 24 Preferences to allow queries using saved stops.";
    }

    public static String noSavedStopsMessage(String language) {
        if (isBulgarian(language)) {
            return "Няма запазени спирки в Любими. Добавете любими спирки в Sofbus 24.";
        }
        return "No saved stops in Favorites. Add favorite stops in Sofbus 24 first.";
    }

    public static String stopNotFoundMessage(String stopOrQuery, String language) {
        if (isBulgarian(language)) {
            return "Не е намерена спирка „" + stopOrQuery + "“.";
        }
        return "Stop '" + stopOrQuery + "' was not found.";
    }

    public static String noArrivalsMessage(String stopLabel, String line, String language) {
        boolean bg = isBulgarian(language);
        boolean hasLine = line != null && !line.trim().isEmpty();
        boolean hasStop = stopLabel != null && !stopLabel.trim().isEmpty();

        if (bg) {
            if (hasLine && hasStop) {
                return "Няма предстоящи пристигания за линия " + line + " на спирка " + stopLabel + ".";
            }
            if (hasLine) {
                return "Няма предстоящи пристигания за линия " + line + " на любимите спирки.";
            }
            if (hasStop) {
                return "Няма предстоящи пристигания на спирка " + stopLabel + ".";
            }
            return "Няма предстоящи пристигания на любимите спирки.";
        } else {
            if (hasLine && hasStop) {
                return "No upcoming arrivals for line " + line + " at stop " + stopLabel + ".";
            }
            if (hasLine) {
                return "No upcoming arrivals for line " + line + " at your saved stops.";
            }
            if (hasStop) {
                return "No upcoming arrivals at stop " + stopLabel + ".";
            }
            return "No upcoming arrivals at your saved stops.";
        }
    }

    public static String networkErrorMessage(String language) {
        if (isBulgarian(language)) {
            return "Няма връзка със sofiatraffic.bg. Проверете интернет връзката и опитайте отново.";
        }
        return "Could not reach sofiatraffic.bg. Check your internet connection and try again.";
    }

    public static String partialFailureSuffix(List<String> failedStops, String language) {
        if (failedStops == null || failedStops.isEmpty()) {
            return "";
        }
        String joined = joinStrings(failedStops);
        if (isBulgarian(language)) {
            return " (неуспешно зареждане за спирки: " + joined + ")";
        }
        return " (failed to load stops: " + joined + ")";
    }

    public static String okArrivalsMessage(int count, List<String> failedStops, String language) {
        String base;
        if (isBulgarian(language)) {
            base = count == 1 ? "Намерено е 1 пристигане" : "Намерени са " + count + " пристигания";
        } else {
            base = count == 1 ? "Found 1 arrival" : "Found " + count + " arrivals";
        }
        return base + partialFailureSuffix(failedStops, language) + ".";
    }

    public static String okStopsMessage(int count, String language) {
        if (isBulgarian(language)) {
            return count == 1 ? "Намерена е 1 спирка." : "Намерени са " + count + " спирки.";
        }
        return count == 1 ? "Found 1 stop." : "Found " + count + " stops.";
    }

    public static String badRequestMessage(String detail, String language) {
        if (detail != null && !detail.trim().isEmpty()) {
            return detail;
        }
        return isBulgarian(language) ? "Невалидна заявка." : "Invalid request.";
    }

    public static String stripDirectionArrow(String direction) {
        if (direction == null) {
            return "";
        }
        String cleaned = direction.trim();
        if (cleaned.startsWith("\u2B95") || cleaned.startsWith("->")) {
            cleaned = cleaned.replaceFirst("^(\u2B95|->)\\s*", "").trim();
        }
        return cleaned;
    }

    private static String buildStopLabel(String stopName, String stopCode) {
        boolean hasName = stopName != null && !stopName.trim().isEmpty();
        boolean hasCode = stopCode != null && !stopCode.trim().isEmpty();
        if (hasName && hasCode) {
            return stopName.trim() + " (" + stopCode.trim() + ")";
        }
        if (hasName) {
            return stopName.trim();
        }
        return hasCode ? stopCode.trim() : "";
    }

    private static String joinStrings(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
