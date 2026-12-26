package bg.znestorov.sofbus24.automation;

import java.util.List;

/**
 * Pure Java parser for {@code sofbus24://stop/<stopCode>[?line=<line>&type=<type>]} deep links.
 */
public final class DeepLinkParser {

    public static final String SCHEME = "sofbus24";
    public static final String HOST_STOP = "stop";

    private DeepLinkParser() {
    }

    public static final class ParsedDeepLink {
        private final boolean valid;
        private final String stopCode;
        private final String line;
        private final String type;
        private final String error;

        private ParsedDeepLink(boolean valid, String stopCode, String line, String type, String error) {
            this.valid = valid;
            this.stopCode = stopCode;
            this.line = line;
            this.type = type;
            this.error = error;
        }

        public static ParsedDeepLink ok(String stopCode, String line, String type) {
            return new ParsedDeepLink(true, stopCode, line, type, null);
        }

        public static ParsedDeepLink invalid(String error) {
            return new ParsedDeepLink(false, null, null, null, error);
        }

        public boolean isValid() {
            return valid;
        }

        public String getStopCode() {
            return stopCode;
        }

        public String getLine() {
            return line;
        }

        public String getType() {
            return type;
        }

        public String getError() {
            return error;
        }
    }

    /**
     * Parse components extracted from an Android Uri without depending on android.net.Uri.
     */
    public static ParsedDeepLink parse(String scheme, String host, List<String> pathSegments,
                                       String rawLine, String rawType) {
        if (scheme == null || !SCHEME.equalsIgnoreCase(scheme.trim())) {
            return ParsedDeepLink.invalid("Unsupported URI scheme.");
        }
        if (host == null || !HOST_STOP.equalsIgnoreCase(host.trim())) {
            return ParsedDeepLink.invalid("Unsupported deep link host. Expected sofbus24://stop/<stop>.");
        }
        if (pathSegments == null || pathSegments.isEmpty()) {
            return ParsedDeepLink.invalid("Missing stop code in deep link.");
        }
        String rawStop = pathSegments.get(0);
        String stopCode = AutomationNormalizer.normalizeStopCode(rawStop);
        if (stopCode == null) {
            return ParsedDeepLink.invalid("Invalid stop code: '" + rawStop + "'.");
        }

        String normalizedLine = AutomationNormalizer.normalizeLine(rawLine);
        String normalizedType;
        try {
            normalizedType = AutomationNormalizer.normalizeTypeFilter(rawType);
        } catch (IllegalArgumentException e) {
            return ParsedDeepLink.invalid(e.getMessage());
        }

        return ParsedDeepLink.ok(stopCode, normalizedLine, normalizedType);
    }
}
