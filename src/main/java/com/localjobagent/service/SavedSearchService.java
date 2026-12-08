package com.localjobagent.service;

import com.localjobagent.entity.AppSetting;
import com.localjobagent.entity.SavedSearch;
import com.localjobagent.repository.AppSettingRepository;
import com.localjobagent.repository.SavedSearchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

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

    private static final Logger log = LoggerFactory.getLogger(SavedSearchService.class);

    private final SavedSearchRepository repository;
    private final AppSettingRepository settings;
    private final ScraperConfig scraperConfig;

    public SavedSearchService(SavedSearchRepository repository, AppSettingRepository settings, ScraperConfig scraperConfig) {
        this.repository = repository;
        this.settings = settings;
        this.scraperConfig = scraperConfig;
    }

    public List<SavedSearch> list() {
        return repository.findAllByOrderByCreatedAtAscIdAsc();
    }

    /** URLs for a run, in the order the searches were added. */
    public List<String> enabledUrls() {
        return repository.findByEnabledTrueOrderByCreatedAtAscIdAsc().stream().map(SavedSearch::getUrl).toList();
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
