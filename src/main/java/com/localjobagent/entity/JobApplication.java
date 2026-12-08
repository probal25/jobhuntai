package com.localjobagent.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * JPA entity representing one scraped job listing and everything
 * the multi-agent pipeline produced for it.
 */
@Entity
@Table(name = "job_applications", indexes = {
        @Index(name = "idx_status", columnList = "status"),
        @Index(name = "idx_link", columnList = "link", unique = true) // de-duplication
})
public class JobApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String company;

    @Column(length = 8000)
    private String description;

    /** Unique via the idx_link index declared on the table (the only unique key on this column). */
    @Column(nullable = false, length = 768)
    private String link;

    /** Fit score 0-100 produced by the Triage Agent. */
    private int matchScore;

    /** Short explanation from the Triage Agent (audit trail). */
    @Column(columnDefinition = "TEXT")
    private String triageReasoning;

    /** Components behind matchScore (JSON). Null before Flyway V4 and for pre-filter rejections. */
    @Convert(converter = TriageBreakdownConverter.class)
    @Column(columnDefinition = "TEXT")
    private TriageBreakdown triageBreakdown;

    /** Tailored LaTeX resume produced by the Resume Adapter Agent. */
    @Column(columnDefinition = "LONGTEXT")
    private String tailoredResume;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR) // plain VARCHAR, so new enum values need no schema change
    @Column(nullable = false, length = 32)
    private ApplicationStatus status = ApplicationStatus.PENDING_REVIEW;

    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime reviewedAt;

    /** Status before the last approve / reject / transition; restored by undo. Null = nothing to undo. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 32)
    private ApplicationStatus previousStatus;

    // ---------- Background delivery after approve (PDF compile, then email) ----------
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 16)
    private DeliveryStatus pdfStatus;

    /** Absolute path of the compiled PDF (inside app.resume.output-dir). */
    @Column(length = 1024)
    private String pdfPath;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 16)
    private DeliveryStatus emailStatus;

    /** Why the PDF or email step failed (shortened). */
    @Column(length = 2000)
    private String deliveryError;

    /** Incremented on every approve / retry; stale background tasks compare against it. */
    @Column(nullable = false)
    private int deliveryAttempt;

    /** When the last delivery attempt finished (success or failure). */
    private LocalDateTime deliveredAt;

    /** The saved search that found this job (Flyway V7); null for older jobs or a deleted search. */
    private Long savedSearchId;

    // ---------- Constructors ----------
    public JobApplication() {}

    public JobApplication(String title, String company, String description, String link) {
        this.title = title;
        this.company = company;
        this.description = description;
        this.link = link;
    }

    // ---------- Getters / Setters ----------
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getCompany() { return company; }
    public void setCompany(String company) { this.company = company; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getLink() { return link; }
    public void setLink(String link) { this.link = link; }

    public int getMatchScore() { return matchScore; }
    public void setMatchScore(int matchScore) { this.matchScore = matchScore; }

    public String getTriageReasoning() { return triageReasoning; }
    public void setTriageReasoning(String triageReasoning) { this.triageReasoning = triageReasoning; }

    public TriageBreakdown getTriageBreakdown() { return triageBreakdown; }
    public void setTriageBreakdown(TriageBreakdown triageBreakdown) { this.triageBreakdown = triageBreakdown; }

    public String getTailoredResume() { return tailoredResume; }
    public void setTailoredResume(String tailoredResume) { this.tailoredResume = tailoredResume; }

    public ApplicationStatus getStatus() { return status; }
    public void setStatus(ApplicationStatus status) { this.status = status; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }

    public ApplicationStatus getPreviousStatus() { return previousStatus; }
    public void setPreviousStatus(ApplicationStatus previousStatus) { this.previousStatus = previousStatus; }

    public DeliveryStatus getPdfStatus() { return pdfStatus; }
    public void setPdfStatus(DeliveryStatus pdfStatus) { this.pdfStatus = pdfStatus; }

    public String getPdfPath() { return pdfPath; }
    public void setPdfPath(String pdfPath) { this.pdfPath = pdfPath; }

    public DeliveryStatus getEmailStatus() { return emailStatus; }
    public void setEmailStatus(DeliveryStatus emailStatus) { this.emailStatus = emailStatus; }

    public String getDeliveryError() { return deliveryError; }
    public void setDeliveryError(String deliveryError) { this.deliveryError = deliveryError; }

    public int getDeliveryAttempt() { return deliveryAttempt; }
    public void setDeliveryAttempt(int deliveryAttempt) { this.deliveryAttempt = deliveryAttempt; }

    public LocalDateTime getDeliveredAt() { return deliveredAt; }
    public void setDeliveredAt(LocalDateTime deliveredAt) { this.deliveredAt = deliveredAt; }

    // ---------- Derived (used by the dashboard) ----------
    /** True while the PDF or email step is queued or running. */
    public boolean isDeliveryInProgress() {
        return pdfStatus == DeliveryStatus.PENDING || emailStatus == DeliveryStatus.PENDING;
    }

    /** True when a step failed (or was skipped because of a failure) and nothing is running. */
    public boolean isDeliveryFailed() {
        return !isDeliveryInProgress()
                && (pdfStatus == DeliveryStatus.FAILED || emailStatus == DeliveryStatus.FAILED);
    }

    public boolean isPdfAvailable() {
        return pdfStatus == DeliveryStatus.OK && pdfPath != null;
    }

    public Long getSavedSearchId() { return savedSearchId; }
    public void setSavedSearchId(Long savedSearchId) { this.savedSearchId = savedSearchId; }
}
