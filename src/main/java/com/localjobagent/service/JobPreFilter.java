package com.localjobagent.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Cheap, deterministic filter that runs BEFORE the LLM triage.
 * Returns a rejection reason, or empty if the job should go on to triage.
 */
@Component
public class JobPreFilter {

    private final List<String> excludedTitleKeywords;

    public JobPreFilter(@Value("${job.filter.exclude-title-keywords:intern,internship,junior,trainee,working student,werkstudent,praktikum,apprentice,ausbildung}")
                        List<String> excludedTitleKeywords) {
        this.excludedTitleKeywords = excludedTitleKeywords.stream()
                .map(k -> k.trim().toLowerCase(Locale.ROOT))
                .filter(k -> !k.isEmpty())
                .toList();
    }

    public Optional<String> rejectionReason(JobScraperService.ScrapedJob job) {
        String title = job.title() == null ? "" : job.title().toLowerCase(Locale.ROOT);
        for (String keyword : excludedTitleKeywords) {
            if (title.contains(keyword)) {
                return Optional.of("Pre-filter: title contains excluded keyword '" + keyword + "'");
            }
        }
        return Optional.empty();
    }
}
