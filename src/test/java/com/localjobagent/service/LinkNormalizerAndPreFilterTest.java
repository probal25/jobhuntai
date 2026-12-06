package com.localjobagent.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LinkNormalizerAndPreFilterTest {

    @Test
    void linkedinLinksCollapseToJobId() {
        String a = "https://de.linkedin.com/jobs/view/senior-java-engineer-at-acme-3801234567?position=1&refId=abc";
        String b = "https://de.linkedin.com/jobs/view/3801234567/?trackingId=xyz";
        assertEquals("https://de.linkedin.com/jobs/view/3801234567", LinkNormalizer.normalize(a));
        assertEquals(LinkNormalizer.normalize(a), LinkNormalizer.normalize(b));
    }

    @Test
    void otherLinksLoseQueryAndFragment() {
        assertEquals("https://example.com/job/42", LinkNormalizer.normalize("https://example.com/job/42?utm=1#top"));
        assertEquals("", LinkNormalizer.normalize(null));
    }

    @Test
    void preFilterRejectsExcludedTitles() {
        JobPreFilter filter = new JobPreFilter(List.of("intern", "junior"));
        var junior = new JobScraperService.ScrapedJob("Junior Java Developer", "X", "", "l");
        var senior = new JobScraperService.ScrapedJob("Senior Java Developer", "X", "", "l");
        assertTrue(filter.rejectionReason(junior).isPresent());
        assertTrue(filter.rejectionReason(senior).isEmpty());
    }
}
