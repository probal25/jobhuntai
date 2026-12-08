package com.localjobagent.service;

import java.util.ArrayList;
import java.util.List;

/** Final triage outcome used by the workflow and the resume adapter. */
public class TriageResult {

    private boolean match;
    private int score;
    private String reasoning;

    private String locationStatus;
    private String visaStatus;
    private String seniorityStatus;

    private int technicalScore;
    private int responsibilityScore;
    private int experienceScore;
    private int domainScore;
    private int preferredSkillsScore;
    private int resumeEvidenceScore;

    private List<String> missingSkills = new ArrayList<>();
    private List<String> matchedSkills = new ArrayList<>();
    private List<String> redFlags = new ArrayList<>();

    private String recommendation;

    public TriageResult() {
    }

    /** True when triage itself failed (LLM/parse error): the job must be retried, not rejected. */
    private boolean failed;

    public boolean isFailed() { return failed; }

    public static TriageResult failed(String reason) {
        TriageResult r = new TriageResult(false, 0, reason);
        r.failed = true;
        r.setLocationStatus("UNKNOWN");
        r.setVisaStatus("UNKNOWN");
        r.setSeniorityStatus("MISMATCH");
        r.setRecommendation("SKIP");
        return r;
    }

    public TriageResult(
            boolean match,
            int score,
            String reasoning
    ) {
        this.match = match;
        this.score = score;
        this.reasoning = reasoning;
    }

    public boolean isMatch() {
        return match;
    }

    public void setMatch(boolean match) {
        this.match = match;
    }

    public int getScore() {
        return score;
    }

    public void setScore(int score) {
        this.score = score;
    }

    public String getReasoning() {
        return reasoning;
    }

    public void setReasoning(String reasoning) {
        this.reasoning = reasoning;
    }

    public String getLocationStatus() {
        return locationStatus;
    }

    public void setLocationStatus(String locationStatus) {
        this.locationStatus = locationStatus;
    }

    public String getVisaStatus() {
        return visaStatus;
    }

    public void setVisaStatus(String visaStatus) {
        this.visaStatus = visaStatus;
    }

    public String getSeniorityStatus() {
        return seniorityStatus;
    }

    public void setSeniorityStatus(String seniorityStatus) {
        this.seniorityStatus = seniorityStatus;
    }

    public int getTechnicalScore() {
        return technicalScore;
    }

    public void setTechnicalScore(int technicalScore) {
        this.technicalScore = technicalScore;
    }

    public int getResponsibilityScore() {
        return responsibilityScore;
    }

    public void setResponsibilityScore(int responsibilityScore) {
        this.responsibilityScore = responsibilityScore;
    }

    public int getExperienceScore() {
        return experienceScore;
    }

    public void setExperienceScore(int experienceScore) {
        this.experienceScore = experienceScore;
    }

    public int getDomainScore() {
        return domainScore;
    }

    public void setDomainScore(int domainScore) {
        this.domainScore = domainScore;
    }

    public int getPreferredSkillsScore() {
        return preferredSkillsScore;
    }

    public void setPreferredSkillsScore(int preferredSkillsScore) {
        this.preferredSkillsScore = preferredSkillsScore;
    }

    public int getResumeEvidenceScore() {
        return resumeEvidenceScore;
    }

    public void setResumeEvidenceScore(int resumeEvidenceScore) {
        this.resumeEvidenceScore = resumeEvidenceScore;
    }

    public List<String> getMissingSkills() {
        return missingSkills;
    }

    public void setMissingSkills(List<String> missingSkills) {
        this.missingSkills = missingSkills;
    }

    public List<String> getMatchedSkills() {
        return matchedSkills;
    }

    public void setMatchedSkills(List<String> matchedSkills) {
        this.matchedSkills = matchedSkills;
    }

    public List<String> getRedFlags() {
        return redFlags;
    }

    public void setRedFlags(List<String> redFlags) {
        this.redFlags = redFlags;
    }

    /** The stored form of this result (see {@link com.localjobagent.entity.TriageBreakdown}). */
    public com.localjobagent.entity.TriageBreakdown toBreakdown() {
        return new com.localjobagent.entity.TriageBreakdown(technicalScore, responsibilityScore, experienceScore,
                domainScore, preferredSkillsScore, resumeEvidenceScore, locationStatus, visaStatus, seniorityStatus,
                recommendation, matchedSkills, missingSkills, redFlags);
    }

    public String getRecommendation() {
        return recommendation;
    }

    public void setRecommendation(String recommendation) {
        this.recommendation = recommendation;
    }
}
