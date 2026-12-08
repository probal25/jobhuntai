package com.localjobagent.controller;

import com.localjobagent.entity.ApplicationStatus;
import com.localjobagent.entity.JobApplication;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import com.localjobagent.workflow.WorkflowStatus;
import com.localjobagent.entity.DeliveryStatus;
import com.localjobagent.service.ApprovalService;
import com.localjobagent.service.ResumeDiff;
import com.localjobagent.service.ResumeService;
import com.localjobagent.service.SavedSearchService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Thymeleaf dashboard controller.
 *
 *   GET  /                      -> review queue (PENDING_REVIEW)
 *   POST /run-workflow          -> trigger the agent pipeline manually
 *   GET  /status                -> JSON run status (polled by the banner)
 *   POST /decision/{id}         -> approve (PDF + email in the background) or reject a job
 *   POST /transition/{id}       -> lifecycle move (APPROVED -> APPLIED -> ...)
 *   POST /undo/{id}             -> one-step undo of the last decision / move
 *   POST /delivery/{id}/retry   -> retry a failed PDF compile or email
 *   GET  /delivery/{id}         -> JSON delivery state (polled while it runs)
 *   GET  /jobs/{id}/resume.pdf  -> download the compiled resume
 *   GET  /?status=APPROVED      -> filter by any status (tabs show per-status counts)
 *        &q=kafka&sort=newest&min=70  -> search, sort (score|newest|company) and minimum score, see ListView
 */
@Controller
public class DashboardController {

    private final JobApplicationRepository repository;
    private final JobWorkflowOrchestrator orchestrator;
    /** Unchanged resume lines shown around each change in the diff. */
    private static final int DIFF_CONTEXT = 1;

    private final ApprovalService approvals;
    private final ResumeService resumeService;
    private final SavedSearchService savedSearches;

    public DashboardController(JobApplicationRepository repository,
                               JobWorkflowOrchestrator orchestrator,
                               ApprovalService approvals,
                               ResumeService resumeService,
                               SavedSearchService savedSearches) {
        this.savedSearches = savedSearches;
        this.repository = repository;
        this.orchestrator = orchestrator;
        this.approvals = approvals;
        this.resumeService = resumeService;
    }

    @GetMapping("/")
    public String dashboard(@RequestParam(required = false) String status,
                            @RequestParam(required = false) Long id,
                            @ModelAttribute("view") ListView view,
                            Model model) {
        ApplicationStatus filter = parseStatus(status);
        List<JobApplication> inTab = repository.findByStatus(filter, view.toSort());
        List<JobApplication> jobs = inTab.stream().filter(view::matches).toList();

        // Inbox layout: the selected job (by id, else the top-scored one) is shown in the detail pane.
        JobApplication selected = jobs.stream()
                .filter(j -> id != null && id.equals(j.getId()))
                .findFirst()
                .orElse(jobs.isEmpty() ? null : jobs.get(0));
        String tailored = selected == null ? null : selected.getTailoredResume();
        String resumeText = tailored == null || tailored.isBlank() ? null : ResumeService.toPlainText(tailored);
        // Changes against the master only make sense for whole documents (older rows hold fragments).
        ResumeDiff.Result resumeDiff = ResumeService.isCompleteDocument(tailored)
                ? ResumeDiff.compare(resumeService.getMasterResumePlainText(), resumeText, DIFF_CONTEXT)
                : null;

        model.addAttribute("jobs", jobs);
        model.addAttribute("tabTotal", inTab.size());
        model.addAttribute("resumeDiff", resumeDiff);
        model.addAttribute("selected", selected);
        model.addAttribute("foundBy", selected == null ? null : savedSearches.find(selected.getSavedSearchId()).orElse(null));
        model.addAttribute("resumeText", resumeText);
        model.addAttribute("activeFilter", filter);
        model.addAttribute("tabs", buildTabs());
        model.addAttribute("statusLabels", LABELS);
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
        if (savedSearches.enabledCount() == 0) {
            redirect.addFlashAttribute("message", "No saved searches are enabled. Add or enable one on the Searches page.");
        } else if (!orchestrator.startAsync()) {
            redirect.addFlashAttribute("message", "A run is already in progress.");
        }
        return "redirect:/";
    }

    /** Approve / Reject from the review queue. Approve returns at once; the PDF and email run in the background. */
    @PostMapping("/decision/{id}")
    public String decide(@PathVariable Long id,
                         @RequestParam String action,
                         ListView view,
                         RedirectAttributes redirect) {
        view.addTo(redirect);
        boolean approve = "approve".equalsIgnoreCase(action);
        Optional<JobApplication> done = approve ? approvals.approve(id) : approvals.reject(id);
        if (done.isEmpty()) {
            redirect.addFlashAttribute("message", "Job #" + id + " is no longer awaiting review.");
        } else {
            JobApplication job = done.get();
            redirect.addFlashAttribute("message", approve
                    ? "Approved \u201c" + job.getTitle() + "\u201d. The PDF and email are being prepared in the background."
                    : "Rejected \u201c" + job.getTitle() + "\u201d.");
            redirect.addFlashAttribute("undoId", job.getId());
        }
        return "redirect:/";
    }

    /** Transition job to next lifecycle stage (e.g., APPROVED -> APPLIED). */
    @PostMapping("/transition/{id}")
    public String transition(@PathVariable Long id,
                             @RequestParam ApplicationStatus nextStatus,
                             @RequestParam(required = false) ApplicationStatus fromStatus,
                             ListView view,
                             RedirectAttributes redirect) {
        view.addTo(redirect);
        approvals.transition(id, nextStatus).ifPresent(job -> {
            redirect.addFlashAttribute("message",
                    "Moved \u201c" + job.getTitle() + "\u201d to " + label(nextStatus) + ".");
            redirect.addFlashAttribute("undoId", job.getId());
        });
        if (fromStatus != null) redirect.addAttribute("status", fromStatus);
        return "redirect:/";
    }

    /** One-step undo of the last approve / reject / transition. Returns to the tab it was sent from. */
    @PostMapping("/undo/{id}")
    public String undo(@PathVariable Long id,
                       @RequestParam(required = false) ApplicationStatus fromStatus,
                       ListView view,
                       RedirectAttributes redirect) {
        view.addTo(redirect);
        Optional<JobApplication> undone = approvals.undo(id);
        redirect.addFlashAttribute("message", undone
                .map(job -> "Moved \u201c" + job.getTitle() + "\u201d back to " + label(job.getStatus()) + ".")
                .orElse("Nothing to undo for job #" + id + "."));
        if (fromStatus != null) redirect.addAttribute("status", fromStatus);
        undone.filter(job -> fromStatus == null || job.getStatus() == fromStatus)
                .ifPresent(job -> redirect.addAttribute("id", job.getId()));
        return "redirect:/";
    }

    /** Re-runs a failed PDF compile or email. */
    @PostMapping("/delivery/{id}/retry")
    public String retryDelivery(@PathVariable Long id, ListView view, RedirectAttributes redirect) {
        view.addTo(redirect);
        Optional<JobApplication> job = approvals.retry(id);
        redirect.addFlashAttribute("message", job.isPresent()
                ? "Retrying in the background."
                : "Nothing to retry for job #" + id + ".");
        job.ifPresent(j -> redirect.addAttribute("status", j.getStatus()));
        redirect.addAttribute("id", id);
        return "redirect:/";
    }

    /** Polled by the detail pane while a delivery is running. */
    @GetMapping("/delivery/{id}")
    @ResponseBody
    public ResponseEntity<Delivery> delivery(@PathVariable Long id) {
        return repository.findById(id)
                .map(j -> ResponseEntity.ok(new Delivery(j.getPdfStatus(), j.getEmailStatus(),
                        j.getDeliveryError(), j.isDeliveryInProgress())))
                .orElse(ResponseEntity.notFound().build());
    }

    public record Delivery(DeliveryStatus pdf, DeliveryStatus email, String error, boolean inProgress) {}

    /** The compiled resume PDF of a job: a download, or shown in the browser with {@code inline=true}. */
    @GetMapping("/jobs/{id}/resume.pdf")
    public ResponseEntity<Resource> downloadPdf(@PathVariable Long id,
                                                @RequestParam(defaultValue = "false") boolean inline) {
        return repository.findById(id)
                .flatMap(job -> approvals.pdfFile(job).map(path -> ResponseEntity.ok()
                        .contentType(MediaType.APPLICATION_PDF)
                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                                .filename(pdfName(job), StandardCharsets.UTF_8).build().toString())
                        .<Resource>body(new FileSystemResource(path))))
                .orElse(ResponseEntity.notFound().build());
    }

    static String pdfName(JobApplication job) {
        String base = ("Resume " + job.getCompany() + " " + job.getTitle())
                .replaceAll("[^\\p{L}\\p{N}]+", "-").replaceAll("(^-+|-+$)", "");
        if (base.length() > 80) base = base.substring(0, 80);
        return base + ".pdf";
    }

    /** One dashboard tab: its own status, label and the real number of rows with that status. */
    public record Tab(ApplicationStatus status, String label, String icon, String color, long count) {}

    private List<Tab> buildTabs() {
        return List.of(
                tab(ApplicationStatus.PENDING_REVIEW, "⏳", "amber"),
                tab(ApplicationStatus.APPROVED, "✅", "emerald"),
                tab(ApplicationStatus.APPLIED, "🚀", "blue"),
                tab(ApplicationStatus.INTERVIEWING, "🤝", "purple"),
                tab(ApplicationStatus.OFFERED, "🎉", "teal"),
                tab(ApplicationStatus.REJECTED, "❌", "rose"),
                tab(ApplicationStatus.AUTO_REJECTED, "🤖", "slate"));
    }

    private static final Map<ApplicationStatus, String> LABELS = Map.of(
            ApplicationStatus.PENDING_REVIEW, "Pending",
            ApplicationStatus.APPROVED, "Approved",
            ApplicationStatus.APPLIED, "Applied",
            ApplicationStatus.INTERVIEWING, "Interviewing",
            ApplicationStatus.OFFERED, "Offered",
            ApplicationStatus.REJECTED, "Rejected",
            ApplicationStatus.AUTO_REJECTED, "Auto-rejected");

    private static String label(ApplicationStatus status) {
        return LABELS.getOrDefault(status, status.name());
    }

    private Tab tab(ApplicationStatus status, String icon, String color) {
        return new Tab(status, label(status), icon, color, repository.countByStatus(status));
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
