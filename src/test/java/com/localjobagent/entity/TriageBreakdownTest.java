package com.localjobagent.entity;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TriageBreakdownTest {

    private final TriageBreakdownConverter converter = new TriageBreakdownConverter();

    @Test
    void roundTripsThroughJsonWithoutDisplayHelpers() {
        TriageBreakdown b = new TriageBreakdown(30, 20, 12, 6, 5, 4, "ELIGIBLE", "POSSIBLE", "GOOD",
                "CONDITIONAL", List.of("Java", "Kafka"), List.of("Go"), List.of());
        String json = converter.convertToDatabaseColumn(b);

        assertFalse(json.contains("components") || json.contains("checks") || json.contains("recommendationLabel"), json);
        assertEquals(b, converter.convertToEntityAttribute(json));
    }

    @Test
    void unreadableOrMissingJsonMeansNoBreakdown() {
        assertNull(converter.convertToEntityAttribute(null));
        assertNull(converter.convertToEntityAttribute("not json"));
        assertNull(converter.convertToDatabaseColumn(null));
        // unknown fields from a later version are ignored, missing lists become empty
        TriageBreakdown b = converter.convertToEntityAttribute("{\"technical\":10,\"newField\":1}");
        assertEquals(10, b.technical());
        assertTrue(b.redFlags().isEmpty());
    }

    @Test
    void displayHelpers() {
        TriageBreakdown b = new TriageBreakdown(35, 0, 15, 5, 10, 5, "ELIGIBLE", "NOT_AVAILABLE", "POSSIBLE",
                "STRONG_APPLY", null, null, null);
        assertEquals(100, b.components().get(0).percent());
        assertEquals(0, b.components().get(1).percent());
        assertEquals(List.of("good", "bad", "warn"), b.checks().stream().map(TriageBreakdown.Check::tone).toList());
        assertEquals("Not available", b.checks().get(1).value());
        assertEquals("Strong apply", b.recommendationLabel());
    }
}
