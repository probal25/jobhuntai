package com.localjobagent.controller;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.entity.DeliveryStatus;
import com.localjobagent.service.ApprovalService;
import com.localjobagent.service.ResumeService;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import com.localjobagent.workflow.WorkflowStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.Sort;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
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
    @MockBean ApprovalService approvals;
    @MockBean ResumeService resumeService;
    @MockBean com.localjobagent.service.SavedSearchService savedSearches;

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
        when(savedSearches.enabledCount()).thenReturn(3L);
        when(orchestrator.startAsync()).thenReturn(false);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/run-workflow"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash()
                        .attribute("message", "A run is already in progress."));
    }

    @Test
    void runIsNotStartedWithoutEnabledSearches() throws Exception {
        when(savedSearches.enabledCount()).thenReturn(0L);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/run-workflow"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash()
                        .attribute("message", "No saved searches are enabled. Add or enable one on the Searches page."));
        verify(orchestrator, never()).startAsync();
    }

    @Test
    void everyStatusHasItsOwnTabWithItsOwnCount() throws Exception {
        when(repository.findByStatus(eq(ApplicationStatus.APPLIED), any(Sort.class))).thenReturn(List.of());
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
        when(repository.findByStatus(eq(ApplicationStatus.AUTO_REJECTED), any(Sort.class))).thenReturn(List.of(job));

        mvc.perform(get("/").param("status", "AUTO_REJECTED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Rejected automatically")))
                .andExpect(content().string(not(containsString("Tailored resume"))));
    }

    @Test
    void selectsRequestedJobOrTopOneAndShowsResumeAsPlainText() throws Exception {
        JobApplication top = job(1L, "Top Job", 90, "\\documentclass{article}\\begin{document}Built Kafka pipelines\\end{document}");
        JobApplication second = job(2L, "Second Job", 70, null);
        when(repository.findByStatus(eq(ApplicationStatus.PENDING_REVIEW), any(Sort.class))).thenReturn(List.of(top, second));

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

    // ------------------------------------------------------------------ 6.3 approve flow

    @Test
    void approveReturnsImmediatelyWithAnUndoLink() throws Exception {
        JobApplication j = job(5L, "Platform Engineer", 85, null);
        when(approvals.approve(5L)).thenReturn(Optional.of(j));

        mvc.perform(post("/decision/5").param("action", "approve"))
                .andExpect(redirectedUrl("/"))
                .andExpect(flash().attribute("undoId", 5L))
                .andExpect(flash().attribute("message",
                        "Approved \u201cPlatform Engineer\u201d. The PDF and email are being prepared in the background."));
        verify(approvals).approve(5L);
    }

    @Test
    void decisionOnAnAlreadyReviewedJobSaysSo() throws Exception {
        when(approvals.reject(5L)).thenReturn(Optional.empty());
        mvc.perform(post("/decision/5").param("action", "reject"))
                .andExpect(flash().attribute("message", "Job #5 is no longer awaiting review."))
                .andExpect(flash().attributeCount(1));
    }

    @Test
    void undoReturnsToTheTabItCameFromAndSelectsTheJob() throws Exception {
        JobApplication j = job(5L, "Platform Engineer", 85, null);
        when(approvals.undo(5L)).thenReturn(Optional.of(j)); // now PENDING_REVIEW again

        mvc.perform(post("/undo/5").param("fromStatus", "PENDING_REVIEW"))
                .andExpect(redirectedUrl("/?status=PENDING_REVIEW&id=5"))
                .andExpect(flash().attribute("message", "Moved \u201cPlatform Engineer\u201d back to Pending."));
    }

    @Test
    void flashUndoButtonIsRendered() throws Exception {
        when(repository.findByStatus(eq(ApplicationStatus.PENDING_REVIEW), any(Sort.class)))
                .thenReturn(List.of(job(1L, "Senior Java Engineer", 88, null), job(2L, "Backend Developer", 64, null)));
        String html = mvc.perform(get("/")
                        .flashAttr("message", "Approved \u201cPlatform Engineer\u201d. The PDF and email are being prepared in the background.")
                        .flashAttr("undoId", 42L))
                .andExpect(content().string(containsString("action=\"/undo/42\"")))
                .andExpect(content().string(containsString("data-key=\"u\"")))
                .andReturn().getResponse().getContentAsString();
        String dump = System.getProperty("dashboard.dump.flash");
        if (dump != null) Files.writeString(Path.of(dump), html);
    }

    @Test
    void retryRedirectsBackToTheJob() throws Exception {
        JobApplication j = approved(7L, DeliveryStatus.OK, DeliveryStatus.PENDING);
        when(approvals.retry(7L)).thenReturn(Optional.of(j));
        mvc.perform(post("/delivery/7/retry"))
                .andExpect(redirectedUrl("/?status=APPROVED&id=7"))
                .andExpect(flash().attribute("message", "Retrying in the background."));
    }

    @Test
    void deliveryJsonReportsProgress() throws Exception {
        when(repository.findById(7L)).thenReturn(Optional.of(approved(7L, DeliveryStatus.OK, DeliveryStatus.PENDING)));
        mvc.perform(get("/delivery/7"))
                .andExpect(jsonPath("$.pdf").value("OK"))
                .andExpect(jsonPath("$.email").value("PENDING"))
                .andExpect(jsonPath("$.inProgress").value(true));
        mvc.perform(get("/delivery/8")).andExpect(status().isNotFound());
    }

    @Test
    void pdfDownloadServesTheFileWithAReadableName() throws Exception {
        Path file = Files.createTempFile("resume", ".pdf");
        try {
            Files.writeString(file, "%PDF-1.5 test");
            JobApplication j = approved(7L, DeliveryStatus.OK, DeliveryStatus.OK);
            when(repository.findById(7L)).thenReturn(Optional.of(j));
            when(approvals.pdfFile(any())).thenReturn(Optional.of(file));

            mvc.perform(get("/jobs/7/resume.pdf"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "application/pdf"))
                    .andExpect(header().string("Content-Disposition", containsString("Resume-Acme-GmbH-Job-7.pdf")))
                    .andExpect(content().string("%PDF-1.5 test"));

            when(approvals.pdfFile(any())).thenReturn(Optional.empty());
            mvc.perform(get("/jobs/7/resume.pdf")).andExpect(status().isNotFound());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void approvedJobShowsDeliveryResultRetryDownloadAndUndo() throws Exception {
        JobApplication failed = approved(7L, DeliveryStatus.OK, DeliveryStatus.FAILED);
        failed.setDeliveryError("Email: 535-5.7.8 Username and Password not accepted.");
        JobApplication running = approved(8L, DeliveryStatus.PENDING, DeliveryStatus.PENDING);
        running.setTitle("Data Engineer");
        when(repository.findByStatus(eq(ApplicationStatus.APPROVED), any(Sort.class))).thenReturn(List.of(failed, running));

        String html = mvc.perform(get("/").param("status", "APPROVED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Resume delivery")))
                .andExpect(content().string(containsString("Retry email")))
                .andExpect(content().string(containsString("/jobs/7/resume.pdf")))
                .andExpect(content().string(containsString("Username and Password not accepted")))
                .andExpect(content().string(containsString("Move back to Pending")))
                .andExpect(content().string(containsString("Email failed")))       // list marker
                .andExpect(content().string(containsString("Preparing resume…")))  // list marker of job 8
                .andExpect(content().string(not(containsString("data-delivery-poll=\""))))
                .andReturn().getResponse().getContentAsString();
        String dump = System.getProperty("dashboard.dump.approved");
        if (dump != null) Files.writeString(Path.of(dump), html);

        mvc.perform(get("/").param("status", "APPROVED").param("id", "8"))
                .andExpect(content().string(containsString("data-delivery-poll=\"/delivery/8\"")))
                .andExpect(content().string(containsString("Compiling…")))
                .andExpect(content().string(containsString("Waiting for PDF")))
                .andExpect(content().string(not(containsString("Download PDF"))))
                .andDo(r -> {
                    String runningDump = System.getProperty("dashboard.dump.running");
                    if (runningDump != null) Files.writeString(Path.of(runningDump), r.getResponse().getContentAsString());
                });
    }

    // ------------------------------------------------------------------ 6.4 review UX

    @Test
    void searchAndMinScoreFilterTheListAndKeepTheViewInLinks() throws Exception {
        JobApplication kafka = job(1L, "Kafka Platform Engineer", 85, null);
        JobApplication react = job(2L, "React Developer", 72, null);
        react.setDescription("Frontend only");
        when(repository.findByStatus(eq(ApplicationStatus.PENDING_REVIEW), any(Sort.class))).thenReturn(List.of(kafka, react));

        mvc.perform(get("/").param("q", "kafka").param("sort", "newest"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("tracking-tight\">Kafka Platform Engineer</h1>")))
                .andExpect(content().string(not(containsString("React Developer"))))
                .andExpect(content().string(containsString("1 of 2")))
                // tab links and list links keep the search and sort
                .andExpect(content().string(containsString("href=\"/?status=APPLIED&amp;q=kafka&amp;sort=newest\"")))
                .andExpect(content().string(containsString("href=\"/?status=PENDING_REVIEW&amp;id=1&amp;q=kafka&amp;sort=newest\"")))
                // action forms carry it as hidden fields
                .andExpect(content().string(containsString("<input type=\"hidden\" name=\"q\" value=\"kafka\">")))
                .andDo(r -> {
                    String dump = System.getProperty("dashboard.dump.search");
                    if (dump != null) Files.writeString(Path.of(dump), r.getResponse().getContentAsString());
                });

        verify(repository).findByStatus(ApplicationStatus.PENDING_REVIEW,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        mvc.perform(get("/").param("min", "90"))
                .andExpect(content().string(containsString("No jobs match.")))
                .andExpect(content().string(containsString("0 of 2")))
                .andExpect(content().string(not(containsString("Nothing here"))));
    }

    @Test
    void plusSignsInTheSearchSurviveLinksAndRedirects() throws Exception {
        JobApplication cpp = job(1L, "C++ Engineer", 80, null);
        when(repository.findByStatus(eq(ApplicationStatus.PENDING_REVIEW), any(Sort.class))).thenReturn(List.of(cpp));
        mvc.perform(get("/").param("q", "c++"))
                .andExpect(content().string(containsString("href=\"/?status=PENDING_REVIEW&amp;id=1&amp;q=c%2B%2B\"")))
                .andExpect(content().string(containsString("tracking-tight\">C++ Engineer</h1>")));

        when(approvals.reject(1L)).thenReturn(Optional.of(cpp));
        mvc.perform(post("/decision/1").param("action", "reject").param("q", "c++"))
                .andExpect(redirectedUrl("/?q=c%2B%2B"));
    }

    @Test
    void redirectAfterAnActionKeepsTheView() throws Exception {
        when(approvals.reject(5L)).thenReturn(Optional.of(job(5L, "X", 50, null)));
        mvc.perform(post("/decision/5").param("action", "reject").param("q", "java").param("min", "70"))
                .andExpect(redirectedUrl("/?q=java&min=70"));
    }

    @Test
    void scoreBreakdownAndResumeChangesAreShown() throws Exception {
        String masterTex = new String(getClass().getResourceAsStream("/master-resume.tex").readAllBytes());
        when(resumeService.getMasterResumePlainText()).thenReturn(ResumeService.toPlainText(masterTex));
        String tailoredTex = masterTex
                .replace("Built and enhanced backend services for financial transactions",
                        "Built and scaled event-driven backend services on Kafka for financial transactions")
                .replace("Delivered SMS notification integrations for Bangladesh and Nigeria markets",
                        "Delivered SMS and push notification integrations for Bangladesh and Nigeria markets");

        JobApplication j = job(1L, "Senior Backend Engineer (Payments)", 78, tailoredTex);
        j.setCompany("Northwind Payments GmbH");
        j.setTriageBreakdown(new com.localjobagent.entity.TriageBreakdown(30, 19, 12, 8, 6, 3,
                "ELIGIBLE", "POSSIBLE", "GOOD", "CONDITIONAL",
                List.of("Java", "Spring Boot", "Kafka", "PostgreSQL"), List.of("Go", "Terraform"),
                List.of("German B2 preferred")));
        JobApplication old = job(2L, "Older Job", 66, null);
        when(repository.findByStatus(eq(ApplicationStatus.PENDING_REVIEW), any(Sort.class))).thenReturn(List.of(j, old));

        String html = mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Score breakdown")))
                .andExpect(content().string(containsString("Technical skills")))
                .andExpect(content().string(containsString("German B2 preferred")))
                .andExpect(content().string(containsString("Terraform")))
                .andExpect(content().string(containsString("Conditional")))
                .andExpect(content().string(containsString("data-tab=\"changes\"")))
                .andExpect(content().string(containsString(">scaled event-driven<")))
                .andExpect(content().string(containsString(">on Kafka<")))
                .andExpect(content().string(containsString("unchanged lines")))
                .andReturn().getResponse().getContentAsString();
        String dump = System.getProperty("dashboard.dump.review");
        if (dump != null) Files.writeString(Path.of(dump), html);

        mvc.perform(get("/").param("id", "2"))
                .andExpect(content().string(containsString("No score breakdown stored")))
                .andExpect(content().string(not(containsString("data-tab=\"changes\""))));
    }

    @Test
    void pdfCanBeShownInline() throws Exception {
        Path file = Files.createTempFile("resume", ".pdf");
        try {
            when(repository.findById(7L)).thenReturn(Optional.of(approved(7L, DeliveryStatus.OK, DeliveryStatus.OK)));
            when(approvals.pdfFile(any())).thenReturn(Optional.of(file));
            mvc.perform(get("/jobs/7/resume.pdf").param("inline", "true"))
                    .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline;")));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void detailShowsTheSearchThatFoundTheJob() throws Exception {
        JobApplication found = job(1L, "Senior Java", 80, null);
        found.setSavedSearchId(4L);
        JobApplication older = job(2L, "Older job", 70, null);
        when(repository.findByStatus(eq(ApplicationStatus.PENDING_REVIEW), any(Sort.class))).thenReturn(List.of(found, older));
        var search = new com.localjobagent.entity.SavedSearch(
                new com.localjobagent.service.SearchQuery("\"AI Engineer\" AND \"Java\"", "Germany", 7), null);
        search.setId(4L);
        when(savedSearches.find(4L)).thenReturn(java.util.Optional.of(search));

        mvc.perform(get("/").param("id", "1"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"/searches#search-4\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("&quot;AI Engineer&quot; AND &quot;Java&quot; · Germany</a>")));
        mvc.perform(get("/").param("id", "2"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("/searches#search-"))));
    }

    private static JobApplication approved(Long id, DeliveryStatus pdf, DeliveryStatus email) {
        JobApplication j = job(id, "Job " + id, 82, null);
        j.setStatus(ApplicationStatus.APPROVED);
        j.setPreviousStatus(ApplicationStatus.PENDING_REVIEW);
        j.setReviewedAt(LocalDateTime.of(2026, 12, 8, 9, 30));
        j.setPdfStatus(pdf);
        j.setEmailStatus(email);
        if (pdf == DeliveryStatus.OK) j.setPdfPath("/tmp/x.pdf");
        if (email == DeliveryStatus.OK || email == DeliveryStatus.FAILED) j.setDeliveredAt(LocalDateTime.of(2026, 12, 8, 9, 31));
        return j;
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
