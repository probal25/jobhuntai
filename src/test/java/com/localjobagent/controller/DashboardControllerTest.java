package com.localjobagent.controller;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.service.EmailService;
import com.localjobagent.service.PdfGeneratorService;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import com.localjobagent.workflow.WorkflowStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

@WebMvcTest(DashboardController.class)
class DashboardControllerTest {

    @Autowired MockMvc mvc;
    @MockBean JobApplicationRepository repository;
    @MockBean JobWorkflowOrchestrator orchestrator;
    @MockBean PdfGeneratorService pdf;
    @MockBean EmailService email;

    @org.junit.jupiter.api.BeforeEach
    void idleByDefault() {
        when(orchestrator.status()).thenReturn(new WorkflowStatus(false, "IDLE", null, null));
    }

    @Test
    void statusEndpointReturnsJsonAndRunButtonIsDisabledWhileRunning() throws Exception {
        var progress = new WorkflowStatus.Progress(java.time.Instant.parse("2026-12-07T10:00:00Z"), 12, 5, 2, 1, 1, 3, 0);
        when(orchestrator.status()).thenReturn(new WorkflowStatus(true, "SCRAPING", progress, null));

        mvc.perform(get("/status"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.running").value(true))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.phase").value("SCRAPING"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.current.scraped").value(12))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.current.startedAt").value("2026-12-07T10:00:00Z"));

        mvc.perform(get("/"))
                .andExpect(content().string(containsString("disabled")))
                .andExpect(content().string(containsString("Running…")));
    }

    @Test
    void runIsNotStartedTwice() throws Exception {
        when(orchestrator.startAsync()).thenReturn(false);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/run-workflow"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash()
                        .attribute("message", "A run is already in progress."));
    }

    @Test
    void everyStatusHasItsOwnTabWithItsOwnCount() throws Exception {
        when(repository.findByStatusOrderByMatchScoreDesc(ApplicationStatus.APPLIED)).thenReturn(List.of());
        when(repository.countByStatus(ApplicationStatus.PENDING_REVIEW)).thenReturn(11L);
        when(repository.countByStatus(ApplicationStatus.APPLIED)).thenReturn(7L);
        when(repository.countByStatus(ApplicationStatus.OFFERED)).thenReturn(2L);
        when(repository.countByStatus(ApplicationStatus.AUTO_REJECTED)).thenReturn(93L);

        mvc.perform(get("/").param("status", "APPLIED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("status=AUTO_REJECTED")))
                .andExpect(content().string(containsString("status=OFFERED")))
                .andExpect(content().string(containsString("Auto-rejected")))
                .andExpect(content().string(containsString(">93<")))
                .andExpect(content().string(containsString(">11<")))
                .andExpect(content().string(containsString(">7<")))
                // the displayed list is empty, so the count must NOT come from the list size
                .andExpect(content().string(not(containsString("H2"))))
                .andExpect(content().string(containsString("/vendor/tailwind-play.js")));
    }

    @Test
    void autoRejectedCardRendersWithoutResumePanel() throws Exception {
        JobApplication job = new JobApplication();
        job.setTitle("Staff Engineer");
        job.setCompany("Acme");
        job.setLink("https://x/1");
        job.setMatchScore(20);
        job.setStatus(ApplicationStatus.AUTO_REJECTED);
        job.setDescription("desc");
        when(repository.findByStatusOrderByMatchScoreDesc(ApplicationStatus.AUTO_REJECTED)).thenReturn(List.of(job));

        mvc.perform(get("/").param("status", "AUTO_REJECTED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Rejected automatically")))
                .andExpect(content().string(not(containsString("Tailored resume"))));
    }

    @Test
    void selectsRequestedJobOrTopOneAndShowsResumeAsPlainText() throws Exception {
        JobApplication top = job(1L, "Top Job", 90, "\\documentclass{article}\\begin{document}Built Kafka pipelines\\end{document}");
        JobApplication second = job(2L, "Second Job", 70, null);
        when(repository.findByStatusOrderByMatchScoreDesc(ApplicationStatus.PENDING_REVIEW)).thenReturn(List.of(top, second));

        String html = mvc.perform(get("/")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(html.contains("Tailored resume"));
        org.junit.jupiter.api.Assertions.assertTrue(html.contains("Built Kafka pipelines"));
        org.junit.jupiter.api.Assertions.assertTrue(html.contains("<h1 class=\"text-xl font-semibold tracking-tight\">Top Job</h1>"));

        String second2 = mvc.perform(get("/").param("id", "2")).andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(second2.contains("tracking-tight\">Second Job</h1>"));
        org.junit.jupiter.api.Assertions.assertFalse(second2.contains("Tailored resume"));

        String dump = System.getProperty("dashboard.dump");
        if (dump != null) java.nio.file.Files.writeString(java.nio.file.Path.of(dump), html);
    }

    private static JobApplication job(Long id, String title, int score, String resume) {
        JobApplication j = new JobApplication();
        j.setId(id);
        j.setTitle(title);
        j.setCompany("Acme GmbH");
        j.setLink("https://example.com/" + id);
        j.setMatchScore(score);
        j.setStatus(ApplicationStatus.PENDING_REVIEW);
        j.setTriageReasoning("Strong Java/Spring match; Berlin, visa sponsorship mentioned; senior level fits.");
        j.setDescription("We are looking for a backend engineer.\n\nResponsibilities:\n- Build services\n- Own Kafka pipelines");
        j.setTailoredResume(resume);
        return j;
    }
}
