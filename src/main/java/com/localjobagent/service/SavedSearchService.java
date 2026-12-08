package com.localjobagent.service;

import com.localjobagent.entity.AppSetting;
import com.localjobagent.entity.SavedSearch;
import com.localjobagent.repository.AppSettingRepository;
import com.localjobagent.repository.JobApplicationRepository;
import com.localjobagent.repository.SavedSearchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.localjobagent.entity.VisitOutcome;
import java.time.LocalDateTime;
import java.util.ArrayList;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The LinkedIn searches a run visits (table {@code saved_searches}). On the first start the URLs in
 * {@code job.scraper.endpoint-list} are imported once; after that the table is the only source.
 */
@Service
public class SavedSearchService {

    static final String IMPORTED_FLAG = "searches.imported";
    /** Id of the saved search the next run starts with (rotation, so the per-run limit does not always cut the same ones). */
    static final String NEXT_START = "searches.next-start";

    private static final Logger log = LoggerFactory.getLogger(SavedSearchService.class);

    private final SavedSearchRepository repository;
    private final AppSettingRepository settings;
    private final ScraperConfig scraperConfig;
    private final JobApplicationRepository jobs;

    public SavedSearchService(SavedSearchRepository repository, AppSettingRepository settings,
                              ScraperConfig scraperConfig, JobApplicationRepository jobs) {
        this.jobs = jobs;
        this.repository = repository;
        this.settings = settings;
        this.scraperConfig = scraperConfig;
    }

    public List<SavedSearch> list() {
        return repository.findAllByOrderByCreatedAtAscIdAsc();
    }

    /** Saved searches with their last visit and what they have found so far. */
    public List<SearchRow> rows(SearchRow.Sort sort) {
        return SearchRow.rows(list(), SearchYield.from(jobs.findSearchJobRows()), sort, LocalDateTime.now());
    }

    public Optional<SavedSearch> find(Long id) {
        return id == null ? Optional.empty() : repository.findById(id);
    }

    /** URLs of the enabled searches, in the order they were added. */
    public List<String> enabledUrls() {
        return repository.findByEnabledTrueOrderByCreatedAtAscIdAsc().stream().map(SavedSearch::getUrl).toList();
    }

    /** The enabled searches for a run, rotated to start where the previous run left off. */
    public List<JobScraperService.SearchTarget> targetsForRun() {
        Long start = settings.findById(NEXT_START).map(a -> parseId(a.getValue())).orElse(null);
        return rotate(repository.findByEnabledTrueOrderByCreatedAtAscIdAsc(), start).stream()
                .map(s -> new JobScraperService.SearchTarget(s.getId(), s.getUrl())).toList();
    }

    /** Stores each visit on its search and where the next run starts. */
    @Transactional
    public synchronized void recordRun(List<JobScraperService.Visit> visits) {
        LocalDateTime now = LocalDateTime.now();
        for (JobScraperService.Visit v : visits) {
            if (v.searchId() == null) continue;
            repository.findById(v.searchId()).ifPresent(s -> {
                s.recordVisit(v.outcome(), v.cards(), v.known(), v.newJobs(), now);
                repository.save(s);
            });
        }
        Long next = nextStart(visits);
        if (next != null) settings.save(new AppSetting(NEXT_START, String.valueOf(next)));
    }

    /** Starts at the first search whose id is at least {@code startId} (searches are in id order), wrapping round. */
    static List<SavedSearch> rotate(List<SavedSearch> searches, Long startId) {
        if (startId == null || searches.isEmpty()) return searches;
        int from = 0;
        for (int i = 0; i < searches.size(); i++) {
            if (searches.get(i).getId() >= startId) { from = i; break; }
        }
        List<SavedSearch> rotated = new ArrayList<>(searches.subList(from, searches.size()));
        rotated.addAll(searches.subList(0, from));
        return rotated;
    }

    /**
     * Next run starts at the first search this run did not reach; if it reached them all, one further
     * along, so every search takes a turn at the front. Null = keep the current start.
     */
    static Long nextStart(List<JobScraperService.Visit> visits) {
        for (JobScraperService.Visit v : visits) {
            if (v.outcome() == VisitOutcome.NOT_VISITED && v.searchId() != null) return v.searchId();
        }
        return visits.size() > 1 ? visits.get(1).searchId() : null;
    }

    private static Long parseId(String value) {
        try {
            return Long.valueOf(value.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public long enabledCount() {
        return repository.countByEnabledTrue();
    }

    /** URLs of all saved searches, to flag duplicates in a new plan. */
    public Set<String> existingUrls() {
        Set<String> urls = new HashSet<>();
        list().forEach(s -> urls.add(s.getUrl()));
        return urls;
    }

    /**
     * Saves the queries that are not already saved (same URL).
     *
     * @return how many were added
     */
    public synchronized int add(List<SearchQuery> queries, String sourceText) {
        Set<String> existing = existingUrls();
        int added = 0;
        for (SearchQuery q : queries) {
            if (q.keywords().isBlank() || !existing.add(q.toUrl())) continue;
            repository.save(new SavedSearch(q, sourceText));
            added++;
        }
        return added;
    }

    public Optional<SavedSearch> setEnabled(Long id, boolean enabled) {
        return repository.findById(id).map(s -> {
            s.setEnabled(enabled);
            return repository.save(s);
        });
    }

    public void delete(Long id) {
        repository.deleteById(id);
    }

    /** One-time import of job.scraper.endpoint-list. Deleting every search later does not re-import. */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void importConfiguredUrls() {
        if (settings.existsById(IMPORTED_FLAG)) return;
        List<String> urls = scraperConfig.getEndpointList() == null ? List.of() : scraperConfig.getEndpointList();
        int imported = 0;
        for (String url : urls) {
            if (url == null || url.isBlank()) continue;
            Optional<SearchQuery> q = SearchQuery.fromUrl(url);
            if (q.isEmpty()) {
                log.warn("Saved searches: skipped '{}' (not a LinkedIn job search with keywords)", url);
                continue;
            }
            imported += add(List.of(q.get()), "Imported from job.scraper.endpoint-list");
        }
        settings.save(new AppSetting(IMPORTED_FLAG, String.valueOf(imported)));
        log.info("Saved searches: imported {} of {} URLs from job.scraper.endpoint-list", imported, urls.size());
    }
}
