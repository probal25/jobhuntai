package com.localjobagent.service;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Builds the triage prompt as two messages:
 * a STATIC system message (rules + resume, identical for every job, so Ollama can reuse
 * its KV cache) and a per-job user message.
 */
@Component
public class TriagePromptBuilder {

    private static final int MAX_JOB_DESCRIPTION_LENGTH = 8000;

    private final SettingsService settings;
    /** Everything but the countries, which come from the settings page. */
    private final String template;
    /** The last built system prompt; rebuilt only when the countries change, so it stays byte-identical
     *  across jobs and Ollama can keep reusing its KV cache. */
    private volatile Built built;

    private record Built(String countries, String prompt) {}

    public TriagePromptBuilder(
            ResumeService resumeService,
            SettingsService settings,
            @Value("${triage.candidate-origin:Bangladesh}") String origin,
            @Value("${triage.candidate-years:6+}") String years) {
        this.settings = settings;
        this.template = load("prompts/triage-system.txt")
                .replace("{{CANDIDATE_ORIGIN}}", origin)
                .replace("{{CANDIDATE_YEARS}}", years)
                .replace("{{RESUME}}", resumeService.getMasterResumePlainText());
    }

    public List<Message> build(JobScraperService.ScrapedJob job) {
        return List.of(new SystemMessage(systemPrompt()), new UserMessage(userPrompt(job)));
    }

    public String systemPrompt() {
        String countries = settings.current().targetCountries();
        Built b = built;
        if (b == null || !b.countries().equals(countries)) {
            b = new Built(countries, template.replace("{{COUNTRIES}}", countries));
            built = b;
        }
        return b.prompt();
    }

    String userPrompt(JobScraperService.ScrapedJob job) {
        return """
                JOB TITLE: %s
                COMPANY: %s

                JOB DESCRIPTION:
                %s
                """.formatted(job.title(), job.company(), truncate(job.description()));
    }

    private static String truncate(String value) {
        if (value == null || value.isBlank()) return "(no description available)";
        if (value.length() <= MAX_JOB_DESCRIPTION_LENGTH) return value;
        return value.substring(0, MAX_JOB_DESCRIPTION_LENGTH) + "\n...[truncated]";
    }

    private static String load(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load prompt " + path, e);
        }
    }
}
