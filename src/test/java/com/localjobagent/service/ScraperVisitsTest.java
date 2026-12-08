package com.localjobagent.service;

import com.localjobagent.entity.VisitOutcome;
import com.localjobagent.service.JobScraperService.SearchTarget;
import com.localjobagent.service.JobScraperService.Visit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The real scraper loop in a real headless Chromium, over local search-result pages: which search each
 * job is credited to, and what each visit reports (including the per-run limit and searches not reached).
 */
class ScraperVisitsTest {

    @TempDir
    Path dir;

    private String page(String name, String... jobIds) throws Exception {
        StringBuilder html = new StringBuilder("<html><body><ul>");
        if (jobIds.length == 0) html.append("<li class='card'><span class='title'>An ad, not a job</span></li>");
        for (String id : jobIds) {
            html.append("<li class='card'><span class='title'>Job ").append(id).append("</span><h4>Acme</h4>")
                .append("<a class='link' href='https://www.linkedin.com/jobs/view/").append(id).append("'>x</a></li>");
        }
        Path file = dir.resolve(name + ".html");
        Files.writeString(file, html.append("</ul></body></html>"));
        return file.toUri().toString();
    }

    @Test
    void creditsEachJobToTheFirstSearchAndReportsEveryVisit() throws Exception {
        ScraperConfig config = new ScraperConfig();
        config.setContainerSelector("li.card");
        config.setTitleSelector(".title");
        config.setLinkSelector("a.link");
        config.setFetchDetails(false);
        config.setMinDelayMs(0);
        config.setMaxDelayMs(0);
        config.setMaxNewJobsPerRun(3);
        config.setCookiesPath(dir.resolve("no-cookies.json").toString());

        List<SearchTarget> targets = List.of(
                new SearchTarget(1L, page("one", "101", "102", "103")),   // 101 already stored
                new SearchTarget(2L, page("two")),                        // page loads, no job cards
                new SearchTarget(3L, page("three", "103", "104")),        // 103 found by search 1 this run
                new SearchTarget(4L, page("four", "105", "106")),         // per-run limit (3) reached here
                new SearchTarget(5L, page("five", "107")));               // never reached

        List<JobScraperService.ScrapedJob> jobs = new ArrayList<>();
        List<Visit> visits = new ArrayList<>();
        Set<String> stored = Set.of("https://www.linkedin.com/jobs/view/101");
        new JobScraperService(config).scrapeSearches(targets, stored::contains, jobs::add, visits::add);

        assertEquals(List.of("Job 102:1", "Job 103:1", "Job 104:3"),
                jobs.stream().map(j -> j.title() + ":" + j.searchId()).toList());
        assertEquals(List.of(
                new Visit(1L, VisitOutcome.OK, 3, 1, 2),
                new Visit(2L, VisitOutcome.NO_CARDS, 0, 0, 0),
                new Visit(3L, VisitOutcome.OK, 2, 1, 1),
                new Visit(4L, VisitOutcome.CUT_SHORT, 2, 0, 0),
                new Visit(5L, VisitOutcome.NOT_VISITED, 0, 0, 0)), visits);
    }
}
