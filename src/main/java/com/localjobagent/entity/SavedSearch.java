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
}
