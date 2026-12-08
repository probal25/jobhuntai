package com.localjobagent.service;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class SearchQueryTest {

    /** The URLs a fresh install imports must come back out unchanged. */
    @Test
    void everyConfiguredUrlRoundTripsExactly() throws Exception {
        Properties p = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            p.load(in);
        }
        List<String> urls = Arrays.stream(p.getProperty("job.scraper.endpoint-list").split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        assertFalse(urls.isEmpty());
        for (String url : urls) {
            SearchQuery q = SearchQuery.fromUrl(url).orElseThrow(() -> new AssertionError("not parsed: " + url));
            assertEquals(url, q.toUrl());
        }
        SearchQuery first = SearchQuery.fromUrl(urls.get(0)).orElseThrow();
        assertEquals("\"AI Engineer\" AND \"Java\"", first.keywords());
        assertEquals("Germany", first.location());
        assertEquals(7, first.postedWithinDays());
    }

    @Test
    void buildsFiltersAndKeepsUnknownParams() {
        SearchQuery q = new SearchQuery("\"Backend Engineer\" AND \"Kafka\"", "Berlin, Germany", 1, "2,3", "4", null);
        assertEquals("https://www.linkedin.com/jobs/search/?keywords=%22Backend%20Engineer%22%20AND%20%22Kafka%22"
                + "&location=Berlin%2C%20Germany&sortBy=DD&f_TPR=r86400&f_WT=2%2C3&f_E=4", q.toUrl());
        assertEquals(q, SearchQuery.fromUrl(q.toUrl()).orElseThrow());
        assertEquals("Remote, Hybrid", q.workTypeLabel());
        assertEquals("Mid-Senior", q.experienceLabel());
        assertEquals("Past 24 hours", q.postedLabel());

        SearchQuery geo = SearchQuery.fromUrl("https://www.linkedin.com/jobs/search/?keywords=java&geoId=101282230&f_C=1035").orElseThrow();
        assertEquals("geoId=101282230&f_C=1035", geo.extraParams());
        assertTrue(geo.toUrl().endsWith("&geoId=101282230&f_C=1035"));
        assertNull(geo.postedWithinDays());
        assertEquals("Any time", geo.postedLabel());
    }

    @Test
    void rejectsWhatIsNotALinkedInJobSearch() {
        assertTrue(SearchQuery.fromUrl("https://www.indeed.com/jobs?q=java").isEmpty());
        assertTrue(SearchQuery.fromUrl("https://www.linkedin.com/feed/").isEmpty());
        assertTrue(SearchQuery.fromUrl("https://www.linkedin.com/jobs/search/?location=Germany").isEmpty());
        assertTrue(SearchQuery.fromUrl("not a url at all %%").isEmpty());
        assertTrue(SearchQuery.fromUrl(null).isEmpty());
    }
}
