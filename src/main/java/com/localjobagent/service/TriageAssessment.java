package com.localjobagent.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/**
 * Facts the LLM extracts about a job. It deliberately does NOT contain the total
 * score, the match decision or the recommendation: Java derives those
 * (see {@link TriageDecision}). Its JSON schema is sent to Ollama to constrain output.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TriageAssessment(
        @JsonProperty(required = true) Location locationStatus,
        @JsonProperty(required = true) Visa visaStatus,
        @JsonProperty(required = true) Seniority seniorityStatus,
        @JsonPropertyDescription("0-35") @JsonProperty(required = true) int technicalScore,
        @JsonPropertyDescription("0-25") @JsonProperty(required = true) int responsibilityScore,
        @JsonPropertyDescription("0-15") @JsonProperty(required = true) int experienceScore,
        @JsonPropertyDescription("0-10") @JsonProperty(required = true) int domainScore,
        @JsonPropertyDescription("0-10") @JsonProperty(required = true) int preferredSkillsScore,
        @JsonPropertyDescription("0-5") @JsonProperty(required = true) int resumeEvidenceScore,
        @JsonProperty(required = true) List<String> matchedSkills,
        @JsonProperty(required = true) List<String> missingSkills,
        @JsonProperty(required = true) List<String> redFlags,
        @JsonPropertyDescription("fewer than 30 words") @JsonProperty(required = true) String reasoning) {

    public enum Location { ELIGIBLE, INELIGIBLE, UNKNOWN }

    public enum Visa { CONFIRMED, POSSIBLE, UNKNOWN, NOT_AVAILABLE }

    public enum Seniority { STRONG, GOOD, POSSIBLE, MISMATCH }
}
