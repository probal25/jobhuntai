package com.localjobagent.controller;

import com.localjobagent.service.SavedSearchService;
import com.localjobagent.service.Settings;
import com.localjobagent.service.SettingsService;
import com.localjobagent.service.StatsService;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The stats page and the settings page.
 *
 *   GET  /stats            -> pipeline funnel, jobs per week, score distribution, skills
 *   GET  /settings         -> editable settings + read-only configuration
 *   POST /settings         -> save (refused while a run is active)
 *   POST /settings/reset   -> back to application.properties
 */
@Controller
public class InsightsController {

    private final StatsService stats;
    private final SettingsService settings;
    private final JobWorkflowOrchestrator orchestrator;
    private final Map<String, String> configuration;
    private final SavedSearchService savedSearches;

    public InsightsController(StatsService stats,
                              SettingsService settings,
                              JobWorkflowOrchestrator orchestrator,
                              @Value("${spring.ai.ollama.model:}") String model,
                              @Value("${spring.ai.ollama.chat.options.num-ctx:}") String numCtx,
                              @Value("${job.workflow.auto-run:false}") boolean autoRun,
                              @Value("${job.workflow.cron:}") String cron,
                              @Value("${job.scraper.max-new-jobs-per-run:}") String maxJobs,
                              @Value("${spring.mail.username:}") String mailUser,
                              SavedSearchService savedSearches) {
        this.savedSearches = savedSearches;
        this.stats = stats;
        this.settings = settings;
        this.orchestrator = orchestrator;
        // Read-only, changed in application.properties. The mail address itself is not shown.
        Map<String, String> c = new LinkedHashMap<>();
        c.put("Ollama model", model + (numCtx.isBlank() ? "" : " (context " + numCtx + " tokens)"));
        c.put("Scheduled runs", autoRun ? "On, cron " + cron : "Off (job.workflow.auto-run=false)");
        c.put("New jobs per run", maxJobs.isBlank() ? "No limit" : "At most " + maxJobs);
        c.put("Email", mailUser.isBlank() ? "Not configured" : "Configured");
        this.configuration = c;
    }

    @GetMapping("/stats")
    public String stats(Model model) {
        model.addAttribute("stats", stats.compute());
        model.addAttribute("page", "stats");
        return "stats";
    }

    @GetMapping("/settings")
    public String settings(Model model) {
        if (!model.containsAttribute("form")) {
            Settings s = settings.current();
            model.addAttribute("form", new SettingsForm(s.targetCountries(), s.excludedTitleKeywordsText(),
                    String.valueOf(s.llmParallelism())));
        }
        model.addAttribute("defaults", settings.defaults());
        model.addAttribute("overridden", settings.overridden());
        model.addAttribute("running", orchestrator.isRunning());
        model.addAttribute("configuration", configuration);
        model.addAttribute("enabledSearches", savedSearches.enabledCount());
        model.addAttribute("maxParallelism", Settings.MAX_PARALLELISM);
        model.addAttribute("page", "settings");
        return "settings";
    }

    /** What the user typed, kept as text so it can be shown again next to an error. */
    public record SettingsForm(String countries, String keywords, String parallelism) {}

    @PostMapping("/settings")
    public String save(@RequestParam(defaultValue = "") String countries,
                       @RequestParam(defaultValue = "") String keywords,
                       @RequestParam(defaultValue = "") String parallelism,
                       RedirectAttributes redirect) {
        SettingsForm form = new SettingsForm(countries, keywords, parallelism);
        if (orchestrator.isRunning()) {
            return fail(redirect, form, "A run is in progress. Save again when it has finished.");
        }
        if (Settings.splitList(countries).isEmpty()) {
            return fail(redirect, form, "Enter at least one target country.");
        }
        int workers;
        try {
            workers = Integer.parseInt(parallelism.strip());
        } catch (NumberFormatException e) {
            workers = -1;
        }
        if (workers < 1 || workers > Settings.MAX_PARALLELISM) {
            return fail(redirect, form, "Parallel LLM workers must be a whole number from 1 to " + Settings.MAX_PARALLELISM + ".");
        }
        settings.save(new Settings(countries, Settings.splitList(keywords), workers));
        redirect.addFlashAttribute("message", "Settings saved. The next run uses them.");
        return "redirect:/settings";
    }

    @PostMapping("/settings/reset")
    public String reset(RedirectAttributes redirect) {
        if (orchestrator.isRunning()) {
            redirect.addFlashAttribute("error", "A run is in progress. Reset again when it has finished.");
            return "redirect:/settings";
        }
        settings.reset();
        redirect.addFlashAttribute("message", "Settings reset to the values in application.properties.");
        return "redirect:/settings";
    }

    private static String fail(RedirectAttributes redirect, SettingsForm form, String error) {
        redirect.addFlashAttribute("error", error);
        redirect.addFlashAttribute("form", form);
        return "redirect:/settings";
    }
}
