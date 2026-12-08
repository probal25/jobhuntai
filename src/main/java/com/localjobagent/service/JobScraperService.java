package com.localjobagent.service;

import com.localjobagent.entity.VisitOutcome;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.SameSiteAttribute;
import com.microsoft.playwright.options.WaitUntilState;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * AGENT 1 - SCRAPER (Session-Authenticated)
 *
 * Uses Playwright with injected session cookies to read job listings as a logged-in user.
 * Jobs are streamed to a sink as soon as each one is complete, so downstream agents can work
 * while scraping continues. Known links are skipped BEFORE their detail page is opened.
 */
@Service
public class JobScraperService {

    private static final Logger log = LoggerFactory.getLogger(JobScraperService.class);
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";

    private final Random random = new Random();
    private final Gson gson = new Gson();
    private final ScraperConfig config;

    public JobScraperService(ScraperConfig config) {
        this.config = config;
    }

    /** @param searchId the saved search that found the job; null when not scraped from a saved search */
    public record ScrapedJob(String title, String company, String description, String link, Long searchId) {
        public ScrapedJob(String title, String company, String description, String link) {
            this(title, company, description, link, null);
        }
    }

    /** A search to visit; searchId is null for URLs that are not saved searches. */
    public record SearchTarget(Long searchId, String url) {}

    /** What one visit to a search found: cards on the page, already-known jobs, new jobs passed on. */
    public record Visit(Long searchId, VisitOutcome outcome, int cards, int known, int newJobs) {}

    /** A job card as found on a search-results page. */
    record Card(String title, String company, String snippet, String link) {}

    /** Convenience wrapper that collects everything (no de-duplication against the database). */
    public List<ScrapedJob> scrapeJobs() {
        List<ScrapedJob> all = new ArrayList<>();
        scrape(link -> false, all::add);
        return all;
    }

    /** Scrapes the URLs in {@code job.scraper.endpoint-list} (runs use the saved searches instead). */
    public void scrape(Predicate<String> alreadyKnown, Consumer<ScrapedJob> sink) {
        scrape(config.getEndpointList(), alreadyKnown, sink);
    }

    /** Scrapes the given URLs without tracking which search found what (tests, ad-hoc use). */
    public void scrape(List<String> targetUrls, Predicate<String> alreadyKnown, Consumer<ScrapedJob> sink) {
        List<SearchTarget> targets = targetUrls == null ? List.of()
                : targetUrls.stream().map(u -> new SearchTarget(null, u)).toList();
        scrapeSearches(targets, alreadyKnown, sink, visit -> {});
    }

    /**
     * Scrapes the given search-result pages in order.
     *
     * @param targets      searches to visit; each job is tagged with the id of the search that found it
     * @param alreadyKnown returns true for (normalized) links that need no work; their pages are not opened
     * @param sink         receives each new, complete job; called on the scraping thread
     * @param visits       receives one {@link Visit} per target, including targets that were not reached
     */
    public void scrapeSearches(List<SearchTarget> targets, Predicate<String> alreadyKnown,
                               Consumer<ScrapedJob> sink, Consumer<Visit> visits) {
        if (targets == null || targets.isEmpty()) {
            log.error("Scraper: no search URLs to visit");
            return;
        }

        int emitted = 0;
        int next = 0;   // index of the first target not yet reported
        Set<String> seen = new HashSet<>();

        try (Playwright playwright = Playwright.create()) {
            Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
            BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                    .setUserAgent(USER_AGENT)
                    .setViewportSize(1920, 1080));

            if (config.isBlockHeavyResources()) {
                context.route("**/*", route -> {
                    String type = route.request().resourceType();
                    if ("image".equals(type) || "media".equals(type) || "font".equals(type)) {
                        route.abort();
                    } else {
                        route.resume();
                    }
                });
            }
            loadCookies(context);

            Page searchPage = context.newPage();
            searchPage.setDefaultTimeout(60_000);
            Page detailPage = config.isFetchDetails() ? context.newPage() : null;

            outer:
            for (; next < targets.size(); next++) {
                SearchTarget target = targets.get(next);
                String url = target.url();
                ScraperConfig.Site site = config.siteFor(url);
                log.info("Scraper: navigating to {}", url);
                int cardCount = 0, known = 0, found = 0;
                try {
                    searchPage.navigate(url, new Page.NavigateOptions()
                            .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(60_000));

                    try {
                        searchPage.waitForSelector(site.getContainerSelector(),
                                new Page.WaitForSelectorOptions().setTimeout(15_000));
                    } catch (PlaywrightException e) {
                        if (isLoginWall(searchPage.url(), searchPage.title())) {
                            log.error("Scraper: session cookies appear EXPIRED (redirected to '{}'). "
                                    + "Aborting the run; refresh config/linkedin-cookies.json.", searchPage.url());
                            visits.accept(new Visit(target.searchId(), VisitOutcome.LOGIN_WALL, 0, 0, 0));
                            next++;
                            break;
                        }
                        log.warn("Scraper: no job cards at {} (title '{}')", url, searchPage.title());
                        visits.accept(new Visit(target.searchId(), VisitOutcome.NO_CARDS, 0, 0, 0));
                        continue;
                    }

                    List<Card> cards = parseCards(searchPage.content(), searchPage.url(), site);
                    cardCount = cards.size();
                    log.info("Scraper: found {} job cards for {}", cards.size(), url);

                    for (Card card : cards) {
                        String link = LinkNormalizer.normalize(card.link());
                        if (!seen.add(link) || alreadyKnown.test(link)) {
                            known++;
                            continue;
                        }
                        if (emitted >= config.getMaxNewJobsPerRun()) {
                            log.warn("Scraper: reached job.scraper.max-new-jobs-per-run={}; stopping", emitted);
                            visits.accept(new Visit(target.searchId(), VisitOutcome.CUT_SHORT, cardCount, known, found));
                            next++;
                            break outer;
                        }

                        String description = card.snippet();
                        if (detailPage != null) {
                            String full = fetchDescription(detailPage, link, site);
                            if (!full.isBlank()) description = full;
                            pause();
                        }
                        sink.accept(new ScrapedJob(card.title(), card.company(), description, link, target.searchId()));
                        emitted++;
                        found++;
                    }
                    visits.accept(new Visit(target.searchId(),
                            cardCount == 0 ? VisitOutcome.NO_CARDS : VisitOutcome.OK, cardCount, known, found));
                    pause();
                } catch (Exception e) {
                    log.error("Scraper: failed to process {} - {}", url, e.getMessage());
                    visits.accept(new Visit(target.searchId(), VisitOutcome.FAILED, cardCount, known, found));
                }
            }
            browser.close();
        } catch (Exception e) {
            log.error("Scraper: Playwright initialization failed - {}", e.getMessage());
        }
        for (; next < targets.size(); next++) {
            visits.accept(new Visit(targets.get(next).searchId(), VisitOutcome.NOT_VISITED, 0, 0, 0));
        }
        log.info("Scraper: emitted {} new jobs", emitted);
    }

    // ---------------------------------------------------------------- parsing (pure, testable)

    /** Extracts job cards from search-results HTML. */
    static List<Card> parseCards(String html, String baseUrl, ScraperConfig.Site site) {
        Document doc = Jsoup.parse(html, baseUrl == null ? "" : baseUrl);
        List<Card> cards = new ArrayList<>();
        for (Element el : doc.select(site.getContainerSelector())) {
            String title = text(el, site.getTitleSelector());
            String link = link(el, site.getLinkSelector());
            if (title.isBlank() || link.isBlank()) continue;
            String company = text(el, site.getCompanySelector());
            cards.add(new Card(title, company.isBlank() ? "Unknown Company" : company,
                    text(el, site.getDescriptionSelector()), link));
        }
        return cards;
    }

    /** True when the browser landed on a login/sign-up wall instead of the requested page. */
    static boolean isLoginWall(String url, String title) {
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
        String t = title == null ? "" : title.toLowerCase(Locale.ROOT);
        return u.contains("/login") || u.contains("/authwall") || u.contains("/checkpoint")
                || u.contains("/signup") || t.contains("sign in") || t.contains("log in") || t.contains("sign up");
    }

    /** Converts a description element to text, keeping paragraph and list breaks. */
    static String descriptionText(Element el) {
        Element copy = el.clone();
        copy.select("br").after("\\n");
        copy.select("p, li, h1, h2, h3, h4, ul, ol, div").before("\\n").after("\\n");
        String text = copy.text().replace("\\n", "\n");
        return text.replaceAll("[ \\t]*\\n[ \\t]*", "\n").replaceAll("\\n{2,}", "\n").trim();
    }

    // ---------------------------------------------------------------- browser helpers

    private String fetchDescription(Page page, String link, ScraperConfig.Site site) {
        try {
            page.navigate(link, new Page.NavigateOptions()
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(30_000));
            page.waitForSelector(site.getDetailDescriptionSelector(),
                    new Page.WaitForSelectorOptions().setTimeout(8_000));
            Element el = Jsoup.parse(page.content()).selectFirst(site.getDetailDescriptionSelector());
            return el == null ? "" : descriptionText(el);
        } catch (Exception e) {
            log.warn("Scraper: could not read description for {} - {}", link, e.getMessage());
            return "";
        }
    }

    private void pause() {
        int min = Math.max(0, config.getMinDelayMs());
        int max = Math.max(min, config.getMaxDelayMs());
        try {
            Thread.sleep(min + (max > min ? random.nextInt(max - min + 1) : 0));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void loadCookies(BrowserContext context) {
        try {
            String cookiePath = config.getCookiesPath();
            String json = Files.readString(Paths.get(cookiePath));
            List<CookieModel> cookies = gson.fromJson(json, new TypeToken<List<CookieModel>>() {}.getType());

            long now = System.currentTimeMillis() / 1000;
            List<com.microsoft.playwright.options.Cookie> loaded = new ArrayList<>();
            for (CookieModel c : cookies) {
                if (c.name == null || c.value == null) continue;
                if ("li_at".equals(c.name) && c.expirationDate != null && c.expirationDate < now) {
                    log.error("Scraper: the LinkedIn 'li_at' session cookie has EXPIRED; export fresh cookies.");
                }
                var cookie = new com.microsoft.playwright.options.Cookie(c.name, c.value);
                cookie.setDomain(c.domain);
                cookie.setPath(c.path);
                cookie.setSecure(c.secure);
                cookie.setHttpOnly(c.httpOnly);
                if (c.expirationDate != null) cookie.setExpires(c.expirationDate);
                SameSiteAttribute sameSite = sameSite(c.sameSite);
                if (sameSite != null) cookie.setSameSite(sameSite);
                loaded.add(cookie);
            }
            context.addCookies(loaded);
            log.info("Scraper: loaded {} session cookies from {}", loaded.size(), cookiePath);
        } catch (Exception e) {
            log.error("Scraper: failed to load session cookies - {}. Falling back to guest view.", e.getMessage());
        }
    }

    static SameSiteAttribute sameSite(String value) {
        if (value == null) return null;
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "no_restriction", "none" -> SameSiteAttribute.NONE;
            case "lax" -> SameSiteAttribute.LAX;
            case "strict" -> SameSiteAttribute.STRICT;
            default -> null;
        };
    }

    private static class CookieModel {
        String domain;
        String name;
        String value;
        String path;
        boolean secure;
        boolean httpOnly;
        String sameSite;
        Double expirationDate;
    }

    private static String text(Element card, String selector) {
        if (selector == null || selector.isBlank()) return "";
        Element el = card.selectFirst(selector);
        return el != null ? el.text().trim() : "";
    }

    private static String link(Element card, String selector) {
        if (selector == null || selector.isBlank()) return "";
        Element el = card.selectFirst(selector);
        if (el == null) return "";
        String abs = el.absUrl("href");
        return abs.isBlank() ? el.attr("href") : abs;
    }
}
