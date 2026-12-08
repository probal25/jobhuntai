package com.localjobagent.controller;

import com.localjobagent.service.SavedSearchService;
import com.localjobagent.service.SearchIntent;
import com.localjobagent.service.SearchIntentParser;
import com.localjobagent.service.SearchPlanner;
import com.localjobagent.service.SearchQuery;
import com.localjobagent.service.SearchRow;
import com.localjobagent.service.Settings;
import com.localjobagent.service.SettingsService;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * The Searches page: describe a job in plain language, review the LinkedIn queries made from it,
 * save them (optionally starting a run), and manage saved searches.
 *
 *   GET  /searches                  -> saved searches + request box (?manual=true adds an empty row to fill in)
 *   POST /searches/plan             -> parse the request with Ollama and show the queries for review
 *   POST /searches                  -> save the ticked queries (action=save | save-and-run)
 *   POST /searches/{id}/enabled     -> turn a saved search on or off
 *   POST /searches/{id}/delete      -> delete a saved search
 */
@Controller
public class SearchController {

    private final SavedSearchService searches;
    private final SearchIntentParser parser;
    private final SettingsService settings;
    private final JobWorkflowOrchestrator orchestrator;

    public SearchController(SavedSearchService searches, SearchIntentParser parser,
                            SettingsService settings, JobWorkflowOrchestrator orchestrator) {
        this.searches = searches;
        this.parser = parser;
        this.settings = settings;
        this.orchestrator = orchestrator;
    }

    // ------------------------------------------------------------------ form objects (indexed binding)

    /** The review table. Rows bind as rows[0].keywords etc. */
    public static class ReviewForm {
        private String sourceText;
        private String action;
        private List<Row> rows = new ArrayList<>();
        private List<CountryRow> countries = new ArrayList<>();

        public String getSourceText() { return sourceText; }
        public void setSourceText(String sourceText) { this.sourceText = sourceText; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public List<Row> getRows() { return rows; }
        public void setRows(List<Row> rows) { this.rows = rows; }
        public List<CountryRow> getCountries() { return countries; }
        public void setCountries(List<CountryRow> countries) { this.countries = countries; }
    }

    public static class Row {
        private boolean include = true;
        private boolean duplicate;
        private String keywords = "";
        private String location = "";
        private Integer posted = 7;
        private String workType;
        private String experience;

        public Row() {}

        Row(SearchQuery q, boolean duplicate) {
            this.include = !duplicate;
            this.duplicate = duplicate;
            this.keywords = q.keywords();
            this.location = q.location();
            this.posted = q.postedWithinDays();
            this.workType = q.workType();
            this.experience = q.experience();
        }

        SearchQuery toQuery() {
            return new SearchQuery(keywords, location, posted, workType, experience, null);
        }

        public boolean isInclude() { return include; }
        public void setInclude(boolean include) { this.include = include; }
        public boolean isDuplicate() { return duplicate; }
        public void setDuplicate(boolean duplicate) { this.duplicate = duplicate; }
        public String getKeywords() { return keywords; }
        public void setKeywords(String keywords) { this.keywords = keywords; }
        public String getLocation() { return location; }
        public void setLocation(String location) { this.location = location; }
        public Integer getPosted() { return posted; }
        public void setPosted(Integer posted) { this.posted = posted; }
        public String getWorkType() { return workType; }
        public void setWorkType(String workType) { this.workType = workType; }
        public String getExperience() { return experience; }
        public void setExperience(String experience) { this.experience = experience; }
    }

    /** A searched location that is not yet a triage target country. */
    public static class CountryRow {
        private String name;
        private boolean add = true;

        public CountryRow() {}

        CountryRow(String name) { this.name = name; }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public boolean isAdd() { return add; }
        public void setAdd(boolean add) { this.add = add; }
    }

    // ------------------------------------------------------------------ pages

    @GetMapping("/searches")
    public String page(@RequestParam(defaultValue = "false") boolean manual,
                       @RequestParam(required = false) String sort, Model model) {
        model.addAttribute("sort", SearchRow.Sort.parse(sort));
        if (manual && !model.containsAttribute("review")) {
            ReviewForm form = new ReviewForm();
            form.getRows().add(new Row());
            model.addAttribute("review", form);
            model.addAttribute("understood", "Fill in the search yourself.");
        }
        return render(model);
    }

    @PostMapping("/searches/plan")
    public String plan(@RequestParam(defaultValue = "") String request, Model model) {
        model.addAttribute("request", request);
        SearchIntentParser.Outcome outcome = parser.parse(request);
        ReviewForm form = new ReviewForm();
        form.setSourceText(request.strip());
        if (!outcome.ok()) {
            model.addAttribute("error", outcome.error());
            form.getRows().add(new Row());   // the user can still add a search by hand
            model.addAttribute("review", form);
            model.addAttribute("understood", "Nothing could be read from the request; fill in a search yourself.");
            return render(model);
        }

        SearchIntent intent = outcome.intent();
        List<String> targets = Settings.splitList(settings.current().targetCountries());
        SearchPlanner.Plan plan = SearchPlanner.plan(intent, targets, searches.existingUrls());
        plan.queries().forEach(p -> form.getRows().add(new Row(p.query(), p.duplicate())));
        intent.countriesOrLocations().stream()
                .filter(l -> targets.stream().noneMatch(t -> t.equalsIgnoreCase(l)))
                .forEach(l -> form.getCountries().add(new CountryRow(l)));

        model.addAttribute("review", form);
        model.addAttribute("understood", describe(intent));
        model.addAttribute("truncated", plan.truncated());
        return render(model);
    }

    @PostMapping("/searches")
    public String save(@ModelAttribute("review") ReviewForm form, Model model, RedirectAttributes redirect) {
        if (orchestrator.isRunning()) {
            return renderReview(model, form, "A run is in progress. Save again when it has finished.");
        }
        List<Row> chosen = form.getRows().stream().filter(Row::isInclude).toList();
        if (chosen.isEmpty()) {
            return renderReview(model, form, "Tick at least one search to save.");
        }
        if (chosen.stream().anyMatch(r -> r.getKeywords() == null || r.getKeywords().isBlank())) {
            return renderReview(model, form, "Every ticked search needs keywords.");
        }

        int added = searches.add(chosen.stream().map(Row::toQuery).toList(), form.getSourceText());
        List<String> countries = settings.addTargetCountries(form.getCountries().stream()
                .filter(CountryRow::isAdd).map(CountryRow::getName).toList());

        StringJoiner msg = new StringJoiner(" ");
        msg.add(added == 1 ? "Saved 1 search." : "Saved " + added + " searches.");
        if (added < chosen.size()) msg.add((chosen.size() - added) + " already existed.");
        if (!countries.isEmpty()) msg.add("Added " + String.join(", ", countries) + " to target countries.");

        if ("save-and-run".equals(form.getAction())) {
            msg.add(orchestrator.startAsync() ? "Run started." : "A run was already in progress.");
            redirect.addFlashAttribute("message", msg.toString());
            return "redirect:/";
        }
        redirect.addFlashAttribute("message", msg.toString());
        return "redirect:/searches";
    }

    @PostMapping("/searches/{id}/enabled")
    public String setEnabled(@PathVariable Long id, @RequestParam boolean enabled, RedirectAttributes redirect) {
        searches.setEnabled(id, enabled).ifPresent(s -> redirect.addFlashAttribute("message",
                (enabled ? "Turned on: " : "Turned off: ") + s.getKeywords()
                        + (s.getLocation().isEmpty() ? "" : " in " + s.getLocation()) + "."));
        return "redirect:/searches";
    }

    @PostMapping("/searches/{id}/delete")
    public String delete(@PathVariable Long id, RedirectAttributes redirect) {
        searches.delete(id);
        redirect.addFlashAttribute("message", "Search deleted.");
        return "redirect:/searches";
    }

    // ------------------------------------------------------------------ helpers

    private String renderReview(Model model, ReviewForm form, String error) {
        model.addAttribute("review", form);
        model.addAttribute("error", error);
        model.addAttribute("request", form.getSourceText());
        return render(model);
    }

    private String render(Model model) {
        SearchRow.Sort sort = (SearchRow.Sort) model.asMap().getOrDefault("sort", SearchRow.Sort.ADDED);
        model.addAttribute("sort", sort);
        model.addAttribute("searches", searches.rows(sort));
        model.addAttribute("emptyRunsNote", SearchRow.EMPTY_RUNS_NOTE);
        model.addAttribute("enabledCount", searches.enabledCount());
        model.addAttribute("running", orchestrator.isRunning());
        model.addAttribute("maxQueries", SearchPlanner.MAX_QUERIES);
        return "searches";
    }

    static String describe(SearchIntent i) {
        StringJoiner s = new StringJoiner(" · ");
        if (!i.roles().isEmpty()) s.add("Roles: " + String.join(", ", i.roles()));
        if (!i.skills().isEmpty()) s.add("Skills: " + String.join(", ", i.skills()));
        s.add(i.locations().isEmpty() ? "Locations: none named, using your target countries"
                : "Locations: " + String.join(", ", i.locations()));
        if (i.workType() != SearchIntent.WorkType.ANY) s.add("Work type: " + title(i.workType().name()));
        if (i.seniority() != SearchIntent.Seniority.ANY) s.add("Level: " + title(i.seniority().name()));
        return s.toString();
    }

    private static String title(String constant) {
        String t = constant.toLowerCase().replace('_', '-');
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }
}
