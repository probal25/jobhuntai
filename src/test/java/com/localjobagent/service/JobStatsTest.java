package com.localjobagent.service;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.TriageBreakdown;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static com.localjobagent.entity.ApplicationStatus.*;
import static org.junit.jupiter.api.Assertions.*;

class JobStatsTest {

    // Tuesday; its week starts Monday 7 Dec 2026
    static final LocalDate TODAY = LocalDate.of(2026, 12, 8);

    static StatsRow row(ApplicationStatus status, int score, LocalDate day, TriageBreakdown b, boolean preFiltered) {
        return new StatsRow(status, score, day.atTime(10, 0), b, preFiltered);
    }

    static TriageBreakdown bd(int technical, List<String> matched, List<String> missing) {
        return new TriageBreakdown(technical, 20, 10, 5, 5, 5, "ELIGIBLE", "CONFIRMED", "GOOD", "APPLY",
                matched, missing, List.of());
    }

    @Test
    void emptyDatabase() {
        JobStats s = JobStats.from(List.of(), TODAY);
        assertTrue(s.isEmpty());
        assertEquals(12, s.weeks().size());
        assertTrue(s.components().isEmpty());
        assertEquals(0, s.funnel().get(0).percent());
    }

    @Test
    void funnelCountsEachStageAndLaterOnesButNotRejected() {
        List<StatsRow> rows = new ArrayList<>();
        for (int i = 0; i < 6; i++) rows.add(row(AUTO_REJECTED, 0, TODAY, null, true));      // pre-filter
        for (int i = 0; i < 2; i++) rows.add(row(AUTO_REJECTED, 40, TODAY, null, false));    // triage
        rows.add(row(PENDING_REVIEW, 70, TODAY, null, false));
        rows.add(row(APPROVED, 80, TODAY, null, false));
        rows.add(row(APPLIED, 80, TODAY, null, false));
        rows.add(row(INTERVIEWING, 85, TODAY, null, false));
        rows.add(row(OFFERED, 90, TODAY, null, false));
        rows.add(row(REJECTED, 75, TODAY, null, false));
        JobStats s = JobStats.from(rows, TODAY);

        assertEquals(14, s.total());
        assertEquals(6, s.preFiltered());
        assertEquals(2, s.rejectedByTriage());
        assertEquals(List.of(14L, 6L, 4L, 3L, 2L, 1L), s.funnel().stream().map(JobStats.Bar::count).toList());
        assertEquals(List.of("Found", "Passed triage", "Approved", "Applied", "Interviewing", "Offered"),
                s.funnel().stream().map(JobStats.Bar::label).toList());
        assertEquals(43, s.funnel().get(1).share()); // 6 of 14
        assertEquals(8, s.triaged(), "pre-filter rejections are not triaged");
    }

    @Test
    void weeksStartOnMondayAndOldJobsFallOff() {
        List<StatsRow> rows = List.of(
                row(PENDING_REVIEW, 70, LocalDate.of(2026, 12, 7), null, false),   // this week (Monday)
                row(PENDING_REVIEW, 70, LocalDate.of(2026, 12, 8), null, false),   // this week
                row(PENDING_REVIEW, 70, LocalDate.of(2026, 12, 6), null, false),   // last week (Sunday)
                row(PENDING_REVIEW, 70, LocalDate.of(2026, 9, 21), null, false),   // first of the 12 weeks
                row(PENDING_REVIEW, 70, LocalDate.of(2026, 9, 20), null, false),   // the Sunday before: not shown
                new StatsRow(PENDING_REVIEW, 70, null, null, false));
        List<JobStats.Bar> weeks = JobStats.from(rows, TODAY).weeks();

        assertEquals("21 Sep", weeks.get(0).label());
        assertEquals("7 Dec", weeks.get(11).label());
        assertEquals(1, weeks.get(0).count());
        assertEquals(1, weeks.get(10).count());
        assertEquals(2, weeks.get(11).count());
        assertEquals(100, weeks.get(11).percent());
        assertEquals(50, weeks.get(10).percent());
        assertEquals(4, weeks.stream().mapToLong(JobStats.Bar::count).sum());
    }

    @Test
    void scoreBucketsExcludePreFilterAndEmphasiseFromSixty() {
        List<StatsRow> rows = List.of(
                row(AUTO_REJECTED, 0, TODAY, null, true),
                row(AUTO_REJECTED, 59, TODAY, null, false),
                row(PENDING_REVIEW, 60, TODAY, null, false),
                row(PENDING_REVIEW, 100, TODAY, null, false),
                row(PENDING_REVIEW, 95, TODAY, null, false));
        List<JobStats.Bar> b = JobStats.from(rows, TODAY).scoreBuckets();

        assertEquals(10, b.size());
        assertEquals(0, b.get(0).count(), "pre-filtered score 0 is not a triage score");
        assertEquals(1, b.get(5).count());
        assertEquals(1, b.get(6).count());
        assertEquals(2, b.get(9).count(), "100 goes in the last bucket");
        assertEquals("90-100", b.get(9).label());
        assertFalse(b.get(5).emphasis());
        assertTrue(b.get(6).emphasis());
    }

    @Test
    void componentAveragesAndTopSkillsAreCaseInsensitive() {
        List<StatsRow> rows = List.of(
                row(PENDING_REVIEW, 80, TODAY, bd(30, List.of("Java", "Kafka"), List.of("Go", "Terraform")), false),
                row(PENDING_REVIEW, 80, TODAY, bd(20, List.of("java", "Spring"), List.of("go")), false),
                row(PENDING_REVIEW, 80, TODAY, bd(25, List.of("Java"), List.of("GO", "go")), false),  // dup in one job counts once
                row(PENDING_REVIEW, 80, TODAY, null, false));
        JobStats s = JobStats.from(rows, TODAY);

        assertEquals(3, s.withBreakdown());
        JobStats.Meter technical = s.components().get(0);
        assertEquals("Technical skills", technical.label());
        assertEquals(25.0, technical.value());
        assertEquals(71, technical.percent()); // 25 / 35

        JobStats.Bar topMissing = s.missingSkills().get(0);
        assertEquals("go", topMissing.label().toLowerCase());
        assertEquals(3, topMissing.count());
        assertEquals(100, topMissing.share());
        assertEquals("Terraform", s.missingSkills().get(1).label());
        assertEquals(33, s.missingSkills().get(1).percent());

        assertEquals("Java", s.matchedSkills().get(0).label(), "most frequent spelling wins");
        assertEquals(3, s.matchedSkills().get(0).count());
    }
}
