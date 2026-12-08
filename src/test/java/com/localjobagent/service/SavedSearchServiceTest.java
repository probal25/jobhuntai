package com.localjobagent.service;

import com.localjobagent.entity.AppSetting;
import com.localjobagent.entity.SavedSearch;
import com.localjobagent.entity.VisitOutcome;
import com.localjobagent.repository.AppSettingRepository;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.repository.SavedSearchRepository;
import com.localjobagent.service.JobScraperService.Visit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** SavedSearchService over in-memory fakes of the repositories. */
class SavedSearchServiceTest {

    List<SavedSearch> rows = new ArrayList<>();
    Map<String, String> appSettings = new HashMap<>();
    SavedSearchRepository repo = mock(SavedSearchRepository.class);
    AppSettingRepository settings = mock(AppSettingRepository.class);
    JobApplicationRepository jobs = mock(JobApplicationRepository.class);
    ScraperConfig config = new ScraperConfig();
    SavedSearchService service;

    static final String A = "https://www.linkedin.com/jobs/search/?keywords=%22AI%20Engineer%22&location=Germany&sortBy=DD&f_TPR=r604800";
    static final String B = "https://www.linkedin.com/jobs/search/?keywords=Kafka&location=Netherlands&sortBy=DD";

    @BeforeEach
    void setUp() {
        when(repo.findAllByOrderByCreatedAtAscIdAsc()).thenAnswer(i -> List.copyOf(rows));
        when(repo.findByEnabledTrueOrderByCreatedAtAscIdAsc()).thenAnswer(i -> rows.stream().filter(SavedSearch::isEnabled).toList());
        when(repo.findById(anyLong())).thenAnswer(i -> rows.stream().filter(r -> r.getId().equals(i.getArgument(0))).findFirst());
        when(repo.save(any())).thenAnswer(i -> {
            SavedSearch s = i.getArgument(0);
            if (s.getId() == null) { s.setId((long) rows.size() + 1); rows.add(s); }
            return s;
        });
        when(settings.existsById(anyString())).thenAnswer(i -> appSettings.containsKey(i.<String>getArgument(0)));
        when(settings.findById(anyString())).thenAnswer(i -> Optional.ofNullable(appSettings.get(i.<String>getArgument(0)))
                .map(v -> new AppSetting(i.getArgument(0), v)));
        when(settings.save(any())).thenAnswer(i -> {
            AppSetting a = i.getArgument(0);
            appSettings.put(a.getName(), a.getValue());
            return a;
        });
        config.setEndpointList(List.of(A, "https://www.indeed.com/jobs?q=java", B, A));
        service = new SavedSearchService(repo, settings, config, jobs);
    }

    private void addSearches(String... keywords) {
        for (String k : keywords) service.add(List.of(new SearchQuery("\"" + k + "\"", "Berlin", 7)), null);
    }

    private List<Long> runOrder() {
        return service.targetsForRun().stream().map(JobScraperService.SearchTarget::searchId).toList();
    }

    @Test
    void importsConfiguredUrlsOnceSkippingOthersAndDuplicates() {
        service.importConfiguredUrls();

        assertEquals(List.of(A, B), service.enabledUrls());
        assertTrue(appSettings.containsKey(SavedSearchService.IMPORTED_FLAG));

        rows.clear(); // the user deletes every search
        service.importConfiguredUrls();
        assertTrue(service.enabledUrls().isEmpty(), "not imported again");
    }

    @Test
    void addSkipsExistingAndBlankAndDisabledSearchesAreNotRun() {
        assertEquals(2, service.add(List.of(new SearchQuery("\"Go\"", "Berlin", 7), new SearchQuery("\"Rust\"", "", 7)), "go or rust"));
        assertEquals(0, service.add(List.of(new SearchQuery("\"Go\"", "Berlin", 7), new SearchQuery(" ", "x", 7)), null));
        assertEquals("go or rust", rows.get(0).getSourceText());

        service.setEnabled(1L, false);
        assertEquals(1, service.enabledUrls().size());
        assertTrue(service.enabledUrls().get(0).contains("Rust"));
        assertEquals(List.of(2L), runOrder());
    }

    @Test
    void nextRunStartsAtTheFirstSearchNotReached() {
        addSearches("A", "B", "C", "D");
        assertEquals(List.of(1L, 2L, 3L, 4L), runOrder());

        service.recordRun(List.of(
                new Visit(1L, VisitOutcome.OK, 25, 20, 5),
                new Visit(2L, VisitOutcome.CUT_SHORT, 25, 0, 35),
                new Visit(3L, VisitOutcome.NOT_VISITED, 0, 0, 0),
                new Visit(4L, VisitOutcome.NOT_VISITED, 0, 0, 0)));
        assertEquals(List.of(3L, 4L, 1L, 2L), runOrder());

        // everything reached: the start moves one along
        service.recordRun(List.of(
                new Visit(3L, VisitOutcome.OK, 10, 10, 0), new Visit(4L, VisitOutcome.OK, 10, 10, 0),
                new Visit(1L, VisitOutcome.OK, 10, 10, 0), new Visit(2L, VisitOutcome.OK, 10, 10, 0)));
        assertEquals(List.of(4L, 1L, 2L, 3L), runOrder());

        // the start search is deleted: the next one by id takes its place, wrapping round
        rows.removeIf(s -> s.getId() == 4L);
        assertEquals(List.of(1L, 2L, 3L), runOrder());
    }

    @Test
    void rotationHelpers() {
        assertNull(SavedSearchService.nextStart(List.of(new Visit(1L, VisitOutcome.OK, 1, 0, 1))), "one search: keep");
        assertEquals(3L, SavedSearchService.nextStart(List.of(
                new Visit(1L, VisitOutcome.LOGIN_WALL, 0, 0, 0), new Visit(3L, VisitOutcome.NOT_VISITED, 0, 0, 0))));
        assertTrue(SavedSearchService.rotate(List.of(), 5L).isEmpty());
    }

    @Test
    void visitsUpdateTheSearchAndItsEmptyStreak() {
        addSearches("A");
        SavedSearch s = rows.get(0);

        service.recordRun(List.of(new Visit(1L, VisitOutcome.OK, 25, 22, 3)));
        assertEquals(VisitOutcome.OK, s.getLastOutcome());
        assertEquals(25, s.getLastCards());
        assertEquals(22, s.getLastKnown());
        assertEquals(3, s.getLastNew());
        assertEquals(0, s.getEmptyStreak());
        assertNotNull(s.getLastRunAt());

        service.recordRun(List.of(new Visit(1L, VisitOutcome.OK, 25, 25, 0)));
        service.recordRun(List.of(new Visit(1L, VisitOutcome.NO_CARDS, 0, 0, 0)));
        assertEquals(2, s.getEmptyStreak());

        // not reached / login wall: outcome shown, numbers and streak kept
        LocalDateTime checked = s.getLastRunAt();
        service.recordRun(List.of(new Visit(1L, VisitOutcome.NOT_VISITED, 0, 0, 0)));
        assertEquals(VisitOutcome.NOT_VISITED, s.getLastOutcome());
        assertEquals(2, s.getEmptyStreak());
        assertEquals(VisitOutcome.NOT_VISITED, s.getLastOutcome());
        assertEquals(0, s.getLastCards(), "numbers of the last real visit (no results) kept");
        assertEquals(checked, s.getLastRunAt());

        service.recordRun(List.of(new Visit(1L, VisitOutcome.OK, 25, 24, 1)));
        assertEquals(0, s.getEmptyStreak());

        // visits without a saved search (ad-hoc URLs) are ignored
        service.recordRun(List.of(new Visit(null, VisitOutcome.OK, 1, 0, 1)));
    }
}
