package com.localjobagent.service;

import com.localjobagent.entity.AppSetting;
import com.localjobagent.repository.AppSettingRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SettingsServiceTest {

    AppSettingRepository repo = mock(AppSettingRepository.class);

    SettingsService service() {
        return new SettingsService(repo, "Germany, Netherlands", List.of("Junior", " intern "), 2);
    }

    @Test
    void defaultsWhenNothingIsStored() {
        when(repo.findAll()).thenReturn(List.of());
        Settings s = service().current();
        assertEquals("Germany, Netherlands", s.targetCountries());
        assertEquals(List.of("junior", "intern"), s.excludedTitleKeywords());
        assertEquals(2, s.llmParallelism());
    }

    @Test
    void storedValuesOverrideAndBadOnesFallBack() {
        when(repo.findAll()).thenReturn(List.of(
                new AppSetting(SettingsService.COUNTRIES, "Estonia"),
                new AppSetting(SettingsService.KEYWORDS, "trainee\nworking student"),
                new AppSetting(SettingsService.PARALLELISM, "lots")));
        SettingsService svc = service();
        Settings s = svc.current();
        assertEquals("Estonia", s.targetCountries());
        assertEquals(List.of("trainee", "working student"), s.excludedTitleKeywords());
        assertEquals(2, s.llmParallelism());
        assertEquals(List.of(SettingsService.COUNTRIES, SettingsService.KEYWORDS), svc.overridden());
    }

    @Test
    void saveStoresOnlyWhatDiffersFromDefaultsAndRefreshesTheCache() {
        when(repo.findAll()).thenReturn(List.of());
        SettingsService svc = service();
        svc.current();

        svc.save(new Settings("Germany, Netherlands", List.of("junior", "intern"), 4));

        verify(repo).deleteById(SettingsService.COUNTRIES);
        verify(repo).deleteById(SettingsService.KEYWORDS);
        verify(repo).save(argThat((AppSetting a) -> a.getName().equals(SettingsService.PARALLELISM) && a.getValue().equals("4")));
        assertEquals(4, svc.current().llmParallelism());
        verify(repo, times(1)).findAll(); // no reload: cache was updated
    }

    @Test
    void resetDeletesEverything() {
        when(repo.findAll()).thenReturn(List.of(new AppSetting(SettingsService.PARALLELISM, "6")));
        SettingsService svc = service();
        assertEquals(6, svc.current().llmParallelism());
        svc.reset();
        verify(repo).deleteAllById(SettingsService.NAMES);
        verify(repo, never()).deleteAll();
        assertEquals(2, svc.current().llmParallelism());
        assertTrue(svc.overridden().isEmpty());
    }

    @Test
    void settingsNormaliseInput() {
        Settings s = new Settings(" Germany ,, Netherlands,Germany\n", List.of("Junior", "junior", " "), 99);
        assertEquals("Germany, Netherlands", s.targetCountries());
        assertEquals(List.of("junior"), s.excludedTitleKeywords());
        assertEquals(Settings.MAX_PARALLELISM, s.llmParallelism());
        assertEquals(1, new Settings("x", null, 0).llmParallelism());
    }

    @Test
    void preFilterAndPromptFollowTheCurrentSettings() {
        when(repo.findAll()).thenReturn(List.of());
        SettingsService svc = service();
        JobPreFilter filter = new JobPreFilter(svc);
        var job = new JobScraperService.ScrapedJob("Trainee Developer", "Acme", "desc", "https://x/1");
        assertTrue(filter.rejectionReason(job).isEmpty());

        ResumeService resume = mock(ResumeService.class);
        when(resume.getMasterResumePlainText()).thenReturn("RESUME");
        TriagePromptBuilder prompt = new TriagePromptBuilder(resume, svc, "Bangladesh", "6+");
        String before = prompt.systemPrompt();
        assertTrue(before.contains("Target countries: Germany, Netherlands."));
        assertSame(before, prompt.systemPrompt(), "same prompt object while settings are unchanged");

        svc.save(new Settings("Estonia", List.of("trainee"), 2));

        assertTrue(filter.rejectionReason(job).isPresent());
        assertTrue(prompt.systemPrompt().contains("Target countries: Estonia."));
        assertTrue(prompt.systemPrompt().contains("RESUME"));
    }
}
