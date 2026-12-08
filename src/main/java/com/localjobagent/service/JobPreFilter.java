package com.localjobagent.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Cheap, deterministic filter that runs BEFORE the LLM triage.
 * Returns a rejection reason, or empty if the job should go on to triage.
 */
@Component
public class JobPreFilter {

    /** Lower-case keywords; read on every call so changes on the settings page apply at once. */
    private final Supplier<List<String>> excludedTitleKeywords;

    @Autowired
    public JobPreFilter(SettingsService settings) {
        this.excludedTitleKeywords = () -> settings.current().excludedTitleKeywords();
    }

    /** Fixed keyword list (tests). */
    public JobPreFilter(List<String> excludedTitleKeywords) {
        List<String> fixed = new Settings("", excludedTitleKeywords, 1).excludedTitleKeywords();
        this.excludedTitleKeywords = () -> fixed;
    }

    public Optional<String> rejectionReason(JobScraperService.ScrapedJob job) {
        String title = job.title() == null ? "" : job.title().toLowerCase(Locale.ROOT);
        for (String keyword : excludedTitleKeywords.get()) {
            if (title.contains(keyword)) {
                return Optional.of("Pre-filter: title contains excluded keyword '" + keyword + "'");
            }
        }
        return Optional.empty();
    }
}
