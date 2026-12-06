package com.localjobagent.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Produces a stable key for a job link so the same posting is de-duplicated
 * even when tracking parameters or title slugs differ between runs.
 */
public final class LinkNormalizer {

    /** LinkedIn: /jobs/view/<optional-slug->12345678 */
    private static final Pattern LINKEDIN_VIEW =
            Pattern.compile("^(https?://[^/]*linkedin\\.com)/jobs/view/(?:[^/?#]*-)?(\\d+)");

    private LinkNormalizer() {}

    public static String normalize(String link) {
        if (link == null) return "";
        String trimmed = link.trim();
        Matcher m = LINKEDIN_VIEW.matcher(trimmed);
        if (m.find()) {
            return m.group(1) + "/jobs/view/" + m.group(2);
        }
        int cut = trimmed.length();
        int q = trimmed.indexOf('?');
        int h = trimmed.indexOf('#');
        if (q >= 0) cut = Math.min(cut, q);
        if (h >= 0) cut = Math.min(cut, h);
        return trimmed.substring(0, cut);
    }
}
