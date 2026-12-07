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
import static org.mockito.Mockito.*;

class JobWorkflowOrchestratorTest {

    private final JobScraperService scraper = mock(JobScraperService.class);
    private final TriageAgent triage = mock(TriageAgent.class);
    private final ResumeAdapterAgent adapter = mock(ResumeAdapterAgent.class);
    private final JobApplicationRepository repo = mock(JobApplicationRepository.class);
    private final JobPreFilter preFilter = new JobPreFilter(List.of("junior"));

    private JobWorkflowOrchestrator orchestrator(int parallelism) {
        return new JobWorkflowOrchestrator(scraper, triage, repo, adapter, preFilter, parallelism);
    }

    @SuppressWarnings("unchecked")
    private void scraperEmits(List<JobScraperService.ScrapedJob> jobs) {
        doAnswer(inv -> {
            Predicate<String> known = inv.getArgument(0);
            Consumer<JobScraperService.ScrapedJob> sink = inv.getArgument(1);
            for (var j : jobs) {
                if (!known.test(j.link())) sink.accept(j);
            }
            return null;
        }).when(scraper).scrape(any(), any());
    }

    private static JobScraperService.ScrapedJob job(String title, String link) {
        return new JobScraperService.ScrapedJob(title, "Acme", "desc", link);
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
        assertFalse(byTitle.containsKey("Senior Kotlin"));
        assertFalse(byTitle.containsKey("Senior Scala"));
        assertTrue(summary.contains("2 failures"), summary);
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
                .when(scraper).scrape(any(), any());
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
}
