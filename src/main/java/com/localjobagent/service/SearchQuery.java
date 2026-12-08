package com.localjobagent.service;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;

/**
 * One LinkedIn job search, as fields. {@link #toUrl()} builds the search URL in Java (the LLM never
 * writes URLs); {@link #fromUrl(String)} reads an existing LinkedIn search URL back into fields.
 *
 * @param keywords         LinkedIn keyword expression, e.g. {@code "AI Engineer" AND "Java"}
 * @param location         free-text location as LinkedIn accepts it ("Germany", "Berlin"); empty = anywhere
 * @param postedWithinDays 1, 7 or 30; null = any time
 * @param workType         LinkedIn f_WT codes, comma-separated (1 on-site, 2 remote, 3 hybrid); null = any
 * @param experience       LinkedIn f_E codes, comma-separated (1 internship ... 6 executive); null = any
 * @param extraParams      other query parameters kept verbatim from an imported URL (e.g. geoId); may be null
 */
public record SearchQuery(String keywords, String location, Integer postedWithinDays,
                          String workType, String experience, String extraParams) {

    static final String BASE = "https://www.linkedin.com/jobs/search/";

    private static final Map<String, String> WORK_TYPES = Map.of("1", "On-site", "2", "Remote", "3", "Hybrid");
    private static final Map<String, String> EXPERIENCE = Map.of("1", "Internship", "2", "Entry level",
            "3", "Associate", "4", "Mid-Senior", "5", "Director", "6", "Executive");
    private static final List<String> KNOWN = List.of("keywords", "location", "f_TPR", "f_WT", "f_E", "sortBy");

    public SearchQuery {
        keywords = keywords == null ? "" : keywords.strip();
        location = location == null ? "" : location.strip();
        postedWithinDays = postedWithinDays == null || postedWithinDays <= 0 ? null : postedWithinDays;
        workType = blankToNull(workType);
        experience = blankToNull(experience);
        extraParams = blankToNull(extraParams);
    }

    public SearchQuery(String keywords, String location, Integer postedWithinDays) {
        this(keywords, location, postedWithinDays, null, null, null);
    }

    /** Newest first ({@code sortBy=DD}), as the scraper expects. */
    public String toUrl() {
        StringJoiner q = new StringJoiner("&", BASE + "?", "");
        q.add("keywords=" + encode(keywords));
        if (!location.isEmpty()) q.add("location=" + encode(location));
        q.add("sortBy=DD");
        if (postedWithinDays != null) q.add("f_TPR=r" + (postedWithinDays * 86400L));
        if (workType != null) q.add("f_WT=" + encode(workType));
        if (experience != null) q.add("f_E=" + encode(experience));
        if (extraParams != null) q.add(extraParams);
        return q.toString();
    }

    /** Fields of a LinkedIn job-search URL; empty if it is not one or has no keywords. */
    public static Optional<SearchQuery> fromUrl(String url) {
        if (url == null) return Optional.empty();
        URI uri;
        try {
            uri = URI.create(url.strip());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (uri.getHost() == null || !uri.getHost().endsWith("linkedin.com")
                || uri.getPath() == null || !uri.getPath().startsWith("/jobs/search")) {
            return Optional.empty();
        }
        Map<String, String> params = new LinkedHashMap<>();
        List<String> extra = new ArrayList<>();
        String raw = uri.getRawQuery() == null ? "" : uri.getRawQuery();
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String name = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            if (KNOWN.contains(name)) params.put(name, value);
            else extra.add(pair);
        }
        String keywords = params.getOrDefault("keywords", "");
        if (keywords.isBlank()) return Optional.empty();
        return Optional.of(new SearchQuery(keywords, params.get("location"), days(params.get("f_TPR")),
                params.get("f_WT"), params.get("f_E"), extra.isEmpty() ? null : String.join("&", extra)));
    }

    // ---------- labels for the page ----------

    public String postedLabel() {
        if (postedWithinDays == null) return "Any time";
        return switch (postedWithinDays) {
            case 1 -> "Past 24 hours";
            case 7 -> "Past week";
            case 30 -> "Past month";
            default -> "Past " + postedWithinDays + " days";
        };
    }

    public String workTypeLabel() {
        return labels(workType, WORK_TYPES);
    }

    public String experienceLabel() {
        return labels(experience, EXPERIENCE);
    }

    private static String labels(String codes, Map<String, String> names) {
        if (codes == null) return null;
        return String.join(", ", Arrays.stream(codes.split(","))
                .map(String::strip).map(c -> names.getOrDefault(c, c)).toList());
    }

    private static Integer days(String tpr) {
        if (tpr == null || !tpr.matches("r\\d+")) return null;
        long seconds = Long.parseLong(tpr.substring(1));
        return (int) Math.max(1, Math.round(seconds / 86400.0));
    }

    /** %20 for spaces, like LinkedIn's own URLs. */
    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
