package com.localjobagent.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * Configuration properties for the Job Scraper (prefix {@code job.scraper}).
 *
 * The flat selector properties are the defaults. Optional {@code sites} entries override
 * them for URLs whose address contains {@code hostContains}, so each job board can have
 * its own selectors.
 */
@Configuration
@ConfigurationProperties(prefix = "job.scraper")
public class ScraperConfig {

    /** Selectors for one job board. Null fields fall back to the flat defaults. */
    public static class Site {
        private String hostContains;
        private String containerSelector;
        private String titleSelector;
        private String companySelector;
        private String descriptionSelector;
        private String linkSelector;
        private String detailDescriptionSelector;

        public String getHostContains() { return hostContains; }
        public void setHostContains(String v) { this.hostContains = v; }
        public String getContainerSelector() { return containerSelector; }
        public void setContainerSelector(String v) { this.containerSelector = v; }
        public String getTitleSelector() { return titleSelector; }
        public void setTitleSelector(String v) { this.titleSelector = v; }
        public String getCompanySelector() { return companySelector; }
        public void setCompanySelector(String v) { this.companySelector = v; }
        public String getDescriptionSelector() { return descriptionSelector; }
        public void setDescriptionSelector(String v) { this.descriptionSelector = v; }
        public String getLinkSelector() { return linkSelector; }
        public void setLinkSelector(String v) { this.linkSelector = v; }
        public String getDetailDescriptionSelector() { return detailDescriptionSelector; }
        public void setDetailDescriptionSelector(String v) { this.detailDescriptionSelector = v; }
    }

    private List<String> endpointList;
    private String containerSelector;
    private String titleSelector;
    private String companySelector = ".base-search-card__subtitle, .job-card-container__company-name, h4";
    private String descriptionSelector;
    private String linkSelector;
    /** Selector for the full description on a job's own page. */
    private String detailDescriptionSelector =
            ".show-more-less-html__markup, .description__text, .jobs-description__content, .jobs-box__html-content";
    private String cookiesPath = "config/linkedin-cookies.json";

    /** Open each new job's page to read the full description (cards only carry a snippet, if anything). */
    private boolean fetchDetails = true;
    /** Safety cap on how many new jobs one run may emit. */
    private int maxNewJobsPerRun = 40;
    /** Skip images, media and fonts for faster page loads. */
    private boolean blockHeavyResources = true;
    private int minDelayMs = 2000;
    private int maxDelayMs = 5000;

    private List<Site> sites = new ArrayList<>();

    /** Effective selectors for a URL: the first matching site, with flat defaults filling gaps. */
    public Site siteFor(String url) {
        Site match = null;
        if (url != null) {
            for (Site s : sites) {
                if (s.getHostContains() != null && url.contains(s.getHostContains())) {
                    match = s;
                    break;
                }
            }
        }
        Site eff = new Site();
        eff.setHostContains(match == null ? null : match.getHostContains());
        eff.setContainerSelector(pick(match == null ? null : match.getContainerSelector(), containerSelector));
        eff.setTitleSelector(pick(match == null ? null : match.getTitleSelector(), titleSelector));
        eff.setCompanySelector(pick(match == null ? null : match.getCompanySelector(), companySelector));
        eff.setDescriptionSelector(pick(match == null ? null : match.getDescriptionSelector(), descriptionSelector));
        eff.setLinkSelector(pick(match == null ? null : match.getLinkSelector(), linkSelector));
        eff.setDetailDescriptionSelector(
                pick(match == null ? null : match.getDetailDescriptionSelector(), detailDescriptionSelector));
        return eff;
    }

    private static String pick(String specific, String fallback) {
        return specific != null && !specific.isBlank() ? specific : fallback;
    }

    public List<String> getEndpointList() { return endpointList; }
    public void setEndpointList(List<String> endpointList) { this.endpointList = endpointList; }

    public String getContainerSelector() { return containerSelector; }
    public void setContainerSelector(String containerSelector) { this.containerSelector = containerSelector; }

    public String getTitleSelector() { return titleSelector; }
    public void setTitleSelector(String titleSelector) { this.titleSelector = titleSelector; }

    public String getCompanySelector() { return companySelector; }
    public void setCompanySelector(String companySelector) { this.companySelector = companySelector; }

    public String getDescriptionSelector() { return descriptionSelector; }
    public void setDescriptionSelector(String descriptionSelector) { this.descriptionSelector = descriptionSelector; }

    public String getLinkSelector() { return linkSelector; }
    public void setLinkSelector(String linkSelector) { this.linkSelector = linkSelector; }

    public String getDetailDescriptionSelector() { return detailDescriptionSelector; }
    public void setDetailDescriptionSelector(String v) { this.detailDescriptionSelector = v; }

    public String getCookiesPath() { return cookiesPath; }
    public void setCookiesPath(String cookiesPath) { this.cookiesPath = cookiesPath; }

    public boolean isFetchDetails() { return fetchDetails; }
    public void setFetchDetails(boolean fetchDetails) { this.fetchDetails = fetchDetails; }

    public int getMaxNewJobsPerRun() { return maxNewJobsPerRun; }
    public void setMaxNewJobsPerRun(int v) { this.maxNewJobsPerRun = v; }

    public boolean isBlockHeavyResources() { return blockHeavyResources; }
    public void setBlockHeavyResources(boolean v) { this.blockHeavyResources = v; }

    public int getMinDelayMs() { return minDelayMs; }
    public void setMinDelayMs(int v) { this.minDelayMs = v; }

    public int getMaxDelayMs() { return maxDelayMs; }
    public void setMaxDelayMs(int v) { this.maxDelayMs = v; }

    public List<Site> getSites() { return sites; }
    public void setSites(List<Site> sites) { this.sites = sites == null ? new ArrayList<>() : sites; }
}
