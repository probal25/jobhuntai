package com.localjobagent.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * The parts of a triage result behind the match score, stored as JSON on the job (Flyway V4)
 * so the dashboard can show why a job scored what it did. Null for jobs triaged before V4
 * and for jobs rejected by the pre-filter.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TriageBreakdown(
        int technical,
        int responsibility,
        int experience,
        int domain,
        int preferredSkills,
        int resumeEvidence,
        String location,
        String visa,
        String seniority,
        String recommendation,
        List<String> matchedSkills,
        List<String> missingSkills,
        List<String> redFlags) {

    // Maximum of each component; TriageDecision clamps the LLM scores to these.
    public static final int MAX_TECHNICAL = 35;
    public static final int MAX_RESPONSIBILITY = 25;
    public static final int MAX_EXPERIENCE = 15;
    public static final int MAX_DOMAIN = 10;
    public static final int MAX_PREFERRED = 10;
    public static final int MAX_EVIDENCE = 5;

    public TriageBreakdown {
        matchedSkills = matchedSkills == null ? List.of() : List.copyOf(matchedSkills);
        missingSkills = missingSkills == null ? List.of() : List.copyOf(missingSkills);
        redFlags = redFlags == null ? List.of() : List.copyOf(redFlags);
    }

    public record Component(String label, int value, int max) {
        public int percent() {
            return max == 0 ? 0 : Math.round(100f * value / max);
        }
    }

    /** An eligibility gate as shown on the dashboard; tone is good, warn or bad. */
    public record Check(String label, String value, String tone) {}

    /** Location, visa and seniority. Any "bad" one blocks a match regardless of the score. */
    @JsonIgnore
    public List<Check> checks() {
        return List.of(
                new Check("Location", readable(location), tone(location, "ELIGIBLE", "INELIGIBLE")),
                new Check("Visa", readable(visa), tone(visa, "CONFIRMED", "NOT_AVAILABLE")),
                new Check("Seniority", readable(seniority),
                        "STRONG".equals(seniority) || "GOOD".equals(seniority) ? "good" : tone(seniority, null, "MISMATCH")));
    }

    /** e.g. STRONG_APPLY -> "Strong apply"; null when unknown. */
    @JsonIgnore
    public String recommendationLabel() {
        return recommendation == null || recommendation.isBlank() ? null : readable(recommendation);
    }

    private static String tone(String value, String good, String bad) {
        if (value != null && value.equals(good)) return "good";
        if (value != null && value.equals(bad)) return "bad";
        return "warn";
    }

    private static String readable(String constant) {
        if (constant == null || constant.isBlank()) return "unknown";
        String s = constant.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** The six scored components in display order. */
    @JsonIgnore
    public List<Component> components() {
        return List.of(
                new Component("Technical skills", technical, MAX_TECHNICAL),
                new Component("Responsibilities", responsibility, MAX_RESPONSIBILITY),
                new Component("Experience", experience, MAX_EXPERIENCE),
                new Component("Domain", domain, MAX_DOMAIN),
                new Component("Preferred skills", preferredSkills, MAX_PREFERRED),
                new Component("Resume evidence", resumeEvidence, MAX_EVIDENCE));
    }
}
