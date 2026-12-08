package com.localjobagent.service;

import com.localjobagent.entity.SavedSearch;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** A saved search with its results, as listed on the Searches page. */
public record SearchRow(SavedSearch search, SearchYield yield, String lastRun, String note) {

    /** Runs in a row without a new job before the page points it out. */
    public static final int EMPTY_RUNS_NOTE = 3;
    /** Triaged jobs needed before "none passed triage" is pointed out. */
    public static final int MIN_TRIAGED_NOTE = 5;

    public enum Sort {
        ADDED, USEFUL, LEAST_USEFUL;

        public static Sort parse(String value) {
            if (value == null) return ADDED;
            return switch (value) {
                case "useful" -> USEFUL;
                case "least-useful" -> LEAST_USEFUL;
                default -> ADDED;
            };
        }
    }

    public static List<SearchRow> rows(List<SavedSearch> searches, Map<Long, SearchYield> yields,
                                       Sort sort, LocalDateTime now) {
        List<SearchRow> rows = searches.stream()
                .map(s -> {
                    SearchYield y = yields.getOrDefault(s.getId(), SearchYield.NONE);
                    return new SearchRow(s, y, lastRun(s, now), note(s, y));
                })
                .toList();
        // Useful = brought jobs that passed triage, then jobs at all, then new jobs last time.
        Comparator<SearchRow> useful = Comparator.<SearchRow>comparingInt(r -> r.yield().passed())
                .thenComparingInt(r -> r.yield().found())
                .thenComparingInt(r -> r.search().getLastNew() == null ? 0 : r.search().getLastNew());
        // Searches with nothing to judge yet (never checked, no jobs) go last either way.
        Comparator<SearchRow> judgedFirst = Comparator.comparing(r -> !r.hasResults());
        return switch (sort) {
            case ADDED -> rows;
            case USEFUL -> rows.stream().sorted(judgedFirst.thenComparing(useful.reversed())).toList();
            case LEAST_USEFUL -> rows.stream().sorted(judgedFirst.thenComparing(useful)).toList();
        };
    }

    /** True once the search has been checked at least once or has stored jobs. */
    public boolean hasResults() {
        return search.getLastRunAt() != null || yield.found() > 0;
    }

    static String lastRun(SavedSearch s, LocalDateTime now) {
        if (s.getLastOutcome() == null) return "Not run yet";
        String checked = s.getLastRunAt() == null ? null
                : "Checked " + ago(s.getLastRunAt(), now) + ": " + s.getLastCards() + plural(s.getLastCards(), " result", " results")
                  + ", " + s.getLastNew() + " new";
        if (s.getLastOutcome().lookedAtResults()) {
            return s.getLastOutcome() == com.localjobagent.entity.VisitOutcome.CUT_SHORT
                    ? checked + " (stopped at the per-run limit)" : checked;
        }
        String last = "Last run: " + s.getLastOutcome().label();
        return checked == null ? last : last + ". " + checked;
    }

    static String note(SavedSearch s, SearchYield y) {
        if (s.getEmptyStreak() >= EMPTY_RUNS_NOTE) {
            return "Nothing new in the last " + s.getEmptyStreak() + " runs";
        }
        if (y.triaged() >= MIN_TRIAGED_NOTE && y.passed() == 0) {
            return "None of its " + y.triaged() + " scored jobs passed triage";
        }
        return null;
    }

    static String ago(LocalDateTime then, LocalDateTime now) {
        long minutes = Math.max(0, Duration.between(then, now).toMinutes());
        if (minutes < 1) return "just now";
        if (minutes < 60) return minutes + " min ago";
        long hours = minutes / 60;
        if (hours < 24) return hours + " h ago";
        long days = hours / 24;
        return days == 1 ? "yesterday" : days + " days ago";
    }

    private static String plural(Integer n, String one, String many) {
        return n != null && n == 1 ? one : many;
    }
}
