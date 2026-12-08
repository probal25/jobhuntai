package com.localjobagent.service;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Settings that can be changed on the dashboard (see {@link SettingsService}).
 *
 * @param targetCountries       countries triage treats as eligible locations, e.g. "Germany, Netherlands"
 * @param excludedTitleKeywords lower-case words that reject a job before triage when found in its title
 * @param llmParallelism        concurrent triage/tailoring workers per run
 */
public record Settings(String targetCountries, List<String> excludedTitleKeywords, int llmParallelism) {

    public static final int MAX_PARALLELISM = 8;

    public Settings {
        targetCountries = normaliseCountries(targetCountries);
        excludedTitleKeywords = normaliseKeywords(excludedTitleKeywords);
        llmParallelism = Math.max(1, Math.min(MAX_PARALLELISM, llmParallelism));
    }

    /** Comma- or newline-separated text as typed in the form. */
    public static List<String> splitList(String text) {
        if (text == null) return List.of();
        return Arrays.stream(text.split("[,\\n]")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    public String excludedTitleKeywordsText() {
        return String.join(", ", excludedTitleKeywords);
    }

    private static String normaliseCountries(String text) {
        return String.join(", ", new LinkedHashSet<>(splitList(text)));
    }

    private static List<String> normaliseKeywords(List<String> keywords) {
        if (keywords == null) return List.of();
        return List.copyOf(new LinkedHashSet<>(keywords.stream()
                .map(k -> k.strip().toLowerCase(Locale.ROOT))
                .filter(k -> !k.isEmpty())
                .toList()));
    }
}
