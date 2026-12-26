package bg.znestorov.sofbus24.automation;

import static bg.znestorov.sofbus24.utils.Constants.VB_URL_VIRTUAL_TABLE_API;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import bg.znestorov.sofbus24.entity.StationEntity;
import bg.znestorov.sofbus24.utils.SkgtCookiesCacheUtils;

/**
 * Shared HTTP client for fetching live virtual board data from sofiatraffic.bg.
 * Used by both the existing UI (via Utils.readVirtualBoardsUrl) and the automation API.
 * Enforces connection/read timeouts, retries once on expired session/CSRF cookies,
 * and maintains a short bounded TTL cache for repeated automation queries.
 */
public final class VirtualBoardsClient {

    public static final int CONNECT_TIMEOUT_MS = 5000;
    public static final int READ_TIMEOUT_MS = 8000;
    public static final long CACHE_TTL_MS = 15_000L;
    private static final int MAX_CACHE_ENTRIES = 64;

    private static final Map<String, CacheEntry> RESPONSE_CACHE =
            new LinkedHashMap<String, CacheEntry>(MAX_CACHE_ENTRIES, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            };

    private VirtualBoardsClient() {
    }

    private static final class CacheEntry {
        final String body;
        final long fetchedAtMs;

        CacheEntry(String body, long fetchedAtMs) {
            this.body = body;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    /**
     * Build the POST JSON request body expected by sofiatraffic.bg getVirtualTable.
     */
    public static String buildRequestBody(StationEntity station) {
        if (station == null) {
            throw new IllegalArgumentException("Station must not be null");
        }
        if (station.isMetroStationByType()) {
            int metroCode = Integer.parseInt(station.getNumber().trim()) - 100000;
            return String.format(Locale.US, "{\"stop\":\"%d\", \"type\":\"3\"}", metroCode);
        }
        return String.format(Locale.US, "{\"stop\":\"%s\"}", station.getFormattedNumber());
    }

    /**
     * Fetch the raw JSON response for a station from sofiatraffic.bg.
     *
     * @param station    target station
     * @param allowCache true to reuse a recent cached response (within {@link #CACHE_TTL_MS})
     * @return raw JSON string, or null if the server returned 404
     * @throws IOException on network, cookie, or non-2xx HTTP failure
     */
    public static String fetchVirtualBoardsJson(StationEntity station, boolean allowCache)
            throws IOException {
        String requestBody = buildRequestBody(station);
        long now = System.currentTimeMillis();

        if (allowCache) {
            synchronized (RESPONSE_CACHE) {
                CacheEntry cached = RESPONSE_CACHE.get(requestBody);
                if (cached != null && (now - cached.fetchedAtMs) < CACHE_TTL_MS) {
                    return cached.body;
                }
            }
        }

        String response = executePostWithCookieRetry(requestBody);
        if (response != null && !response.trim().isEmpty()) {
            synchronized (RESPONSE_CACHE) {
                RESPONSE_CACHE.put(requestBody, new CacheEntry(response, System.currentTimeMillis()));
            }
        }
        return response;
    }

    /**
     * Clear the short response cache (mainly for tests).
     */
    public static void clearCache() {
        synchronized (RESPONSE_CACHE) {
            RESPONSE_CACHE.clear();
        }
    }

    private static String executePostWithCookieRetry(String requestBody) throws IOException {
        for (int attempt = 0; attempt < 2; attempt++) {
            String xsrfTokenCookie = SkgtCookiesCacheUtils.getXsrfToken();
            String sessionCookie = SkgtCookiesCacheUtils.getSofiaTrafficSession();
            if (xsrfTokenCookie == null || xsrfTokenCookie.isEmpty()
                    || sessionCookie == null || sessionCookie.isEmpty()) {
                if (attempt == 0) {
                    SkgtCookiesCacheUtils.invalidateCookies();
                    continue;
                }
                throw new IOException("Could not obtain sofiatraffic.bg session cookies");
            }

            HttpURLConnection connection = null;
            try {
                connection = openPostConnection(VB_URL_VIRTUAL_TABLE_API, requestBody,
                        xsrfTokenCookie, sessionCookie);
                int statusCode = connection.getResponseCode();

                if ((statusCode == 419 || statusCode == 401 || statusCode == 403) && attempt == 0) {
                    SkgtCookiesCacheUtils.invalidateCookies();
                    continue;
                }
                if (statusCode == HttpURLConnection.HTTP_NOT_FOUND) {
                    return null;
                }
                if (statusCode < 200 || statusCode >= 300) {
                    throw new IOException("sofiatraffic.bg returned HTTP " + statusCode);
                }

                return readAllUtf8(connection.getInputStream());
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
        throw new IOException("Failed to fetch virtual boards after cookie refresh");
    }

    private static HttpURLConnection openPostConnection(String url, String requestBody,
                                                        String xsrfTokenCookie,
                                                        String sessionCookie) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("content-type", "application/json");
        connection.setRequestProperty("cookie",
                String.format(Locale.US, "XSRF-TOKEN=%s; sofia_traffic_session=%s",
                        xsrfTokenCookie, sessionCookie));
        connection.setRequestProperty("x-xsrf-token",
                URLDecoder.decode(xsrfTokenCookie, StandardCharsets.UTF_8.name()));
        connection.setDoOutput(true);

        byte[] input = requestBody.getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = connection.getOutputStream()) {
            os.write(input, 0, input.length);
        }
        return connection;
    }

    private static String readAllUtf8(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int read;
            while ((read = reader.read(buf)) != -1) {
                sb.append(buf, 0, read);
            }
        }
        return sb.toString();
    }
}
