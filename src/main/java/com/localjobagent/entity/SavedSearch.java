package com.localjobagent.entity;

import com.localjobagent.service.SearchQuery;
import jakarta.persistence.*;

import java.time.LocalDateTime;

/** A LinkedIn search the workflow visits on every run while enabled (Flyway V6). */
@Entity
@Table(name = "saved_searches")
public class SavedSearch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 500)
    private String keywords;

    @Column(nullable = false, length = 200)
    private String location = "";

    private Integer postedWithinDays;

    @Column(length = 16)
    private String workType;

    @Column(length = 16)
    private String experience;

    @Column(length = 1000)
    private String extraParams;

    @Column(nullable = false)
    private boolean enabled = true;

    /** The plain-language request this search was generated from, if any. */
    @Column(length = 1000)
    private String sourceText;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    // ---- last visit (Flyway V7), written after each run ----
    private LocalDateTime lastRunAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private VisitOutcome lastOutcome;

    private Integer lastCards;
    private Integer lastKnown;
    private Integer lastNew;

    /** Visits in a row that brought no new job (reset by any new job). */
    @Column(nullable = false)
    private int emptyStreak;

    public SavedSearch() {}

    public SavedSearch(SearchQuery q, String sourceText) {
        this.keywords = q.keywords();
        this.location = q.location();
        this.postedWithinDays = q.postedWithinDays();
        this.workType = q.workType();
        this.experience = q.experience();
        this.extraParams = q.extraParams();
        this.sourceText = sourceText == null || sourceText.isBlank() ? null
                : sourceText.length() > 1000 ? sourceText.substring(0, 1000) : sourceText;
    }

    public SearchQuery toQuery() {
        return new SearchQuery(keywords, location, postedWithinDays, workType, experience, extraParams);
    }

    public String getUrl() { return toQuery().toUrl(); }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getKeywords() { return keywords; }
    public String getLocation() { return location; }
    public Integer getPostedWithinDays() { return postedWithinDays; }
    public String getWorkType() { return workType; }
    public String getExperience() { return experience; }
    public String getExtraParams() { return extraParams; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getSourceText() { return sourceText; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getLastRunAt() { return lastRunAt; }
    public VisitOutcome getLastOutcome() { return lastOutcome; }
    public Integer getLastCards() { return lastCards; }
    public Integer getLastKnown() { return lastKnown; }
    public Integer getLastNew() { return lastNew; }
    public int getEmptyStreak() { return emptyStreak; }

    /**
     * Stores one visit. Visits that did not look at the results (not reached, login wall, error)
     * keep the previous numbers and do not count towards the empty streak.
     */
    public void recordVisit(VisitOutcome outcome, int cards, int known, int newJobs, LocalDateTime at) {
        lastOutcome = outcome;
        if (!outcome.lookedAtResults()) return;
        lastRunAt = at;
        lastCards = cards;
        lastKnown = known;
        lastNew = newJobs;
        emptyStreak = newJobs > 0 ? 0 : emptyStreak + 1;
    }
}
