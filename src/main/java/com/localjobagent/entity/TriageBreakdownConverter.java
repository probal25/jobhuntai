package com.localjobagent.entity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Stores a {@link TriageBreakdown} as JSON text. Unreadable JSON is treated as "no breakdown". */
@Converter
public class TriageBreakdownConverter implements AttributeConverter<TriageBreakdown, String> {

    private static final Logger log = LoggerFactory.getLogger(TriageBreakdownConverter.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(TriageBreakdown breakdown) {
        if (breakdown == null) return null;
        try {
            return JSON.writeValueAsString(breakdown);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot serialise triage breakdown", e);
        }
    }

    @Override
    public TriageBreakdown convertToEntityAttribute(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return JSON.readValue(json, TriageBreakdown.class);
        } catch (JsonProcessingException e) {
            log.warn("Ignoring unreadable triage breakdown: {}", e.getOriginalMessage());
            return null;
        }
    }
}
