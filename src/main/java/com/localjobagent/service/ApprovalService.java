package com.localjobagent.service;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.DeliveryStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Review decisions from the dashboard and the background resume delivery they trigger.
 *
 * <p>Approve marks the job APPROVED at once and queues the slow part (pdflatex, then SMTP) on a single
 * background thread. Each step's outcome is stored on the job ({@code pdfStatus}, {@code emailStatus},
 * {@code deliveryError}) so the dashboard can show it and offer a retry.
 *
 * <p>Every approve or retry increments {@code deliveryAttempt}. A background task writes its result only
 * if the job is still on the attempt it was started for (see
 * {@link JobApplicationRepository#recordDelivery}), so an undo, or an undo followed by a new approve,
 * is never overwritten by a task that was already running. An email that has already left cannot be
 * recalled by undo.
 */
@Service
public class ApprovalService {

    private static final Logger log = LoggerFactory.getLogger(ApprovalService.class);
    private static final int MAX_ERROR_LENGTH = 1900;

    private final JobApplicationRepository repository;
    private final PdfGeneratorService pdfGenerator;
    private final EmailService emailService;
    private final Executor executor;

    @Autowired
    public ApprovalService(JobApplicationRepository repository,
                           PdfGeneratorService pdfGenerator,
                           EmailService emailService) {
        this(repository, pdfGenerator, emailService, Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "resume-delivery");
            t.setDaemon(true);
            return t;
        }));
    }

    ApprovalService(JobApplicationRepository repository,
                    PdfGeneratorService pdfGenerator,
                    EmailService emailService,
                    Executor executor) {
        this.repository = repository;
        this.pdfGenerator = pdfGenerator;
        this.emailService = emailService;
        this.executor = executor;
    }

    // ------------------------------------------------------------------ decisions

    /** PENDING_REVIEW -> APPROVED and queue the PDF + email. Empty if the job is missing or not pending. */
    public Optional<JobApplication> approve(Long id) {
        return repository.findById(id)
                .filter(job -> job.getStatus() == ApplicationStatus.PENDING_REVIEW)
                .map(job -> {
                    moveTo(job, ApplicationStatus.APPROVED);
                    job.setPdfPath(null);
                    job.setPdfStatus(DeliveryStatus.PENDING);
                    job.setEmailStatus(DeliveryStatus.PENDING);
                    return queueDelivery(job);
                });
    }

    /** PENDING_REVIEW -> REJECTED. Empty if the job is missing or not pending. */
    public Optional<JobApplication> reject(Long id) {
        return repository.findById(id)
                .filter(job -> job.getStatus() == ApplicationStatus.PENDING_REVIEW)
                .map(job -> {
                    moveTo(job, ApplicationStatus.REJECTED);
                    return repository.save(job);
                });
    }

    /** Lifecycle move (e.g. APPROVED -> APPLIED); remembers the old status for undo. */
    public Optional<JobApplication> transition(Long id, ApplicationStatus next) {
        return repository.findById(id)
                .filter(job -> job.getStatus() != next)
                .map(job -> {
                    moveTo(job, next);
                    return repository.save(job);
                });
    }

    /**
     * One-step undo: restores {@code previousStatus}. Undoing an approve also drops the delivery result
     * and deletes the generated PDF. Empty if there is nothing to undo.
     */
    public Optional<JobApplication> undo(Long id) {
        return repository.findById(id)
                .filter(job -> job.getPreviousStatus() != null)
                .map(job -> {
                    ApplicationStatus restored = job.getPreviousStatus();
                    job.setStatus(restored);
                    job.setPreviousStatus(null);
                    if (restored == ApplicationStatus.PENDING_REVIEW) {
                        job.setReviewedAt(null);
                        clearDelivery(job);
                    }
                    return repository.save(job);
                });
    }

    /**
     * Re-runs the failed part of a delivery: the email only if the PDF is still on disk, otherwise both.
     * Empty if there is no finished, failed delivery for this job.
     */
    public Optional<JobApplication> retry(Long id) {
        return repository.findById(id)
                .filter(JobApplication::isDeliveryFailed)
                .map(job -> {
                    if (pdfFile(job).isEmpty()) {
                        job.setPdfPath(null);
                        job.setPdfStatus(DeliveryStatus.PENDING);
                    }
                    job.setEmailStatus(DeliveryStatus.PENDING);
                    return queueDelivery(job);
                });
    }

    /** The job's compiled PDF, if it exists and lies inside the configured output directory. */
    public Optional<Path> pdfFile(JobApplication job) {
        if (!job.isPdfAvailable()) return Optional.empty();
        Path path = Paths.get(job.getPdfPath()).toAbsolutePath().normalize();
        if (!path.startsWith(pdfGenerator.outputDir().normalize()) || !Files.isRegularFile(path)) {
            return Optional.empty();
        }
        return Optional.of(path);
    }

    // ------------------------------------------------------------------ background delivery

    private JobApplication queueDelivery(JobApplication job) {
        job.setDeliveryAttempt(job.getDeliveryAttempt() + 1);
        job.setDeliveryError(null);
        job.setDeliveredAt(null);
        JobApplication saved = repository.save(job);
        Long id = saved.getId();
        int attempt = saved.getDeliveryAttempt();
        executor.execute(() -> deliver(id, attempt));
        return saved;
    }

    /** Runs on the delivery thread. Never throws: every outcome is written to the job. */
    void deliver(Long id, int attempt) {
        try {
            JobApplication job = repository.findById(id).orElse(null);
            if (job == null || job.getDeliveryAttempt() != attempt || job.getPdfStatus() == null) {
                log.info("Delivery for job {} attempt {} is stale; skipped", id, attempt);
                return;
            }

            Path pdf = pdfFile(job).orElse(null);
            if (pdf == null) {
                try {
                    pdf = pdfGenerator.compile(job.getTailoredResume());
                } catch (Exception e) {
                    log.warn("Delivery for job {}: PDF failed - {}", id, e.getMessage());
                    repository.recordDelivery(id, attempt, DeliveryStatus.FAILED, null, DeliveryStatus.SKIPPED,
                            shorten("PDF: " + e.getMessage()), LocalDateTime.now());
                    return;
                }
                // Intermediate state: the dashboard can already offer the download while the email is sent.
                if (repository.recordDelivery(id, attempt, DeliveryStatus.OK, pdf.toString(),
                        DeliveryStatus.PENDING, null, null) == 0) {
                    log.info("Delivery for job {} was undone while compiling; PDF discarded", id);
                    deleteQuietly(pdf);
                    return;
                }
            }

            try {
                emailService.sendTailoredResume(job.getTitle(), job.getLink(), pdf);
                repository.recordDelivery(id, attempt, DeliveryStatus.OK, pdf.toString(), DeliveryStatus.OK,
                        null, LocalDateTime.now());
            } catch (Exception e) {
                log.warn("Delivery for job {}: email failed - {}", id, e.getMessage());
                repository.recordDelivery(id, attempt, DeliveryStatus.OK, pdf.toString(), DeliveryStatus.FAILED,
                        shorten("Email: " + e.getMessage()), LocalDateTime.now());
            }
        } catch (Exception e) {
            // e.g. the database is unreachable: the job stays PENDING until the next restart marks it failed
            log.error("Delivery for job {} attempt {} crashed", id, attempt, e);
        }
    }

    /** A restart kills queued and running deliveries; mark them failed so the dashboard offers a retry. */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedDeliveries() {
        List<JobApplication> stuck = repository.findByPdfStatusOrEmailStatus(DeliveryStatus.PENDING, DeliveryStatus.PENDING);
        for (JobApplication job : stuck) {
            if (job.getPdfStatus() == DeliveryStatus.PENDING) {
                job.setPdfStatus(DeliveryStatus.FAILED);
                job.setEmailStatus(DeliveryStatus.SKIPPED);
            } else {
                job.setEmailStatus(DeliveryStatus.FAILED);
            }
            job.setDeliveryError("Interrupted by an application restart. Retry to finish.");
            job.setDeliveredAt(LocalDateTime.now());
            repository.save(job);
        }
        if (!stuck.isEmpty()) log.warn("Marked {} interrupted resume deliveries as failed", stuck.size());
    }

    @PreDestroy
    void shutdown() {
        if (executor instanceof ExecutorService service) service.shutdownNow();
    }

    // ------------------------------------------------------------------ helpers

    private static void moveTo(JobApplication job, ApplicationStatus next) {
        job.setPreviousStatus(job.getStatus());
        job.setStatus(next);
        job.setReviewedAt(LocalDateTime.now());
    }

    private void clearDelivery(JobApplication job) {
        pdfFile(job).ifPresent(ApprovalService::deleteQuietly);
        job.setPdfStatus(null);
        job.setPdfPath(null);
        job.setEmailStatus(null);
        job.setDeliveryError(null);
        job.setDeliveredAt(null);
        // deliveryAttempt is kept: it must keep increasing so stale tasks stay stale
    }

    private static String shorten(String message) {
        if (message == null) return null;
        if (message.length() <= MAX_ERROR_LENGTH) return message;
        // Keep the first line (what failed) and the end (pdflatex puts the actual error last).
        int head = Math.min(message.indexOf('\n') < 0 ? 200 : message.indexOf('\n'), 200);
        return message.substring(0, head) + "\n…\n" + message.substring(message.length() - (MAX_ERROR_LENGTH - head - 3));
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("Could not delete {}: {}", path, e.getMessage());
        }
    }
}
