package com.localjobagent.service;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.SavedSearch;
import com.localjobagent.entity.VisitOutcome;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SearchRowTest {

    static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);

    static SavedSearch search(long id) {
        SavedSearch s = new SavedSearch(new SearchQuery("\"S" + id + "\"", "Berlin", 7), null);
        s.setId(id);
        return s;
    }

    @Test
    void yieldCountsFoundTriagedPassedAppliedAndAverage() {
        Map<Long, SearchYield> y = SearchYield.from(List.of(
                new SearchJobRow(1L, ApplicationStatus.AUTO_REJECTED, 0, true),     // pre-filtered
                new SearchJobRow(1L, ApplicationStatus.AUTO_REJECTED, 40, false),   // below threshold
                new SearchJobRow(1L, ApplicationStatus.PENDING_REVIEW, 70, false),
                new SearchJobRow(1L, ApplicationStatus.INTERVIEWING, 90, false),
                new SearchJobRow(2L, ApplicationStatus.AUTO_REJECTED, 0, true),
                new SearchJobRow(null, ApplicationStatus.APPLIED, 80, false)));     // older job, no search
        assertEquals(new SearchYield(4, 3, 2, 1, (40 + 70 + 90) / 3.0), y.get(1L));
        assertEquals(new SearchYield(1, 0, 0, 0, null), y.get(2L));
        assertEquals(2, y.size());
    }

    @Test
    void lastRunText() {
        SavedSearch s = search(1);
        assertEquals("Not run yet", SearchRow.lastRun(s, NOW));

        s.recordVisit(VisitOutcome.OK, 25, 22, 3, NOW.minusHours(2));
        assertEquals("Checked 2 h ago: 25 results, 3 new", SearchRow.lastRun(s, NOW));

        s.recordVisit(VisitOutcome.CUT_SHORT, 1, 0, 1, NOW.minusMinutes(5));
        assertEquals("Checked 5 min ago: 1 result, 1 new (stopped at the per-run limit)", SearchRow.lastRun(s, NOW));

        s.recordVisit(VisitOutcome.NOT_VISITED, 0, 0, 0, NOW);
        assertEquals("Last run: Not reached. Checked 5 min ago: 1 result, 1 new", SearchRow.lastRun(s, NOW));

        SavedSearch never = search(2);
        never.recordVisit(VisitOutcome.LOGIN_WALL, 0, 0, 0, NOW);
        assertEquals("Last run: Login wall", SearchRow.lastRun(never, NOW));

        assertEquals("yesterday", SearchRow.ago(NOW.minusHours(30), NOW));
        assertEquals("3 days ago", SearchRow.ago(NOW.minusDays(3), NOW));
        assertEquals("just now", SearchRow.ago(NOW.plusMinutes(1), NOW));
    }

    @Test
    void notesAfterThreeEmptyRunsOrFiveScoredJobsWithNonePassing() {
        SavedSearch s = search(1);
        for (int i = 0; i < 2; i++) s.recordVisit(VisitOutcome.OK, 10, 10, 0, NOW);
        assertNull(SearchRow.note(s, SearchYield.NONE));
        s.recordVisit(VisitOutcome.NO_CARDS, 0, 0, 0, NOW);
        assertEquals("Nothing new in the last 3 runs", SearchRow.note(s, SearchYield.NONE));

        SavedSearch weak = search(2);
        assertNull(SearchRow.note(weak, new SearchYield(6, 4, 0, 0, 30.0)));
        assertEquals("None of its 5 scored jobs passed triage", SearchRow.note(weak, new SearchYield(6, 5, 0, 0, 30.0)));
        assertNull(SearchRow.note(weak, new SearchYield(6, 5, 1, 0, 50.0)));
    }

    @Test
    void sortsByUsefulness() {
        SavedSearch a = search(1), b = search(2), c = search(3);
        Map<Long, SearchYield> y = Map.of(
                1L, new SearchYield(10, 10, 0, 0, 20.0),
                2L, new SearchYield(4, 4, 3, 1, 70.0),
                3L, new SearchYield(10, 10, 1, 0, 55.0));
        List<SavedSearch> all = List.of(a, b, c);
        assertEquals(List.of(1L, 2L, 3L), ids(SearchRow.rows(all, y, SearchRow.Sort.ADDED, NOW)));
        assertEquals(List.of(2L, 3L, 1L), ids(SearchRow.rows(all, y, SearchRow.Sort.USEFUL, NOW)));
        assertEquals(List.of(1L, 3L, 2L), ids(SearchRow.rows(all, y, SearchRow.Sort.LEAST_USEFUL, NOW)));
        assertEquals(SearchRow.Sort.ADDED, SearchRow.Sort.parse("nonsense"));
        assertEquals(SearchYield.NONE, SearchRow.rows(List.of(search(9)), y, SearchRow.Sort.ADDED, NOW).get(0).yield());

        // a search with nothing to judge yet is last in both directions, not "least useful"
        SavedSearch fresh = search(4), checkedEmpty = search(5);
        checkedEmpty.recordVisit(VisitOutcome.OK, 10, 10, 0, NOW);
        List<SavedSearch> withFresh = List.of(fresh, a, b, checkedEmpty);
        assertEquals(List.of(5L, 1L, 2L, 4L), ids(SearchRow.rows(withFresh, y, SearchRow.Sort.LEAST_USEFUL, NOW)));
        assertEquals(List.of(2L, 1L, 5L, 4L), ids(SearchRow.rows(withFresh, y, SearchRow.Sort.USEFUL, NOW)));
    }

    private static List<Long> ids(List<SearchRow> rows) {
        return rows.stream().map(r -> r.search().getId()).toList();
    }
}
