package com.localjobagent.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/**
 * What the LLM may change in the master resume: the summary text and, per experience entry,
 * which original bullets to keep (in which order) and their rewording.
 * Everything else (titles, employers, dates, skills, education) is untouchable.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TailoredResume(
        @JsonProperty(required = true) @JsonPropertyDescription("2-3 sentence plain-text summary") String summary,
        @JsonProperty(required = true) List<Entry> experience) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entry(
            @JsonProperty(required = true) @JsonPropertyDescription("index of the original experience entry") int entryIndex,
            @JsonProperty(required = true) List<Bullet> bullets) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Bullet(
            @JsonProperty(required = true) @JsonPropertyDescription("index of the original bullet this rewords") int sourceIndex,
            @JsonProperty(required = true) @JsonPropertyDescription("plain text, one sentence, under 220 characters") String text) {}
}
