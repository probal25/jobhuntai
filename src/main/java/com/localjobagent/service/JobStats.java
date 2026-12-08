package com.localjobagent.service;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.TriageBreakdown;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.localjobagent.entity.ApplicationStatus.*;

/**
 * Figures for the stats page, computed from one {@link StatsRow} per stored job.
 *
 * <p>Pipeline stages count jobs that are at that stage <em>or a later one</em> now. A REJECTED job is
 * counted in no stage after "Passed triage": the database keeps only the current status, so how far a
 * rejected job got is unknown.
 */
public record JobStats(
        int total,
        Map<ApplicationStatus, Long> byStatus,
        int preFiltered,
        int rejectedByTriage,
        List<Bar> funnel,
        List<Bar> weeks,
        List<Bar> scoreBuckets,
        int triaged,
        List<Meter> components,
        int withBreakdown,
        List<Bar> missingSkills,
        List<Bar> matchedSkills) {

    /** Triage needs more than this score (plus the eligibility checks) to send a job to review. */
    public static final int FIT_THRESHOLD = TriageDecision.FIT_THRESHOLD;

    static final int WEEKS = 12;
    static final int TOP_SKILLS = 10;

    /**
     * One bar. {@code percent} is relative to the largest bar of its chart (for drawing);
     * {@code share} is the bar's share of a whole where that means something (else -1).
     */
    public record Bar(String label, long count, int percent, int share, boolean emphasis) {}

    /** One row of a meter list: average {@code value} out of {@code max}. */
    public record Meter(String label, double value, int max, int percent) {}

    public long count(ApplicationStatus status) {
        return byStatus.getOrDefault(status, 0L);
    }

    public boolean isEmpty() {
        return total == 0;
    }

    public static JobStats from(List<StatsRow> rows, LocalDate today) {
        Map<ApplicationStatus, Long> byStatus = new EnumMap<>(ApplicationStatus.class);
        for (ApplicationStatus s : ApplicationStatus.values()) byStatus.put(s, 0L);
        rows.forEach(r -> byStatus.merge(r.status(), 1L, Long::sum));

        int total = rows.size();
        int preFiltered = (int) rows.stream().filter(StatsRow::preFiltered).count();
        int autoRejected = byStatus.get(AUTO_REJECTED).intValue();

        List<StatsRow> triagedRows = rows.stream().filter(r -> !r.preFiltered()).toList();
        List<TriageBreakdown> breakdowns = rows.stream().map(StatsRow::breakdown).filter(b -> b != null).toList();

        return new JobStats(total, byStatus, preFiltered, autoRejected - preFiltered,
                funnel(byStatus, total), weeks(rows, today), scoreBuckets(triagedRows), triagedRows.size(),
                components(breakdowns), breakdowns.size(),
                topSkills(breakdowns, TriageBreakdown::missingSkills), topSkills(breakdowns, TriageBreakdown::matchedSkills));
    }

    private static List<Bar> funnel(Map<ApplicationStatus, Long> s, int total) {
        long offered = s.get(OFFERED);
        long interviewing = s.get(INTERVIEWING) + offered;
        long applied = s.get(APPLIED) + interviewing;
        long approved = s.get(APPROVED) + applied;
        long passed = total - s.get(AUTO_REJECTED);
        Map<String, Long> stages = new LinkedHashMap<>();
        stages.put("Found", (long) total);
        stages.put("Passed triage", passed);
        stages.put("Approved", approved);
        stages.put("Applied", applied);
        stages.put("Interviewing", interviewing);
        stages.put("Offered", offered);
        return stages.entrySet().stream()
                .map(e -> new Bar(e.getKey(), e.getValue(), pct(e.getValue(), total), pct(e.getValue(), total), false))
                .toList();
    }

    /** Jobs found per week (Monday to Sunday), the last {@link #WEEKS} weeks up to the current one. */
    private static List<Bar> weeks(List<StatsRow> rows, LocalDate today) {
        LocalDate thisWeek = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate first = thisWeek.minusWeeks(WEEKS - 1);
        long[] counts = new long[WEEKS];
        for (StatsRow r : rows) {
            if (r.createdAt() == null) continue;
            LocalDate week = r.createdAt().toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            int i = (int) java.time.temporal.ChronoUnit.WEEKS.between(first, week);
            if (i >= 0 && i < WEEKS) counts[i]++;
        }
        long max = java.util.Arrays.stream(counts).max().orElse(0);
        List<Bar> bars = new ArrayList<>();
        for (int i = 0; i < WEEKS; i++) {
            LocalDate start = first.plusWeeks(i);
            String label = start.getDayOfMonth() + " " + start.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH);
            bars.add(new Bar(label, counts[i], pct(counts[i], max), -1, false));
        }
        return bars;
    }

    /** Ten buckets 0-9 ... 90-100 over triaged jobs; buckets from 60 up are emphasised. */
    private static List<Bar> scoreBuckets(List<StatsRow> triaged) {
        long[] counts = new long[10];
        triaged.forEach(r -> counts[Math.max(0, Math.min(9, r.matchScore() / 10))]++);
        long max = java.util.Arrays.stream(counts).max().orElse(0);
        List<Bar> bars = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String label = i == 9 ? "90-100" : (i * 10) + "-" + (i * 10 + 9);
            bars.add(new Bar(label, counts[i], pct(counts[i], max), pct(counts[i], triaged.size()), i * 10 >= FIT_THRESHOLD));
        }
        return bars;
    }

    private static List<Meter> components(List<TriageBreakdown> breakdowns) {
        if (breakdowns.isEmpty()) return List.of();
        List<TriageBreakdown.Component> first = breakdowns.get(0).components();
        List<Meter> meters = new ArrayList<>();
        for (int i = 0; i < first.size(); i++) {
            int idx = i;
            double avg = breakdowns.stream().mapToInt(b -> b.components().get(idx).value()).average().orElse(0);
            int max = first.get(i).max();
            meters.add(new Meter(first.get(i).label(), Math.round(avg * 10) / 10.0, max,
                    (int) Math.round(100 * avg / max)));
        }
        return meters;
    }

    /** Most common skills, case-insensitive; shown with the spelling seen most often. */
    private static List<Bar> topSkills(List<TriageBreakdown> breakdowns, Function<TriageBreakdown, List<String>> skills) {
        Map<String, Map<String, Long>> byKey = breakdowns.stream()
                .flatMap(b -> distinctIgnoringCase(skills.apply(b)).stream())
                .collect(Collectors.groupingBy(s -> s.toLowerCase(Locale.ROOT),
                        Collectors.groupingBy(Function.identity(), Collectors.counting())));
        List<Bar> bars = byKey.values().stream()
                .map(spellings -> {
                    long n = spellings.values().stream().mapToLong(Long::longValue).sum();
                    String label = spellings.entrySet().stream()
                            .max(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                            .orElseThrow().getKey();
                    return new Bar(label, n, 0, pct(n, breakdowns.size()), false);
                })
                .sorted(java.util.Comparator.comparingLong(Bar::count).reversed().thenComparing(Bar::label))
                .limit(TOP_SKILLS)
                .toList();
        long max = bars.isEmpty() ? 0 : bars.get(0).count();
        return bars.stream().map(b -> new Bar(b.label(), b.count(), pct(b.count(), max), b.share(), false)).toList();
    }

    /** A job listing "Go" and "go" counts once (first spelling kept). */
    private static java.util.Collection<String> distinctIgnoringCase(List<String> skills) {
        Map<String, String> byKey = new LinkedHashMap<>();
        skills.stream().map(String::strip).filter(s -> !s.isEmpty())
                .forEach(s -> byKey.putIfAbsent(s.toLowerCase(Locale.ROOT), s));
        return byKey.values();
    }

    private static int pct(long part, long whole) {
        return whole <= 0 ? 0 : (int) Math.round(100.0 * part / whole);
    }
}
