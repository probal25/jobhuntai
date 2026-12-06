package com.localjobagent.workflow;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.service.JobPreFilter;
import com.localjobagent.service.JobScraperService;
import com.localjobagent.service.LinkNormalizer;
import com.localjobagent.service.ResumeAdapterAgent;
import com.localjobagent.service.TriageAgent;
import com.localjobagent.service.TriageResult;
import com.localjobagent.service.ResumeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * WORKFLOW ORCHESTRATOR
 * <p>
 * Coordinates the multi-agent pipeline:
 * <p>
 * [Scraper Agent]  --jobs-->  [Triage Agent] --match?--> [Resume Adapter Agent]
 * |                                                        |
 * +------------------>  [H2 Storage via JPA]  <------------+
 * <p>
 * Triggered manually via the dashboard button, or automatically on a cron.
 */
@Service
public class JobWorkflowOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(JobWorkflowOrchestrator.class);

    private final JobScraperService scraper;
    private final TriageAgent triageAgent;
    private final JobApplicationRepository repository;
    private final ResumeAdapterAgent resumeAdapter;
    private final JobPreFilter preFilter;

    /** Matches JobApplication.description column length. */
    private static final int MAX_DESCRIPTION = 8000;

    public JobWorkflowOrchestrator(JobScraperService scraper,
                                   TriageAgent triageAgent,
                                   JobApplicationRepository repository,
                                   ResumeService resumeService,
                                   OllamaChatModel chatModel,
                                   JobPreFilter preFilter) {
        this.preFilter = preFilter;
        this.scraper = scraper;
        this.triageAgent = triageAgent;
        this.repository = repository;
        this.resumeAdapter = new ResumeAdapterAgent(chatModel, resumeService);
    }

    /**
     * Asynchronous entry point for the pipeline.
     * Uses CompletableFuture to run the process in a separate thread.
     */
    @Async
    public CompletableFuture<Void> runWorkflowAsync() {
        log.info("=== Async Workflow run started ===");
        try {
            runWorkflow();
        } catch (Exception e) {
            log.error("Critical error during async workflow: {}", e.getMessage());
        }
        return CompletableFuture.completedFuture(null);
    }

    /**
     * Core logic of the pipeline.
     * Deliberately NOT @Transactional: LLM calls take minutes and must not hold a
     * DB connection/transaction open. Each job is saved independently.
     */
    public String runWorkflow() {
        log.info("=== Workflow run started ===");

        List<JobScraperService.ScrapedJob> scrapedJobs = scraper.scrapeJobs();
        int saved = 0, tailored = 0, duplicates = 0, preFiltered = 0, belowThreshold = 0, failed = 0;
        Set<String> seenThisRun = new HashSet<>();

        for (JobScraperService.ScrapedJob job : scrapedJobs) {
            try {
                String link = LinkNormalizer.normalize(job.link());

                // --- De-duplication (this run + database) ---------------------
                if (!seenThisRun.add(link) || repository.existsByLink(link)) {
                    duplicates++;
                    continue;
                }

                // --- Step 1: cheap rule-based pre-filter ----------------------
                Optional<String> rejection = preFilter.rejectionReason(job);
                if (rejection.isPresent()) {
                    log.info("Workflow: '{}' rejected - {}", job.title(), rejection.get());
                    save(job, link, ApplicationStatus.AUTO_REJECTED, 0, rejection.get(), null);
                    preFiltered++;
                    continue;
                }

                // --- Step 2: Triage Agent -------------------------------------
                TriageResult triage = triageAgent.evaluate(job);

                if (triage.isFailed()) {
                    // LLM/parse error: not saved, so the job is retried on the next run.
                    log.warn("Workflow: triage failed for '{}' - {}", job.title(), triage.getReasoning());
                    failed++;
                    continue;
                }

                if (!triage.isMatch()) {
                    log.info("Workflow: '{}' scored {}% - below threshold, skipping",
                            job.title(), triage.getScore());
                    save(job, link, ApplicationStatus.AUTO_REJECTED,
                            triage.getScore(), triage.getReasoning(), null);
                    belowThreshold++;
                    continue;
                }

                // --- Step 3: Resume Adapter Agent -----------------------------
                String markdown = resumeAdapter.tailorResume(job, triage);
                if (markdown.isBlank()) {
                    // Not saved on purpose: the job is retried on the next run.
                    failed++;
                    continue;
                }
                tailored++;

                // --- Step 4: Persist -------------------------------------------
                save(job, link, ApplicationStatus.PENDING_REVIEW,
                        triage.getScore(), triage.getReasoning(), markdown);
                saved++;
            } catch (Exception e) {
                failed++;
                log.error("Workflow: job '{}' failed - {}", job.title(), e.getMessage(), e);
            }
        }

        String summary = ("Workflow complete: %d scraped, %d saved for review, %d tailored, "
                + "%d pre-filtered, %d below threshold, %d duplicates, %d failures")
                .formatted(scrapedJobs.size(), saved, tailored,
                        preFiltered, belowThreshold, duplicates, failed);
        log.info("=== {} ===", summary);
        return summary;
    }

    private void save(JobScraperService.ScrapedJob job, String link, ApplicationStatus status,
                      int score, String reasoning, String resume) {
        JobApplication entity = new JobApplication();
        entity.setTitle(job.title());
        entity.setCompany(job.company());
        entity.setDescription(truncate(job.description(), MAX_DESCRIPTION));
        entity.setLink(link);
        entity.setMatchScore(score);
        entity.setTriageReasoning(reasoning);
        entity.setTailoredResume(resume);
        entity.setStatus(status);
        repository.save(entity);
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) return value;
        return value.substring(0, max);
    }

//    @Scheduled(cron = "0 0 * * * *")
//    public void scheduledRun() {
//        log.info("Cron trigger fired - starting scheduled workflow run");
//        runWorkflow();
//    }
}
