package com.localjobagent.controller;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.TriageBreakdown;
import com.localjobagent.service.JobStats;
import com.localjobagent.service.Settings;
import com.localjobagent.service.SettingsService;
import com.localjobagent.service.StatsRow;
import com.localjobagent.service.StatsService;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(InsightsController.class)
class InsightsControllerTest {

    @Autowired MockMvc mvc;
    @MockBean StatsService stats;
    @MockBean SettingsService settings;
    @MockBean JobWorkflowOrchestrator orchestrator;
    @MockBean com.localjobagent.service.SavedSearchService savedSearches;

    final Settings defaults = new Settings("Germany, Netherlands", List.of("junior", "intern"), 2);

    @BeforeEach
    void setUp() {
        when(settings.current()).thenReturn(defaults);
        when(settings.defaults()).thenReturn(defaults);
        when(settings.overridden()).thenReturn(List.of());
    }

    @Test
    void statsPageShowsFunnelChartsAndSkills() throws Exception {
        when(stats.compute()).thenReturn(sample());

        String html = mvc.perform(get("/stats"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Jobs found per week")))
                .andExpect(content().string(containsString("Passed triage")))
                .andExpect(content().string(containsString("Skills you are missing most often")))
                .andExpect(content().string(containsString("Kubernetes")))
                .andExpect(content().string(containsString("Average score by component")))
                .andExpect(content().string(containsString("href=\"/settings\"")))
                .andReturn().getResponse().getContentAsString();
        String dump = System.getProperty("dashboard.dump.stats");
        if (dump != null) Files.writeString(Path.of(dump), html);
    }

    @Test
    void statsPageWithNoJobs() throws Exception {
        when(stats.compute()).thenReturn(JobStats.from(List.of(), LocalDate.of(2026, 12, 8)));
        mvc.perform(get("/stats"))
                .andExpect(content().string(containsString("No jobs yet")))
                .andExpect(content().string(not(containsString("Jobs found per week"))));
    }

    @Test
    void settingsPageShowsCurrentValuesDefaultsAndConfiguration() throws Exception {
        when(settings.current()).thenReturn(new Settings("Estonia", List.of("junior"), 3));
        when(settings.overridden()).thenReturn(List.of("triage.target-countries"));
        when(savedSearches.enabledCount()).thenReturn(7L);
        String html = mvc.perform(get("/settings"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"Estonia\"")))
                .andExpect(content().string(containsString("value=\"3\"")))
                .andExpect(content().string(containsString("Default: <span>Germany, Netherlands</span>")))
                .andExpect(content().string(containsString("Changed from default")))
                .andExpect(content().string(containsString("Reset to defaults")))
                .andExpect(content().string(containsString("Ollama model")))
                .andExpect(content().string(containsString("<span class=\"tabular-nums\">7</span>\n            <span>searches enabled</span>")))
                .andExpect(content().string(containsString("href=\"/searches\"")))
                .andExpect(content().string(not(containsString("disabled=\"disabled\""))))
                .andReturn().getResponse().getContentAsString();
        String dump = System.getProperty("dashboard.dump.settings");
        if (dump != null) Files.writeString(Path.of(dump), html);
    }

    @Test
    void savingValidSettings() throws Exception {
        mvc.perform(post("/settings").param("countries", "Estonia, Germany")
                        .param("keywords", "junior\ntrainee").param("parallelism", "3"))
                .andExpect(redirectedUrl("/settings"))
                .andExpect(flash().attribute("message", "Settings saved. The next run uses them."));
        verify(settings).save(new Settings("Estonia, Germany", List.of("junior", "trainee"), 3));
    }

    @Test
    void invalidInputIsShownAgainWithAnError() throws Exception {
        mvc.perform(post("/settings").param("countries", "Estonia").param("keywords", "").param("parallelism", "12"))
                .andExpect(flash().attribute("error", "Parallel LLM workers must be a whole number from 1 to 8."))
                .andExpect(flash().attribute("form", new InsightsController.SettingsForm("Estonia", "", "12")));
        mvc.perform(post("/settings").param("countries", " , ").param("parallelism", "2"))
                .andExpect(flash().attribute("error", "Enter at least one target country."));
        verify(settings, never()).save(any());

        mvc.perform(get("/settings")
                        .flashAttr("form", new InsightsController.SettingsForm("Estonia", "", "12"))
                        .flashAttr("error", "Parallel LLM workers must be a whole number from 1 to 8."))
                .andExpect(content().string(containsString("value=\"12\"")))
                .andExpect(content().string(containsString("from 1 to 8.")));
    }

    @Test
    void nothingChangesWhileARunIsActive() throws Exception {
        when(orchestrator.isRunning()).thenReturn(true);
        mvc.perform(post("/settings").param("countries", "Estonia").param("parallelism", "2"))
                .andExpect(flash().attribute("error", "A run is in progress. Save again when it has finished."));
        mvc.perform(post("/settings/reset"))
                .andExpect(flash().attribute("error", "A run is in progress. Reset again when it has finished."));
        verify(settings, never()).save(any());
        verify(settings, never()).reset();
        mvc.perform(get("/settings")).andExpect(content().string(containsString("disabled=\"disabled\"")))
                .andExpect(content().string(containsString("A run is in progress. Settings can be changed")));
    }

    @Test
    void reset() throws Exception {
        mvc.perform(post("/settings/reset")).andExpect(redirectedUrl("/settings"));
        verify(settings).reset();
    }

    /** A plausible few months of data, for the rendering test and the screenshot. */
    static JobStats sample() {
        Random rnd = new Random(7);
        LocalDate today = LocalDate.of(2026, 12, 8);
        String[] skills = {"Java", "Spring Boot", "Kafka", "PostgreSQL", "Docker", "Microservices", "REST"};
        String[] missing = {"Kubernetes", "Go", "Terraform", "AWS", "German", "Python", "GraphQL", "Scala"};
        List<StatsRow> rows = new ArrayList<>();
        for (int i = 0; i < 260; i++) {
            LocalDate day = today.minusDays(rnd.nextInt(84));
            if (rnd.nextInt(10) < 6) { rows.add(new StatsRow(ApplicationStatus.AUTO_REJECTED, 0, day.atTime(9, 0), null, true)); continue; }
            int score = Math.min(100, Math.max(5, (int) (58 + rnd.nextGaussian() * 16)));
            List<String> matched = new ArrayList<>();
            for (String s : skills) if (rnd.nextInt(10) < 6) matched.add(s);
            List<String> miss = new ArrayList<>();
            for (int k = 0; k < missing.length; k++) if (rnd.nextInt(missing.length * 2) < missing.length - k) miss.add(missing[k]);
            var b = new TriageBreakdown(Math.min(35, score * 35 / 100 + rnd.nextInt(4)), Math.min(25, score / 4), Math.min(15, score * 15 / 100 + 2),
                    rnd.nextInt(8), rnd.nextInt(9), rnd.nextInt(4) + 1, "ELIGIBLE", "POSSIBLE", "GOOD", "APPLY", matched, miss, List.of());
            ApplicationStatus st = score <= 60 ? ApplicationStatus.AUTO_REJECTED
                    : new ApplicationStatus[]{ApplicationStatus.PENDING_REVIEW, ApplicationStatus.PENDING_REVIEW, ApplicationStatus.APPROVED,
                    ApplicationStatus.APPLIED, ApplicationStatus.APPLIED, ApplicationStatus.REJECTED, ApplicationStatus.INTERVIEWING}[rnd.nextInt(7)];
            rows.add(new StatsRow(st, score, day.atTime(9, 0), b, false));
        }
        rows.add(new StatsRow(ApplicationStatus.OFFERED, 88, today.minusDays(30).atTime(9, 0), null, false));
        return JobStats.from(rows, today);
    }
}
