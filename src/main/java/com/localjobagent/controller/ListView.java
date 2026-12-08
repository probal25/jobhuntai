package com.localjobagent.controller;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import org.springframework.data.domain.Sort;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.StringJoiner;

/**
 * How the job list is shown: search text, sort order and minimum score. Bound from the query string
 * (and from hidden form fields on POSTs, so a redirect after an action keeps the same view).
 *
 * @param q    words that must all appear in the title, company or description (case-insensitive)
 * @param sort {@code score} (default), {@code newest} or {@code company}
 * @param min  minimum match score, or null for any
 */
public record ListView(String q, String sort, Integer min) {

    public ListView {
        q = q == null || q.isBlank() ? null : q.strip();
        sort = sort == null || !Arrays.asList("score", "newest", "company").contains(sort) ? "score" : sort;
        min = min == null || min <= 0 ? null : Math.min(min, 100);
    }

    public static ListView defaults() {
        return new ListView(null, null, null);
    }

    /** True when anything narrows the list (the sort order does not). */
    public boolean isFiltered() {
        return q != null || min != null;
    }

    public Sort toSort() {
        return switch (sort) {
            case "newest" -> Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
            case "company" -> Sort.by(Sort.Order.asc("company"), Sort.Order.desc("matchScore"));
            default -> Sort.by(Sort.Order.desc("matchScore"), Sort.Order.desc("createdAt"));
        };
    }

    public boolean matches(JobApplication job) {
        if (min != null && job.getMatchScore() < min) return false;
        if (q == null) return true;
        String haystack = String.join("\n", nz(job.getTitle()), nz(job.getCompany()), nz(job.getDescription()))
                .toLowerCase(Locale.ROOT);
        return Arrays.stream(q.toLowerCase(Locale.ROOT).split("\\s+")).allMatch(haystack::contains);
    }

    /** Dashboard URL for a tab / job that keeps this view. Null status or id is left out. */
    public String url(ApplicationStatus status, Long id) {
        // Form encoding, so a '+' in the search ("c++") survives instead of turning into a space.
        StringJoiner query = new StringJoiner("&", "/?", "").setEmptyValue("/");
        if (status != null) query.add("status=" + status.name());
        if (id != null) query.add("id=" + id);
        if (q != null) query.add("q=" + URLEncoder.encode(q, StandardCharsets.UTF_8));
        if (!"score".equals(sort)) query.add("sort=" + sort);
        if (min != null) query.add("min=" + min);
        return query.toString();
    }

    /** URL of the same tab without search or score filter (keeps the sort). */
    public String clearedUrl(ApplicationStatus status) {
        return new ListView(null, sort, null).url(status, null);
    }

    /** Adds the non-default view parameters to a redirect. */
    public void addTo(RedirectAttributes redirect) {
        if (q != null) redirect.addAttribute("q", q);
        if (!"score".equals(sort)) redirect.addAttribute("sort", sort);
        if (min != null) redirect.addAttribute("min", min);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
