package com.localjobagent.workflow;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.service.JobPreFilter;
import com.localjobagent.service.JobScraperService;
import com.localjobagent.service.LinkNormalizer;
import com.localjobagent.service.ResumeAdapterAgent;
import com.localjobagent.service.SavedSearchService;
import com.localjobagent.service.SettingsService;
import com.localjobagent.service.TriageAgent;
import com.localjobagent.service.TriageResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * WORKFLOW ORCHESTRATOR
 * <p>
 * Pipeline: Scraper -> (pre-filter) -> Triage Agent -> Resume Adapter Agent -> persistence.
 * <p>
 * The scraper streams each finished job to a small worker pool, so triage and tailoring run
 * while scraping continues. The pool size should match OLLAMA_NUM_PARALLEL; Ollama serializes
 * requests beyond that anyway.
 * <p>
 * Triggered manually via the dashboard, or on a cron when {@code job.workflow.auto-run=true}
 * (see {@link WorkflowScheduler}). Only one run can be active at a time.
 */
@Service
public class JobWorkflowOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(JobWorkflowOrchestrator.class);

    /** Matches JobApplication.description column length. */
    private static final int MAX_DESCRIPTION = 8000;

    private final JobScraperService scraper;
    private final TriageAgent triageAgent;
    private final JobApplicationRepository repository;
    private final ResumeAdapterAgent resumeAdapter;
    private final JobPreFilter preFilter;
    /** Read at the start of each run (the settings page may change it between runs). */
    private final IntSupplier parallelism;
    /** Searches to visit, read at the start of each run (the enabled saved searches, rotated). */
    private final Supplier<List<JobScraperService.SearchTarget>> searches;
    /** Receives the visit results after scraping. */
    private final Consumer<List<JobScraperService.Visit>> visitRecorder;
    private final AtomicBoolean running = new AtomicBoolean(false);

    // Dashboard status. Written by the run thread, read by GET /status.
    private volatile Stats currentStats;
    private volatile Instant currentStart;
    private volatile boolean scraping;
    private volatile WorkflowStatus.LastRun lastRun;

    private JobWorkflowOrchestrator(JobScraperService scraper,
                                    TriageAgent triageAgent,
                                    JobApplicationRepository repository,
                                    ResumeAdapterAgent resumeAdapter,
                                    JobPreFilter preFilter,
                                    IntSupplier parallelism,
                                    Supplier<List<JobScraperService.SearchTarget>> searches,
                                    Consumer<List<JobScraperService.Visit>> visitRecorder) {
        this.searches = searches;
        this.visitRecorder = visitRecorder;
        this.scraper = scraper;
        this.triageAgent = triageAgent;
        this.repository = repository;
        this.resumeAdapter = resumeAdapter;
        this.preFilter = preFilter;
        this.parallelism = () -> Math.max(1, parallelism.getAsInt());
    }

    @Autowired
    public JobWorkflowOrchestrator(JobScraperService scraper,
                                   TriageAgent triageAgent,
                                   JobApplicationRepository repository,
                                   ResumeAdapterAgent resumeAdapter,
                                   JobPreFilter preFilter,
                                   SettingsService settings,
                                   SavedSearchService savedSearches) {
        this(scraper, triageAgent, repository, resumeAdapter, preFilter,
                () -> settings.current().llmParallelism(), savedSearches::targetsForRun, savedSearches::recordRun);
    }

    /** Fixed parallelism and searches (tests). */
    JobWorkflowOrchestrator(JobScraperService scraper, TriageAgent triageAgent, JobApplicationRepository repository,
                            ResumeAdapterAgent resumeAdapter, JobPreFilter preFilter, int parallelism,
                            List<JobScraperService.SearchTarget> searches,
                            Consumer<List<JobScraperService.Visit>> visitRecorder) {
        this(scraper, triageAgent, repository, resumeAdapter, preFilter, () -> parallelism, () -> searches, visitRecorder);
    }

    /**
     * Dashboard entry point. Claims the single-run slot on the caller's thread (so the page loaded
     * right after the click already sees the run), then runs it in the background.
     *
     * @return false if a run was already active
     */
    public boolean startAsync() {
        if (!running.compareAndSet(false, true)) {
            return false;
        }
        Thread t = new Thread(() -> {
            try {
                log.info(runClaimed());
            } catch (Exception e) {
                log.error("Critical error during async workflow: {}", e.getMessage(), e);
            }
        }, "workflow-run");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /**
     * Runs the whole pipeline and returns a summary. If a run is already active, returns immediately.
     * Deliberately NOT @Transactional: LLM calls take minutes; each job is saved independently.
     */
    public String runWorkflow() {
        if (!running.compareAndSet(false, true)) {
            log.warn("Workflow: a run is already in progress; ignoring this request");
            return "Workflow already running";
        }
        return runClaimed();
    }

    /** Runs with the slot already claimed; always releases it. */
    private String runClaimed() {
        Stats stats = new Stats();
        Instant started = Instant.now();
        currentStats = stats;
        currentStart = started;
        scraping = true;
        try {
            String summary = execute(stats);
            lastRun = new WorkflowStatus.LastRun(started, Instant.now(), stats.saved.get(), stats.failed.get(), summary, null);
            return summary;
        } catch (RuntimeException e) {
            lastRun = new WorkflowStatus.LastRun(started, Instant.now(), stats.saved.get(), stats.failed.get(),
                    null, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            throw e;
        } finally {
            scraping = false;
            currentStats = null;
            running.set(false);
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    /** Point-in-time view for the dashboard. */
    public WorkflowStatus status() {
        Stats s = currentStats;
        if (!running.get()) {
            return new WorkflowStatus(false, "IDLE", null, lastRun);
        }
        if (s == null) {
            // Slot claimed by startAsync, the run thread has not initialised yet.
            return new WorkflowStatus(true, "STARTING", null, lastRun);
        }
        var progress = new WorkflowStatus.Progress(currentStart, s.scraped.get(), s.processed.get(), s.saved.get(),
                s.preFiltered.get(), s.belowThreshold.get(), s.duplicates.get(), s.failed.get());
        return new WorkflowStatus(true, scraping ? "SCRAPING" : "PROCESSING", progress, lastRun);
    }

    private String execute(Stats stats) {
        List<JobScraperService.SearchTarget> targets = searches.get();
        if (targets.isEmpty()) {
            throw new IllegalStateException("No saved searches are enabled. Add or enable one on the Searches page.");
        }
        int parallelism = this.parallelism.getAsInt();
        log.info("=== Workflow run started (llm-parallelism={}, searches={}) ===", parallelism, targets.size());
        long started = System.currentTimeMillis();

        Set<String> seenThisRun = ConcurrentHashMap.newKeySet();
        List<Future<?>> futures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(parallelism, r -> {
            Thread t = new Thread(r, "workflow-llm");
            t.setDaemon(true);
            return t;
        });
        // Backpressure: the scraper blocks when workers are saturated instead of queueing unboundedly.
        Semaphore slots = new Semaphore(parallelism * 2);

        long scrapeStart = System.nanoTime();
        List<JobScraperService.Visit> visits = Collections.synchronizedList(new ArrayList<>());
        try {
            scraper.scrapeSearches(
                    targets,
                    link -> {
                        boolean known = !seenThisRun.add(link) || repository.existsByLink(link);
                        if (known) stats.duplicates.incrementAndGet();
                        return known;
                    },
                    job -> {
                        stats.scraped.incrementAndGet();
                        slots.acquireUninterruptibly();
                        futures.add(pool.submit(() -> {
                            try {
                                processJob(job, stats);
                            } finally {
                                stats.processed.incrementAndGet();
                                slots.release();
                            }
                        }));
                    },
                    visits::add);
            recordVisits(visits);

            stats.scrapeMillis = (System.nanoTime() - scrapeStart) / 1_000_000;
            scraping = false;
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (ExecutionException e) {
                    stats.failed.incrementAndGet();
                    log.error("Workflow: worker crashed - {}", e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } finally {
            pool.shutdown();
        }

        long checked = visits.stream().filter(v -> v.outcome().lookedAtResults()).count();
        String summary = ("Workflow complete in %ds: %d of %d searches checked, %d new jobs scraped, %d saved for review, "
                + "%d pre-filtered, %d below threshold, %d already known, %d failures "
                + "[scrape %ds, triage %s, tailor %s]")
                .formatted((System.currentTimeMillis() - started) / 1000, checked, targets.size(),
                        stats.scraped.get(), stats.saved.get(),
                        stats.preFiltered.get(), stats.belowThreshold.get(), stats.duplicates.get(), stats.failed.get(),
                        stats.scrapeMillis / 1000, stats.triage.describe(), stats.tailor.describe());
        log.info("=== {} ===", summary);
        return summary;
    }

    /** Visit results are bookkeeping: a failure to store them must not fail the run. */
    private void recordVisits(List<JobScraperService.Visit> visits) {
        try {
            visitRecorder.accept(List.copyOf(visits));
        } catch (RuntimeException e) {
            log.error("Workflow: could not store per-search results - {}", e.getMessage());
        }
    }

    /** One job through pre-filter, triage, tailoring and persistence. Never throws. */
    void processJob(JobScraperService.ScrapedJob job, Stats stats) {
        try {
            String link = LinkNormalizer.normalize(job.link());

            Optional<String> rejection = preFilter.rejectionReason(job);
            if (rejection.isPresent()) {
                log.info("Workflow: '{}' rejected - {}", job.title(), rejection.get());
                save(job, link, ApplicationStatus.AUTO_REJECTED, 0, rejection.get(), null, null);
                stats.preFiltered.incrementAndGet();
                return;
            }

            long t0 = System.nanoTime();
            TriageResult triage = triageAgent.evaluate(job);
            stats.triage.record(System.nanoTime() - t0);
            if (triage.isFailed()) {
                // LLM/parse error: not saved, so the job is retried on the next run.
                log.warn("Workflow: triage failed for '{}' - {}", job.title(), triage.getReasoning());
                stats.failed.incrementAndGet();
                return;
            }
            if (!triage.isMatch()) {
                log.info("Workflow: '{}' scored {}% - below threshold, skipping", job.title(), triage.getScore());
                save(job, link, ApplicationStatus.AUTO_REJECTED, triage.getScore(), triage.getReasoning(), triage, null);
                stats.belowThreshold.incrementAndGet();
                return;
            }

            long t1 = System.nanoTime();
            String tex = resumeAdapter.tailorResume(job, triage);
            stats.tailor.record(System.nanoTime() - t1);
            if (tex.isBlank()) {
                // Not saved on purpose: the job is retried on the next run.
                stats.failed.incrementAndGet();
                return;
            }
            save(job, link, ApplicationStatus.PENDING_REVIEW, triage.getScore(), triage.getReasoning(), triage, tex);
            stats.saved.incrementAndGet();
        } catch (Exception e) {
            stats.failed.incrementAndGet();
            log.error("Workflow: job '{}' failed - {}", job.title(), e.getMessage(), e);
        }
    }

    private void save(JobScraperService.ScrapedJob job, String link, ApplicationStatus status,
                      int score, String reasoning, TriageResult triage, String resume) {
        JobApplication entity = new JobApplication();
        entity.setTitle(job.title());
        entity.setCompany(job.company());
        entity.setDescription(truncate(job.description(), MAX_DESCRIPTION));
        entity.setLink(link);
        entity.setMatchScore(score);
        entity.setTriageReasoning(reasoning);
        entity.setTriageBreakdown(triage == null ? null : triage.toBreakdown());
        entity.setTailoredResume(resume);
        entity.setStatus(status);
        entity.setSavedSearchId(job.searchId());
        repository.save(entity);
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) return value;
        return value.substring(0, max);
    }

    /** Thread-safe counters for one run. */
    static final class Stats {
        final AtomicInteger scraped = new AtomicInteger();
        final AtomicInteger processed = new AtomicInteger();
        final AtomicInteger saved = new AtomicInteger();
        final AtomicInteger preFiltered = new AtomicInteger();
        final AtomicInteger belowThreshold = new AtomicInteger();
        final AtomicInteger duplicates = new AtomicInteger();
        final AtomicInteger failed = new AtomicInteger();
        final Timing triage = new Timing();
        final Timing tailor = new Timing();
        volatile long scrapeMillis;
    }

    /** Call count and total time of one pipeline stage. */
    static final class Timing {
        private final LongAdder calls = new LongAdder();
        private final LongAdder nanos = new LongAdder();

        void record(long elapsedNanos) {
            calls.increment();
            nanos.add(elapsedNanos);
        }

        String describe() {
            long n = calls.sum();
            if (n == 0) return "n=0";
            return "n=%d avg %.1fs total %ds".formatted(n, nanos.sum() / 1e9 / n, nanos.sum() / 1_000_000_000L);
        }
    }
}
