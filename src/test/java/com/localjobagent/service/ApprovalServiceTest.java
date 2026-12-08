package com.localjobagent.service;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.DeliveryStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mail.MailSendException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ApprovalService against a one-row in-memory repository whose recordDelivery applies the same
 * condition as the real JPQL update (attempt matches and the delivery was not cleared).
 */
class ApprovalServiceTest {

    @TempDir Path outputDir;

    JobApplicationRepository repository = mock(JobApplicationRepository.class);
    PdfGeneratorService pdf = mock(PdfGeneratorService.class);
    EmailService email = mock(EmailService.class);
    List<Runnable> queued = new ArrayList<>();
    ApprovalService service;
    JobApplication job;

    @BeforeEach
    void setUp() throws Exception {
        job = new JobApplication("Backend Engineer", "Acme", "desc", "https://example.com/1");
        job.setId(1L);
        job.setTailoredResume("\\documentclass{article}\\begin{document}x\\end{document}");

        when(repository.findById(1L)).thenAnswer(i -> Optional.of(job));
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(repository.recordDelivery(anyLong(), anyInt(), any(), any(), any(), any(), any())).thenAnswer(i -> {
            if (job.getDeliveryAttempt() != (int) i.<Integer>getArgument(1) || job.getPdfStatus() == null) return 0;
            job.setPdfStatus(i.getArgument(2));
            job.setPdfPath(i.getArgument(3));
            job.setEmailStatus(i.getArgument(4));
            job.setDeliveryError(i.getArgument(5));
            job.setDeliveredAt(i.getArgument(6));
            return 1;
        });
        when(pdf.outputDir()).thenReturn(outputDir);
        when(pdf.compile(any())).thenAnswer(i -> Files.writeString(Files.createTempFile(outputDir, "r", ".pdf"), "%PDF"));

        service = new ApprovalService(repository, pdf, email, queued::add);
    }

    private void runQueued() {
        List<Runnable> tasks = new ArrayList<>(queued);
        queued.clear();
        tasks.forEach(Runnable::run);
    }

    @Test
    void approveReturnsBeforeTheWorkAndRecordsBothStepsWhenItRuns() throws Exception {
        assertTrue(service.approve(1L).isPresent());

        assertEquals(ApplicationStatus.APPROVED, job.getStatus());
        assertEquals(ApplicationStatus.PENDING_REVIEW, job.getPreviousStatus());
        assertEquals(DeliveryStatus.PENDING, job.getPdfStatus());
        assertTrue(job.isDeliveryInProgress());
        verifyNoInteractions(email);

        runQueued();

        assertEquals(DeliveryStatus.OK, job.getPdfStatus());
        assertEquals(DeliveryStatus.OK, job.getEmailStatus());
        assertNull(job.getDeliveryError());
        assertNotNull(job.getDeliveredAt());
        assertTrue(service.pdfFile(job).isPresent());
        verify(email).sendTailoredResume(eq("Backend Engineer"), eq("https://example.com/1"), any());
    }

    @Test
    void approveIsIgnoredUnlessPending() {
        job.setStatus(ApplicationStatus.APPROVED);
        assertTrue(service.approve(1L).isEmpty());
        assertTrue(queued.isEmpty());
    }

    @Test
    void pdfFailureIsRecordedEmailSkippedAndRetryCompilesAgain() throws Exception {
        when(pdf.compile(any())).thenThrow(new IOException("pdflatex exited with 1:\n! Undefined control sequence."));
        service.approve(1L);
        runQueued();

        assertEquals(ApplicationStatus.APPROVED, job.getStatus());
        assertEquals(DeliveryStatus.FAILED, job.getPdfStatus());
        assertEquals(DeliveryStatus.SKIPPED, job.getEmailStatus());
        assertTrue(job.getDeliveryError().startsWith("PDF: pdflatex exited with 1"));
        assertTrue(job.isDeliveryFailed());
        verifyNoInteractions(email);

        reset(pdf);
        when(pdf.outputDir()).thenReturn(outputDir);
        when(pdf.compile(any())).thenAnswer(i -> Files.writeString(outputDir.resolve("ok.pdf"), "%PDF"));
        assertTrue(service.retry(1L).isPresent());
        runQueued();

        assertEquals(DeliveryStatus.OK, job.getPdfStatus());
        assertEquals(DeliveryStatus.OK, job.getEmailStatus());
        assertNull(job.getDeliveryError());
    }

    @Test
    void emailFailureKeepsThePdfAndRetrySendsOnlyTheEmail() throws Exception {
        doThrow(new MailSendException("535 Authentication failed")).doNothing()
                .when(email).sendTailoredResume(any(), any(), any());
        service.approve(1L);
        runQueued();

        assertEquals(DeliveryStatus.OK, job.getPdfStatus());
        assertEquals(DeliveryStatus.FAILED, job.getEmailStatus());
        assertEquals("Email: 535 Authentication failed", job.getDeliveryError());
        assertTrue(job.isPdfAvailable());

        service.retry(1L);
        assertEquals(DeliveryStatus.OK, job.getPdfStatus(), "existing PDF is reused");
        assertEquals(DeliveryStatus.PENDING, job.getEmailStatus());
        runQueued();

        assertEquals(DeliveryStatus.OK, job.getEmailStatus());
        verify(pdf, times(1)).compile(any());
        verify(email, times(2)).sendTailoredResume(any(), any(), any());
    }

    @Test
    void retryIsRefusedWhileRunningOrWhenNothingFailed() {
        service.approve(1L);
        assertTrue(service.retry(1L).isEmpty(), "still running");
        runQueued();
        assertTrue(service.retry(1L).isEmpty(), "succeeded");
    }

    @Test
    void undoBeforeTheTaskRunsSkipsTheWork() throws Exception {
        service.approve(1L);
        service.undo(1L);
        runQueued();

        assertEquals(ApplicationStatus.PENDING_REVIEW, job.getStatus());
        assertNull(job.getPdfStatus());
        assertNull(job.getReviewedAt());
        verify(pdf, never()).compile(any());
        verifyNoInteractions(email);
    }

    @Test
    void undoDuringCompileDiscardsThePdfAndSendsNothing() throws Exception {
        List<Path> compiled = new ArrayList<>();
        when(pdf.compile(any())).thenAnswer(i -> {
            service.undo(1L); // the user clicks Undo while pdflatex runs
            Path p = Files.writeString(outputDir.resolve("late.pdf"), "%PDF");
            compiled.add(p);
            return p;
        });
        service.approve(1L);
        runQueued();

        assertEquals(ApplicationStatus.PENDING_REVIEW, job.getStatus());
        assertNull(job.getPdfStatus());
        assertFalse(Files.exists(compiled.get(0)), "orphan PDF deleted");
        verifyNoInteractions(email);
    }

    @Test
    void undoThenReapproveRunsOnlyTheNewAttempt() throws Exception {
        service.approve(1L);
        service.undo(1L);
        service.approve(1L);
        assertEquals(2, job.getDeliveryAttempt());
        runQueued();

        verify(pdf, times(1)).compile(any());
        verify(email, times(1)).sendTailoredResume(any(), any(), any());
        assertEquals(DeliveryStatus.OK, job.getEmailStatus());
    }

    @Test
    void undoAfterDeliveryDeletesThePdf() {
        service.approve(1L);
        runQueued();
        Path file = service.pdfFile(job).orElseThrow();

        service.undo(1L);

        assertFalse(Files.exists(file));
        assertNull(job.getPdfPath());
        assertTrue(service.undo(1L).isEmpty(), "only one step of undo");
    }

    @Test
    void rejectAndTransitionsCanBeUndone() {
        assertTrue(service.reject(1L).isPresent());
        assertEquals(ApplicationStatus.REJECTED, job.getStatus());
        service.undo(1L);
        assertEquals(ApplicationStatus.PENDING_REVIEW, job.getStatus());

        // employer rejection from INTERVIEWING goes back to INTERVIEWING, not to the review queue
        job.setStatus(ApplicationStatus.INTERVIEWING);
        service.transition(1L, ApplicationStatus.REJECTED);
        service.undo(1L);
        assertEquals(ApplicationStatus.INTERVIEWING, job.getStatus());
        assertNotNull(job.getReviewedAt());
    }

    @Test
    void pdfOutsideTheOutputDirIsNeverServed() throws Exception {
        Path elsewhere = Files.createTempFile("other", ".pdf");
        try {
            job.setPdfStatus(DeliveryStatus.OK);
            job.setPdfPath(elsewhere.toString());
            assertTrue(service.pdfFile(job).isEmpty());
            job.setPdfPath(outputDir.resolve("../" + elsewhere.getFileName()).toString());
            assertTrue(service.pdfFile(job).isEmpty());
        } finally {
            Files.deleteIfExists(elsewhere);
        }
    }

    @Test
    void longPdflatexErrorsKeepTheirEnd() throws Exception {
        String log = "pdflatex exited with 1:\n" + "x".repeat(5000) + "\n! Missing $ inserted.";
        when(pdf.compile(any())).thenThrow(new IOException(log));
        service.approve(1L);
        runQueued();

        assertTrue(job.getDeliveryError().length() <= 2000);
        assertTrue(job.getDeliveryError().startsWith("PDF: pdflatex exited with 1:"));
        assertTrue(job.getDeliveryError().endsWith("! Missing $ inserted."));
    }

    @Test
    void restartMarksUnfinishedDeliveriesFailed() {
        JobApplication compiling = new JobApplication();
        compiling.setPdfStatus(DeliveryStatus.PENDING);
        compiling.setEmailStatus(DeliveryStatus.PENDING);
        JobApplication sending = new JobApplication();
        sending.setPdfStatus(DeliveryStatus.OK);
        sending.setEmailStatus(DeliveryStatus.PENDING);
        when(repository.findByPdfStatusOrEmailStatus(DeliveryStatus.PENDING, DeliveryStatus.PENDING))
                .thenReturn(List.of(compiling, sending));

        service.failInterruptedDeliveries();

        assertEquals(DeliveryStatus.FAILED, compiling.getPdfStatus());
        assertEquals(DeliveryStatus.SKIPPED, compiling.getEmailStatus());
        assertEquals(DeliveryStatus.OK, sending.getPdfStatus());
        assertEquals(DeliveryStatus.FAILED, sending.getEmailStatus());
        assertTrue(compiling.isDeliveryFailed() && sending.isDeliveryFailed());
    }
}
