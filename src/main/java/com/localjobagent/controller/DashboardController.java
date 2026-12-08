package com.localjobagent.controller;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import com.localjobagent.workflow.WorkflowStatus;
import com.localjobagent.service.PdfGeneratorService;
import com.localjobagent.service.EmailService;
import com.localjobagent.service.ResumeService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Thymeleaf dashboard controller.
 *
 *   GET  /                      -> review queue (PENDING_REVIEW)
 *   POST /run-workflow          -> trigger the agent pipeline manually
 *   GET  /status                -> JSON run status (polled by the banner)
 *   POST /decision/{id}         -> approve or reject a job
 *   GET  /?status=APPROVED      -> filter by any status (tabs show per-status counts)
 */
@Controller
public class DashboardController {

    private final JobApplicationRepository repository;
    private final JobWorkflowOrchestrator orchestrator;
    private final PdfGeneratorService pdfGenerator;
    private final EmailService emailService;

    public DashboardController(JobApplicationRepository repository,
                               JobWorkflowOrchestrator orchestrator,
                               PdfGeneratorService pdfGenerator,
                               EmailService emailService) {
        this.repository = repository;
        this.orchestrator = orchestrator;
        this.pdfGenerator = pdfGenerator;
        this.emailService = emailService;
    }

    @GetMapping("/")
    public String dashboard(@RequestParam(required = false) String status,
                            @RequestParam(required = false) Long id,
                            Model model) {
        ApplicationStatus filter = parseStatus(status);
        List<JobApplication> jobs = repository.findByStatusOrderByMatchScoreDesc(filter);

        // Inbox layout: the selected job (by id, else the top-scored one) is shown in the detail pane.
        JobApplication selected = jobs.stream()
                .filter(j -> id != null && id.equals(j.getId()))
                .findFirst()
                .orElse(jobs.isEmpty() ? null : jobs.get(0));
        String resumeText = selected == null || selected.getTailoredResume() == null
                || selected.getTailoredResume().isBlank()
                ? null : ResumeService.toPlainText(selected.getTailoredResume());

        model.addAttribute("jobs", jobs);
        model.addAttribute("selected", selected);
        model.addAttribute("resumeText", resumeText);
        model.addAttribute("activeFilter", filter);
        model.addAttribute("tabs", buildTabs());
        model.addAttribute("runStatus", orchestrator.status());
        return "index";
    }

    /** Polled by the dashboard banner while a run is active. */
    @GetMapping("/status")
    @ResponseBody
    public WorkflowStatus status() {
        return orchestrator.status();
    }

    /** Manual trigger button for the pipeline. */
    @PostMapping("/run-workflow")
    public String runWorkflow(RedirectAttributes redirect) {
        if (!orchestrator.startAsync()) {
            redirect.addFlashAttribute("message", "A run is already in progress.");
        }
        return "redirect:/";
    }

    /** Approve / Reject decision from the dashboard. */
    @PostMapping("/decision/{id}")
    public String decide(@PathVariable Long id,
                         @RequestParam String action,
                         RedirectAttributes redirect) {
        repository.findById(id).ifPresent(job -> {
            if ("approve".equalsIgnoreCase(action)) {
                // 1. Generate Professional PDF from LaTeX
                Path pdfPath = pdfGenerator.generatePdf(job.getTailoredResume());

                // 2. Send to Email if PDF was successful
                if (pdfPath != null) {
                    emailService.sendTailoredResume(job.getTitle(), job.getLink(), pdfPath);
                }

                job.setStatus(ApplicationStatus.APPROVED);
            } else if ("reject".equalsIgnoreCase(action)) {
                job.setStatus(ApplicationStatus.REJECTED);
            }
            job.setReviewedAt(LocalDateTime.now());
            repository.save(job);
        });
        redirect.addFlashAttribute("message",
                "Job #" + id + " " + ("approve".equalsIgnoreCase(action) ? "approved" : "rejected"));
        return "redirect:/";
    }

    /** Transition job to next lifecycle stage (e.g., APPROVED -> APPLIED). */
    @PostMapping("/transition/{id}")
    public String transition(@PathVariable Long id,
                             @RequestParam ApplicationStatus nextStatus,
                             @RequestParam(required = false) ApplicationStatus fromStatus,
                             RedirectAttributes redirect) {
        repository.findById(id).ifPresent(job -> {
            job.setStatus(nextStatus);
            job.setReviewedAt(LocalDateTime.now());
            repository.save(job);
        });
        redirect.addFlashAttribute("message", "Job #" + id + " moved to " + nextStatus);
        if (fromStatus != null) redirect.addAttribute("status", fromStatus);
        return "redirect:/";
    }

    /** One dashboard tab: its own status, label and the real number of rows with that status. */
    public record Tab(ApplicationStatus status, String label, String icon, String color, long count) {}

    private List<Tab> buildTabs() {
        return List.of(
                tab(ApplicationStatus.PENDING_REVIEW, "Pending", "⏳", "amber"),
                tab(ApplicationStatus.APPROVED, "Approved", "✅", "emerald"),
                tab(ApplicationStatus.APPLIED, "Applied", "🚀", "blue"),
                tab(ApplicationStatus.INTERVIEWING, "Interviewing", "🤝", "purple"),
                tab(ApplicationStatus.OFFERED, "Offered", "🎉", "teal"),
                tab(ApplicationStatus.REJECTED, "Rejected", "❌", "rose"),
                tab(ApplicationStatus.AUTO_REJECTED, "Auto-rejected", "🤖", "slate"));
    }

    private Tab tab(ApplicationStatus status, String label, String icon, String color) {
        return new Tab(status, label, icon, color, repository.countByStatus(status));
    }

    private ApplicationStatus parseStatus(String status) {
        if (status == null) return ApplicationStatus.PENDING_REVIEW;
        try {
            return ApplicationStatus.valueOf(status.toUpperCase());
        } catch (IllegalArgumentException e) {
            return ApplicationStatus.PENDING_REVIEW;
        }
    }
}
