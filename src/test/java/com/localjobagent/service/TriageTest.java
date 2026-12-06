package com.localjobagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.converter.BeanOutputConverter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TriageTest {

    private static TriageAssessment assessment(TriageAssessment.Location l, TriageAssessment.Visa v,
                                               TriageAssessment.Seniority s, int tech) {
        return new TriageAssessment(l, v, s, tech, 20, 12, 8, 8, 4,
                List.of("Java"), List.of(), List.of(), "ok");
    }

    @Test
    void scoreIsSummedInJavaAndMatchRequiresEligibility() {
        var r = TriageDecision.decide(assessment(TriageAssessment.Location.ELIGIBLE,
                TriageAssessment.Visa.UNKNOWN, TriageAssessment.Seniority.STRONG, 30));
        assertEquals(30 + 20 + 12 + 8 + 8 + 4, r.getScore());
        assertTrue(r.isMatch());
        assertEquals("CONDITIONAL", r.getRecommendation());   // visa not confirmed

        var confirmed = TriageDecision.decide(assessment(TriageAssessment.Location.ELIGIBLE,
                TriageAssessment.Visa.CONFIRMED, TriageAssessment.Seniority.STRONG, 35));
        assertEquals("STRONG_APPLY", confirmed.getRecommendation());
    }

    @Test
    void ineligibleOrLowScoreIsNotAMatch() {
        assertFalse(TriageDecision.decide(assessment(TriageAssessment.Location.UNKNOWN,
                TriageAssessment.Visa.CONFIRMED, TriageAssessment.Seniority.STRONG, 30)).isMatch());
        assertFalse(TriageDecision.decide(assessment(TriageAssessment.Location.ELIGIBLE,
                TriageAssessment.Visa.NOT_AVAILABLE, TriageAssessment.Seniority.STRONG, 30)).isMatch());
        assertFalse(TriageDecision.decide(assessment(TriageAssessment.Location.ELIGIBLE,
                TriageAssessment.Visa.CONFIRMED, TriageAssessment.Seniority.MISMATCH, 30)).isMatch());
        assertFalse(TriageDecision.decide(assessment(TriageAssessment.Location.ELIGIBLE,
                TriageAssessment.Visa.CONFIRMED, TriageAssessment.Seniority.STRONG, 0)).isMatch()); // score 52
    }

    @Test
    void outOfRangeComponentsAreClamped() {
        var r = TriageDecision.decide(assessment(TriageAssessment.Location.ELIGIBLE,
                TriageAssessment.Visa.CONFIRMED, TriageAssessment.Seniority.STRONG, 99));
        assertEquals(35, r.getTechnicalScore());
    }

    @Test
    void parseHandlesGoodAndBadOutput() {
        TriageAgent agent = new TriageAgent(null, null, new ObjectMapper());
        String json = "{\"locationStatus\":\"ELIGIBLE\",\"visaStatus\":\"POSSIBLE\",\"seniorityStatus\":\"GOOD\","
                + "\"technicalScore\":30,\"responsibilityScore\":20,\"experienceScore\":12,\"domainScore\":8,"
                + "\"preferredSkillsScore\":8,\"resumeEvidenceScore\":4,\"matchedSkills\":[\"Java\"],"
                + "\"missingSkills\":[],\"redFlags\":[],\"reasoning\":\"fine\"}";
        var good = agent.parse("Here: " + json);
        assertFalse(good.isFailed());
        assertTrue(good.isMatch());

        assertTrue(agent.parse("not json").isFailed());
        assertTrue(agent.parse("{\"locationStatus\":\"MARS\"}").isFailed());
        assertTrue(agent.parse(null).isFailed());
    }

    @Test
    void plainTextResumeIsMuchSmallerAndKeepsContent() throws Exception {
        String tex = Files.readString(Path.of("src/main/resources/master-resume.tex"));
        String text = ResumeService.toPlainText(tex);
        System.out.println("RESUME tex=" + tex.length() + " plain=" + text.length());
        System.out.println(text);
        assertTrue(text.length() < tex.length() * 0.8);
        assertTrue(text.contains("PalmPay") && text.contains("Spring Boot"));
        assertFalse(text.contains("\\"));
        assertFalse(text.contains("probal25@hotmail.com"));
    }

    @Test
    void schemaIsGeneratedAndPromptSizeReport() {
        var schema = new BeanOutputConverter<>(TriageAssessment.class).getJsonSchema();
        System.out.println("SCHEMA " + schema);
        assertTrue(schema.contains("locationStatus"));
    }
}
