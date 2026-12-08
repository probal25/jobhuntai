package com.localjobagent.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/**
 * What a plain-language job request asks for, as extracted by the LLM ({@link SearchIntentParser}).
 * Its JSON schema is sent to Ollama to constrain the output. {@link SearchPlanner} turns it into queries.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SearchIntent(
        @JsonPropertyDescription("job titles to search for, at most 3") @JsonProperty(required = true) List<String> roles,
        @JsonPropertyDescription("skills or technologies the user named, most important first") @JsonProperty(required = true) List<String> skills,
        @JsonPropertyDescription("countries or cities, in English") @JsonProperty(required = true) List<String> locations,
        @JsonPropertyDescription("the country of each location") @JsonProperty(required = true) List<String> countries,
        @JsonProperty(required = true) WorkType workType,
        @JsonProperty(required = true) Seniority seniority,
        @JsonPropertyDescription("1, 7 or 30") @JsonProperty(required = true) int postedWithinDays) {

    public enum WorkType { ANY, ONSITE, REMOTE, HYBRID }

    public enum Seniority { ANY, INTERNSHIP, ENTRY, ASSOCIATE, MID_SENIOR, DIRECTOR }

    /** Countries to check against the triage target countries; the locations if the model gave none. */
    public List<String> countriesOrLocations() {
        return countries.isEmpty() ? locations : countries;
    }

    public SearchIntent withWorkType(WorkType w) {
        return new SearchIntent(roles, skills, locations, countries, w, seniority, postedWithinDays);
    }

    public SearchIntent {
        roles = clean(roles);
        skills = clean(skills);
        locations = clean(locations);
        countries = clean(countries);
        workType = workType == null ? WorkType.ANY : workType;
        seniority = seniority == null ? Seniority.ANY : seniority;
    }

    private static List<String> clean(List<String> values) {
        if (values == null) return List.of();
        return values.stream().filter(v -> v != null && !v.isBlank()).map(String::strip).distinct().toList();
    }
}
