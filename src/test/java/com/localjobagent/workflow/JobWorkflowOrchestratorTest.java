package com.localjobagent.workflow;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.service.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class JobWorkflowOrchestratorTest {

    private final JobScraperService scraper = mock(JobScraperService.class);
    private final TriageAgent triage = mock(TriageAgent.class);
    private final ResumeAdapterAgent adapter = mock(ResumeAdapterAgent.class);
    private final JobApplicationRepository repo = mock(JobApplicationRepository.class);
    private final JobPreFilter preFilter = new JobPreFilter(List.of("junior"));

    private static final JobScraperService.SearchTarget SEARCH =
            new JobScraperService.SearchTarget(7L, "https://www.linkedin.com/jobs/search/?keywords=java");
    private final List<List<JobScraperService.Visit>> recorded = new java.util.concurrent.CopyOnWriteArrayList<>();

    private JobWorkflowOrchestrator orchestrator(int parallelism) {
        return new JobWorkflowOrchestrator(scraper, triage, repo, adapter, preFilter, parallelism, List.of(SEARCH), recorded::add);
    }

    /** The fake scraper emits the jobs (as found by SEARCH) and reports one visit. */
    @SuppressWarnings("unchecked")
    private void scraperEmits(List<JobScraperService.ScrapedJob> jobs) {
        doAnswer(inv -> {
            assertEquals(List.of(SEARCH), inv.getArgument(0));
            Predicate<String> known = inv.getArgument(1);
            Consumer<JobScraperService.ScrapedJob> sink = inv.getArgument(2);
            Consumer<JobScraperService.Visit> visits = inv.getArgument(3);
            int found = 0;
            for (var j : jobs) {
                if (!known.test(j.link())) { sink.accept(j); found++; }
            }
            visits.accept(new JobScraperService.Visit(SEARCH.searchId(), com.localjobagent.entity.VisitOutcome.OK,
                    jobs.size(), jobs.size() - found, found));
            return null;
        }).when(scraper).scrapeSearches(anyList(), any(), any(), any());
    }

    private static JobScraperService.ScrapedJob job(String title, String link) {
        return new JobScraperService.ScrapedJob(title, "Acme", "desc", link, SEARCH.searchId());
    }

    private static TriageResult result(boolean match, int score) {
        TriageResult r = new TriageResult();
        r.setMatch(match);
        r.setScore(score);
        r.setReasoning("because");
        return r;
    }

    @Test
    void routesJobsToTheRightStatusAndRetriesFailures() {
        when(repo.existsByLink("https://x/known")).thenReturn(true);
        scraperEmits(List.of(
                job("Senior Java", "https://x/1"),
                job("Junior Java", "https://x/2"),          // pre-filtered
                job("Senior Go", "https://x/3"),            // below threshold
                job("Senior Kotlin", "https://x/4"),        // triage failed -> not saved
                job("Senior Scala", "https://x/5"),         // tailoring failed -> not saved
                job("Senior Known", "https://x/known")));   // duplicate

        when(triage.evaluate(any())).thenAnswer(inv -> {
            String t = ((JobScraperService.ScrapedJob) inv.getArgument(0)).title();
            return switch (t) {
                case "Senior Java", "Senior Scala" -> result(true, 80);
                case "Senior Go" -> result(false, 40);
                default -> TriageResult.failed("ollama down");
            };
        });
        when(adapter.tailorResume(any(), any())).thenAnswer(inv ->
                "Senior Scala".equals(((JobScraperService.ScrapedJob) inv.getArgument(0)).title()) ? "" : "\\documentclass{x}...");

        String summary = orchestrator(2).runWorkflow();

        ArgumentCaptor<JobApplication> saved = ArgumentCaptor.forClass(JobApplication.class);
        verify(repo, times(3)).save(saved.capture());
        var byTitle = saved.getAllValues().stream().collect(java.util.stream.Collectors.toMap(JobApplication::getTitle, a -> a));
        assertEquals(ApplicationStatus.PENDING_REVIEW, byTitle.get("Senior Java").getStatus());
        assertEquals(ApplicationStatus.AUTO_REJECTED, byTitle.get("Junior Java").getStatus());
        assertEquals(ApplicationStatus.AUTO_REJECTED, byTitle.get("Senior Go").getStatus());
        assertNotNull(byTitle.get("Senior Java").getTriageBreakdown(), "breakdown stored for review");
        assertNotNull(byTitle.get("Senior Go").getTriageBreakdown(), "and for triage rejections");
        assertNull(byTitle.get("Junior Java").getTriageBreakdown(), "pre-filter rejections have none");
        assertFalse(byTitle.containsKey("Senior Kotlin"));
        assertFalse(byTitle.containsKey("Senior Scala"));
        assertTrue(summary.contains("2 failures"), summary);
        assertTrue(summary.contains("1 of 1 searches checked"), summary);
        assertEquals(7L, byTitle.get("Senior Java").getSavedSearchId(), "job remembers the search that found it");
        assertEquals(List.of(List.of(new JobScraperService.Visit(7L, com.localjobagent.entity.VisitOutcome.OK, 6, 1, 5))), recorded);
        assertTrue(summary.contains("1 already known"), summary);
        assertTrue(summary.contains("triage n=4") && summary.contains("tailor n=2"), summary);
    }

    @Test
    void workersRunConcurrently() throws Exception {
        scraperEmits(List.of(job("A", "https://x/a"), job("B", "https://x/b")));
        CountDownLatch bothInside = new CountDownLatch(2);
        AtomicInteger overlapped = new AtomicInteger();
        when(triage.evaluate(any())).thenAnswer(inv -> {
            bothInside.countDown();
            if (bothInside.await(3, TimeUnit.SECONDS)) overlapped.incrementAndGet();
            return result(false, 10);
        });

        orchestrator(2).runWorkflow();
        assertEquals(2, overlapped.get(), "both triage calls should have been in flight together");
    }

    @Test
    void secondRunIsRejectedWhileOneIsActive() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(inv -> { started.countDown(); release.await(5, TimeUnit.SECONDS); return null; })
                .when(scraper).scrapeSearches(anyList(), any(), any(), any());
        var o = orchestrator(1);

        Thread t = new Thread(o::runWorkflow);
        t.start();
        assertTrue(started.await(3, TimeUnit.SECONDS));
        assertTrue(o.isRunning());
        assertEquals("Workflow already running", o.runWorkflow());
        release.countDown();
        t.join(3000);
        assertFalse(o.isRunning());
    }

    @Test
    void statusShowsLiveProgressThenLastRun() throws Exception {
        CountDownLatch inTriage = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        scraperEmits(List.of(job("Junior Java", "https://x/j"), job("Senior Java", "https://x/s")));
        when(triage.evaluate(any())).thenAnswer(inv -> {
            inTriage.countDown();
            release.await(5, TimeUnit.SECONDS);
            return result(true, 80);
        });
        when(adapter.tailorResume(any(), any())).thenReturn("\\documentclass{x}");
        var o = orchestrator(1);

        assertEquals("IDLE", o.status().phase());
        assertNull(o.status().lastRun());

        assertTrue(o.startAsync());
        assertFalse(o.startAsync(), "second start must be refused while the first is active");
        assertTrue(o.status().running(), "running must be visible immediately after startAsync");

        assertTrue(inTriage.await(3, TimeUnit.SECONDS));
        WorkflowStatus live = o.status();
        assertTrue(live.running());
        assertEquals("PROCESSING", live.phase());
        assertEquals(2, live.current().scraped());
        assertEquals(1, live.current().processed());   // the pre-filtered junior job
        assertEquals(1, live.current().preFiltered());

        release.countDown();
        for (int i = 0; i < 100 && o.isRunning(); i++) Thread.sleep(20);
        WorkflowStatus done = o.status();
        assertFalse(done.running());
        assertEquals("IDLE", done.phase());
        assertEquals(1, done.lastRun().saved());
        assertNull(done.lastRun().error());
        assertTrue(done.lastRun().summary().startsWith("Workflow complete"));
    }

    @Test
    void runWithoutEnabledSearchesStopsWithAClearError() {
        var o = new JobWorkflowOrchestrator(scraper, triage, repo, adapter, preFilter, 1, List.of(), recorded::add);
        assertThrows(IllegalStateException.class, o::runWorkflow);
        assertTrue(o.status().lastRun().error().startsWith("No saved searches are enabled"));
        verifyNoInteractions(scraper);
    }

    @Test
    void failingToStoreVisitResultsDoesNotFailTheRun() {
        scraperEmits(List.of());
        var o = new JobWorkflowOrchestrator(scraper, triage, repo, adapter, preFilter, 1, List.of(SEARCH),
                v -> { throw new IllegalStateException("db down"); });
        assertTrue(o.runWorkflow().startsWith("Workflow complete"));
    }

    @Test
    void abortedRunIsReportedAsError() {
        doThrow(new IllegalStateException("login wall")).when(scraper).scrapeSearches(anyList(), any(), any(), any());
        var o = orchestrator(1);
        assertThrows(IllegalStateException.class, o::runWorkflow);
        assertEquals("login wall", o.status().lastRun().error());
        assertFalse(o.isRunning());
    }
}
