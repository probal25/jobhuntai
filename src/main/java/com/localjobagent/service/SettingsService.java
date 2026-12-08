package com.localjobagent.service;

import com.localjobagent.entity.AppSetting;
import com.localjobagent.repository.AppSettingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Current {@link Settings}: the application.properties values, overridden by anything saved on the
 * settings page (table {@code app_settings}). Cached in memory; saving or resetting refreshes the cache.
 */
@Service
public class SettingsService {

    static final String COUNTRIES = "triage.target-countries";
    static final String KEYWORDS = "job.filter.exclude-title-keywords";
    static final String PARALLELISM = "job.workflow.llm-parallelism";
    /** The rows this service owns in app_settings (other features keep their own rows there). */
    static final List<String> NAMES = List.of(COUNTRIES, KEYWORDS, PARALLELISM);

    private static final Logger log = LoggerFactory.getLogger(SettingsService.class);

    private final AppSettingRepository repository;
    private final Settings defaults;
    private volatile Settings current;

    public SettingsService(
            AppSettingRepository repository,
            @Value("${triage.target-countries:Germany, Luxembourg, Estonia, Netherlands}") String countries,
            @Value("${job.filter.exclude-title-keywords:intern,internship,junior,trainee,working student,werkstudent,praktikum,apprentice,ausbildung}")
            List<String> keywords,
            @Value("${job.workflow.llm-parallelism:2}") int parallelism) {
        this.repository = repository;
        this.defaults = new Settings(countries, keywords, parallelism);
    }

    /** The settings in force now (loaded from the database on first use). */
    public Settings current() {
        Settings s = current;
        if (s == null) {
            synchronized (this) {
                if (current == null) current = load();
                s = current;
            }
        }
        return s;
    }

    /** The application.properties values, as used after "Reset to defaults". */
    public Settings defaults() {
        return defaults;
    }

    /** Names of the settings that currently differ from application.properties. */
    public List<String> overridden() {
        Settings s = current();
        List<String> names = new ArrayList<>();
        if (!s.targetCountries().equals(defaults.targetCountries())) names.add(COUNTRIES);
        if (!s.excludedTitleKeywords().equals(defaults.excludedTitleKeywords())) names.add(KEYWORDS);
        if (s.llmParallelism() != defaults.llmParallelism()) names.add(PARALLELISM);
        return names;
    }

    /** Stores the values that differ from the defaults and removes the ones that match them. */
    @Transactional
    public synchronized Settings save(Settings settings) {
        store(COUNTRIES, settings.targetCountries(), defaults.targetCountries());
        store(KEYWORDS, settings.excludedTitleKeywordsText(), defaults.excludedTitleKeywordsText());
        store(PARALLELISM, String.valueOf(settings.llmParallelism()), String.valueOf(defaults.llmParallelism()));
        current = settings;
        log.info("Settings saved: {}", settings);
        return settings;
    }

    /**
     * Adds countries (e.g. from a new search) to the target countries, keeping the current order.
     *
     * @return the countries that were actually added (case-insensitive check)
     */
    @Transactional
    public synchronized List<String> addTargetCountries(List<String> countries) {
        Settings s = current();
        List<String> have = Settings.splitList(s.targetCountries());
        List<String> added = countries.stream().map(String::strip).filter(c -> !c.isEmpty())
                .filter(c -> have.stream().noneMatch(h -> h.equalsIgnoreCase(c)))
                .distinct().toList();
        if (!added.isEmpty()) {
            save(new Settings(s.targetCountries() + ", " + String.join(", ", added),
                    s.excludedTitleKeywords(), s.llmParallelism()));
        }
        return added;
    }

    @Transactional
    public synchronized Settings reset() {
        repository.deleteAllById(NAMES);
        current = defaults;
        log.info("Settings reset to application.properties");
        return defaults;
    }

    private void store(String name, String value, String defaultValue) {
        if (value.equals(defaultValue)) repository.deleteById(name);
        else repository.save(new AppSetting(name, value));
    }

    private Settings load() {
        Map<String, String> saved = repository.findAll().stream()
                .filter(a -> NAMES.contains(a.getName()))
                .collect(Collectors.toMap(AppSetting::getName, AppSetting::getValue));
        if (saved.isEmpty()) return defaults;
        Settings s = new Settings(
                saved.getOrDefault(COUNTRIES, defaults.targetCountries()),
                saved.containsKey(KEYWORDS) ? Settings.splitList(saved.get(KEYWORDS)) : defaults.excludedTitleKeywords(),
                parse(saved.get(PARALLELISM), Integer::parseInt, defaults.llmParallelism()));
        log.info("Settings loaded with dashboard overrides for {}", saved.keySet());
        return s;
    }

    private static <T> T parse(String value, Function<String, T> parser, T fallback) {
        if (value == null) return fallback;
        try {
            return parser.apply(value.strip());
        } catch (RuntimeException e) {
            log.warn("Ignoring unreadable setting value '{}'", value);
            return fallback;
        }
    }
}
