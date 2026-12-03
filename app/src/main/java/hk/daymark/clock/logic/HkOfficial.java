package hk.daymark.clock.logic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import hk.daymark.clock.model.Source;

public final class HkOfficial {
    public static final String PAGE_URL = "https://www.1823.gov.hk/sc/hong-kong-public-holidays-ical";
    public static final String SC_ICS_URL = "https://www.1823.gov.hk/common/ical/sc.ics";
    public static final String TC_ICS_URL = "https://www.1823.gov.hk/common/ical/tc.ics";

    public static final int CONNECT_TIMEOUT_MS = 15_000;
    public static final int READ_TIMEOUT_MS = 22_000;
    public static final int MAX_BYTES = 8 * 1024 * 1024; // 8 MiB
    public static final int MAX_REQUESTS = 6;

    private static final Pattern YEAR_RANGE_PATTERN = Pattern.compile("(20\\d{2})\\s*[-–—至到~]\\s*(20\\d{2})");
    private static final Pattern YEAR_SINGLE_PATTERN = Pattern.compile("\\b(20[2-9]\\d)\\b");

    private HkOfficial() {
    }

    public static class FetchException extends Exception {
        public enum Kind {
            INVALID_URL,
            TIMEOUT,
            SIZE_LIMIT,
            HTTP_ERROR,
            IO_ERROR,
            FORMAT_ERROR,
            COVERAGE_ERROR
        }

        public final Kind kind;
        public final int httpCode;

        public FetchException(Kind kind, String message) {
            this(kind, 0, message);
        }

        public FetchException(Kind kind, int httpCode, String message) {
            super(message);
            this.kind = kind;
            this.httpCode = httpCode;
        }
    }

    public static Source buildFromIcsPair(String scIcs, String tcIcs, Set<Integer> explicitYears,
                                          long updatedMillis) throws IcsParser.ParseException {
        ZoneId hkZone = ZoneId.of("Asia/Hong_Kong");
        TreeMap<String, List<String>> scDays = IcsParser.parse(scIcs, null, null, hkZone);
        TreeMap<String, List<String>> tcDays = IcsParser.parse(tcIcs, null, null, hkZone);

        TreeSet<Integer> years = new TreeSet<>();
        if (explicitYears != null && !explicitYears.isEmpty()) {
            years.addAll(explicitYears);
        } else {
            for (String d : scDays.keySet()) {
                years.add(Integer.parseInt(d.substring(0, 4)));
            }
        }

        Map<String, String> tradMap = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : scDays.entrySet()) {
            List<String> scList = e.getValue();
            List<String> tcList = tcDays.get(e.getKey());
            if (tcList == null) continue;
            int n = Math.min(scList.size(), tcList.size());
            for (int i = 0; i < n; i++) {
                tradMap.put(scList.get(i), tcList.get(i));
            }
        }

        Source src = new Source();
        src.id = Source.HK_ID;
        src.kind = Source.KIND_OFFICIAL;
        src.title = "香港公众假期";
        src.location = SC_ICS_URL;
        src.days = scDays;
        src.traditional = tradMap;
        src.years = years;
        if (!years.isEmpty()) {
            src.from = years.first() + "-01-01";
            src.to = years.last() + "-12-31";
        }
        src.updated = updatedMillis;
        src.error = "";
        src.follow = true;
        src.readTimedWorkdays = true;
        return src;
    }

    public static String localizeTitle(Source source, String scTitle, boolean traditional) {
        if (!traditional || source == null || source.traditional == null) {
            return scTitle;
        }
        String mapped = source.traditional.get(scTitle);
        return mapped != null ? mapped : scTitle;
    }

    public static String fetchText(String rawUrl) throws FetchException {
        if (rawUrl == null) throw new FetchException(FetchException.Kind.INVALID_URL, "Null URL");
        String current = rawUrl.trim();
        if (!isValidHttpUrl(current)) {
            throw new FetchException(FetchException.Kind.INVALID_URL, "Invalid URL");
        }

        for (int attempt = 0; attempt < MAX_REQUESTS; attempt++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(current);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", "Daymark/1.0.13 (Android)");
                conn.setRequestProperty("Accept", "text/calendar, text/html, */*");

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) {
                        throw new FetchException(FetchException.Kind.HTTP_ERROR, code, "HTTP " + code);
                    }
                    URI resolved = URI.create(current).resolve(loc.trim());
                    current = resolved.toString();
                    if (!isValidHttpUrl(current)) {
                        throw new FetchException(FetchException.Kind.INVALID_URL, "Redirect to non-HTTP URL");
                    }
                    continue;
                }

                if (code < 200 || code >= 300) {
                    throw new FetchException(FetchException.Kind.HTTP_ERROR, code, "HTTP " + code);
                }

                long contentLength = conn.getContentLengthLong();
                if (contentLength > MAX_BYTES) {
                    throw new FetchException(FetchException.Kind.SIZE_LIMIT, "File exceeds 8 MB");
                }

                try (InputStream in = conn.getInputStream();
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int total = 0;
                    int r;
                    while ((r = in.read(buf)) != -1) {
                        total += r;
                        if (total > MAX_BYTES) {
                            throw new FetchException(FetchException.Kind.SIZE_LIMIT, "File exceeds 8 MB");
                        }
                        out.write(buf, 0, r);
                    }
                    return out.toString(StandardCharsets.UTF_8.name());
                }
            } catch (FetchException fe) {
                throw fe;
            } catch (SocketTimeoutException te) {
                throw new FetchException(FetchException.Kind.TIMEOUT, "Timeout");
            } catch (IOException ioe) {
                throw new FetchException(FetchException.Kind.IO_ERROR, ioe.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new FetchException(FetchException.Kind.IO_ERROR, "Too many redirects");
    }

    public static boolean isValidHttpUrl(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        try {
            URI u = URI.create(s);
            return u.getHost() != null && !u.getHost().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    public static String extractHost(String rawUrl) {
        if (rawUrl == null) return "";
        try {
            URI u = URI.create(rawUrl.trim());
            return u.getHost() != null ? u.getHost() : "";
        } catch (Exception e) {
            return "";
        }
    }

    public static Source fetchLatestOfficial(long nowMillis) throws FetchException {
        String pageHtml = fetchText(PAGE_URL);
        TreeSet<Integer> announcedYears = parseAnnouncedYears(pageHtml);
        if (announcedYears.isEmpty()) {
            throw new FetchException(FetchException.Kind.COVERAGE_ERROR, "Could not confirm official years");
        }

        String scIcs = fetchText(SC_ICS_URL);
        String tcIcs = fetchText(TC_ICS_URL);

        try {
            ZoneId hkZone = ZoneId.of("Asia/Hong_Kong");
            TreeMap<String, List<String>> scDays = IcsParser.parse(scIcs, null, null, hkZone);
            TreeMap<String, List<String>> tcDays = IcsParser.parse(tcIcs, null, null, hkZone);

            if (scDays.isEmpty() || !scDays.keySet().equals(tcDays.keySet())) {
                throw new FetchException(FetchException.Kind.FORMAT_ERROR, "SC/TC date sets mismatch");
            }

            // Verify every announced year has dates in scDays
            for (int y : announcedYears) {
                String prefix = y + "-";
                boolean found = false;
                for (String dk : scDays.keySet()) {
                    if (dk.startsWith(prefix)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    throw new FetchException(FetchException.Kind.COVERAGE_ERROR, "Missing year " + y);
                }
            }

            return buildFromIcsPair(scIcs, tcIcs, announcedYears, nowMillis);
        } catch (IcsParser.ParseException pe) {
            throw new FetchException(FetchException.Kind.FORMAT_ERROR, pe.getMessage());
        }
    }

    public static TreeSet<Integer> parseAnnouncedYears(String html) {
        TreeSet<Integer> years = new TreeSet<>();
        if (html == null) return years;
        // Strip tags for cleaner matching
        String plain = html.replaceAll("<[^>]+>", " ");
        Matcher rm = YEAR_RANGE_PATTERN.matcher(plain);
        while (rm.find()) {
            int a = Integer.parseInt(rm.group(1));
            int b = Integer.parseInt(rm.group(2));
            if (a >= 2020 && b >= a && b - a <= 10) {
                for (int y = a; y <= b; y++) {
                    years.add(y);
                }
            }
        }
        if (years.isEmpty()) {
            Matcher sm = YEAR_SINGLE_PATTERN.matcher(plain);
            while (sm.find()) {
                int y = Integer.parseInt(sm.group(1));
                if (y >= 2024 && y <= LocalDate.now().getYear() + 3) {
                    years.add(y);
                }
            }
        }
        return years;
    }
}
