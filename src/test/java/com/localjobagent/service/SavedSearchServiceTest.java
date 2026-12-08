package com.localjobagent.service;

import com.localjobagent.entity.AppSetting;
import com.localjobagent.entity.SavedSearch;
import com.localjobagent.repository.AppSettingRepository;
import com.localjobagent.repository.SavedSearchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** SavedSearchService over in-memory fakes of both repositories. */
class SavedSearchServiceTest {

    List<SavedSearch> rows = new ArrayList<>();
    Set<String> flags = new HashSet<>();
    SavedSearchRepository repo = mock(SavedSearchRepository.class);
    AppSettingRepository settings = mock(AppSettingRepository.class);
    ScraperConfig config = new ScraperConfig();
    SavedSearchService service;

    static final String A = "https://www.linkedin.com/jobs/search/?keywords=%22AI%20Engineer%22&location=Germany&sortBy=DD&f_TPR=r604800";
    static final String B = "https://www.linkedin.com/jobs/search/?keywords=Kafka&location=Netherlands&sortBy=DD";

    @BeforeEach
    void setUp() {
        when(repo.findAllByOrderByCreatedAtAscIdAsc()).thenAnswer(i -> List.copyOf(rows));
        when(repo.findByEnabledTrueOrderByCreatedAtAscIdAsc()).thenAnswer(i -> rows.stream().filter(SavedSearch::isEnabled).toList());
        when(repo.save(any())).thenAnswer(i -> {
            SavedSearch s = i.getArgument(0);
            if (s.getId() == null) { s.setId((long) rows.size() + 1); rows.add(s); }
            return s;
        });
        when(settings.existsById(anyString())).thenAnswer(i -> flags.contains(i.<String>getArgument(0)));
        when(settings.save(any())).thenAnswer(i -> { flags.add(i.<AppSetting>getArgument(0).getName()); return i.getArgument(0); });
        config.setEndpointList(List.of(A, "https://www.indeed.com/jobs?q=java", B, A));
        service = new SavedSearchService(repo, settings, config);
    }

    @Test
    void importsConfiguredUrlsOnceSkippingOthersAndDuplicates() {
        service.importConfiguredUrls();

        assertEquals(List.of(A, B), service.enabledUrls());
        assertTrue(flags.contains(SavedSearchService.IMPORTED_FLAG));

        rows.clear(); // the user deletes every search
        service.importConfiguredUrls();
        assertTrue(service.enabledUrls().isEmpty(), "not imported again");
    }

    @Test
    void addSkipsExistingAndBlankAndDisabledSearchesAreNotRun() {
        assertEquals(2, service.add(List.of(new SearchQuery("\"Go\"", "Berlin", 7), new SearchQuery("\"Rust\"", "", 7)), "go or rust"));
        assertEquals(0, service.add(List.of(new SearchQuery("\"Go\"", "Berlin", 7), new SearchQuery(" ", "x", 7)), null));
        assertEquals("go or rust", rows.get(0).getSourceText());

        when(repo.findById(1L)).thenReturn(java.util.Optional.of(rows.get(0)));
        service.setEnabled(1L, false);
        assertEquals(1, service.enabledUrls().size());
        assertTrue(service.enabledUrls().get(0).contains("Rust"));
    }
}
