package com.localjobagent.service;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScraperTest {

    private static ScraperConfig config() {
        ScraperConfig c = new ScraperConfig();
        c.setContainerSelector("li.card");
        c.setTitleSelector(".title");
        c.setLinkSelector("a.link");
        c.setDescriptionSelector(".snippet");
        return c;
    }

    @Test
    void parsesCardsWithAbsoluteLinksAndDefaults() {
        String html = """
                <ul>
                  <li class="card"><span class="title">Senior Java Engineer</span>
                     <h4>Acme GmbH</h4><a class="link" href="/jobs/view/senior-java-3801234567?trk=x">x</a></li>
                  <li class="card"><span class="title">No link here</span></li>
                  <li class="card"><a class="link" href="/jobs/view/1">y</a></li>
                </ul>""";
        List<JobScraperService.Card> cards =
                JobScraperService.parseCards(html, "https://de.linkedin.com/jobs/search", config().siteFor("https://de.linkedin.com/x"));
        assertEquals(1, cards.size());
        assertEquals("Acme GmbH", cards.get(0).company());
        assertEquals("https://de.linkedin.com/jobs/view/senior-java-3801234567?trk=x", cards.get(0).link());
        assertEquals("https://de.linkedin.com/jobs/view/3801234567", LinkNormalizer.normalize(cards.get(0).link()));
    }

    @Test
    void perSiteOverridesApplyOnlyToMatchingHosts() {
        ScraperConfig c = config();
        ScraperConfig.Site indeed = new ScraperConfig.Site();
        indeed.setHostContains("indeed.");
        indeed.setContainerSelector(".job_seen_beacon");
        c.setSites(List.of(indeed));

        assertEquals(".job_seen_beacon", c.siteFor("https://de.indeed.com/jobs?q=java").getContainerSelector());
        assertEquals(".title", c.siteFor("https://de.indeed.com/jobs?q=java").getTitleSelector()); // default filled in
        assertEquals("li.card", c.siteFor("https://www.linkedin.com/jobs/search").getContainerSelector());
    }

    @Test
    void detectsLoginWalls() {
        assertTrue(JobScraperService.isLoginWall("https://www.linkedin.com/authwall?trk=x", "LinkedIn"));
        assertTrue(JobScraperService.isLoginWall("https://www.linkedin.com/jobs/search", "Sign in | LinkedIn"));
        assertFalse(JobScraperService.isLoginWall("https://www.linkedin.com/jobs/search", "Java jobs in Germany"));
    }

    @Test
    void descriptionKeepsParagraphAndListBreaks() {
        var el = Jsoup.parse("<div class='d'><p>About us</p><ul><li>Java</li><li>Kafka</li></ul>Line<br>Two</div>")
                .selectFirst(".d");
        String text = JobScraperService.descriptionText(el);
        assertEquals("About us\nJava\nKafka\nLine\nTwo", text);
    }
}
