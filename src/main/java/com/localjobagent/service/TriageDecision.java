package com.localjobagent.service;

import com.localjobagent.entity.TriageBreakdown;

import java.util.ArrayList;

/**
 * Deterministic rules turning an LLM {@link TriageAssessment} into a {@link TriageResult}.
 * The LLM never decides the total score or the match.
 */
public final class TriageDecision {

    public static final int FIT_THRESHOLD = 60;

    static final int MAX_TECHNICAL = TriageBreakdown.MAX_TECHNICAL;
    static final int MAX_RESPONSIBILITY = TriageBreakdown.MAX_RESPONSIBILITY;
    static final int MAX_EXPERIENCE = TriageBreakdown.MAX_EXPERIENCE;
    static final int MAX_DOMAIN = TriageBreakdown.MAX_DOMAIN;
    static final int MAX_PREFERRED = TriageBreakdown.MAX_PREFERRED;
    static final int MAX_EVIDENCE = TriageBreakdown.MAX_EVIDENCE;

    private TriageDecision() {}

    public static TriageResult decide(TriageAssessment a) {
        if (a == null || a.locationStatus() == null || a.visaStatus() == null || a.seniorityStatus() == null) {
            return TriageResult.failed("Incomplete assessment from LLM");
        }

        // Out-of-range component scores are clamped rather than discarding the whole answer.
        int technical = clamp(a.technicalScore(), MAX_TECHNICAL);
        int responsibility = clamp(a.responsibilityScore(), MAX_RESPONSIBILITY);
        int experience = clamp(a.experienceScore(), MAX_EXPERIENCE);
        int domain = clamp(a.domainScore(), MAX_DOMAIN);
        int preferred = clamp(a.preferredSkillsScore(), MAX_PREFERRED);
        int evidence = clamp(a.resumeEvidenceScore(), MAX_EVIDENCE);
        int score = technical + responsibility + experience + domain + preferred + evidence;

        boolean locationOk = a.locationStatus() == TriageAssessment.Location.ELIGIBLE;
        boolean visaOk = a.visaStatus() != TriageAssessment.Visa.NOT_AVAILABLE;
        boolean seniorityOk = a.seniorityStatus() != TriageAssessment.Seniority.MISMATCH;
        boolean match = score > FIT_THRESHOLD && locationOk && visaOk && seniorityOk;

        TriageResult r = new TriageResult();
        r.setScore(score);
        r.setMatch(match);
        r.setLocationStatus(a.locationStatus().name());
        r.setVisaStatus(a.visaStatus().name());
        r.setSeniorityStatus(a.seniorityStatus().name());
        r.setTechnicalScore(technical);
        r.setResponsibilityScore(responsibility);
        r.setExperienceScore(experience);
        r.setDomainScore(domain);
        r.setPreferredSkillsScore(preferred);
        r.setResumeEvidenceScore(evidence);
        r.setMatchedSkills(a.matchedSkills() == null ? new ArrayList<>() : new ArrayList<>(a.matchedSkills()));
        r.setMissingSkills(a.missingSkills() == null ? new ArrayList<>() : new ArrayList<>(a.missingSkills()));
        r.setRedFlags(a.redFlags() == null ? new ArrayList<>() : new ArrayList<>(a.redFlags()));
        r.setReasoning(a.reasoning() == null ? "" : a.reasoning());
        r.setRecommendation(recommend(r));
        return r;
    }

    static String recommend(TriageResult r) {
        if (!r.isMatch()) return "SKIP";
        if (!"CONFIRMED".equals(r.getVisaStatus())) return "CONDITIONAL";
        if (r.getScore() >= 85) return "STRONG_APPLY";
        if (r.getScore() >= 70) return "APPLY";
        return "CONDITIONAL";
    }

    private static int clamp(int value, int max) {
        return Math.max(0, Math.min(max, value));
    }
}
