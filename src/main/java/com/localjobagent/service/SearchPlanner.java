package com.localjobagent.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Turns a {@link SearchIntent} into LinkedIn queries: one per location and role, with the role in
 * quotes AND up to {@link #MAX_SKILLS_PER_QUERY} core skills (ANDing every skill usually finds nothing).
 * Pure Java, no LLM.
 */
public final class SearchPlanner {

    public static final int MAX_QUERIES = 8;
    public static final int MAX_SKILLS_PER_QUERY = 2;

    /** One proposed query; {@code duplicate} when an identical search is already saved. */
    public record Planned(SearchQuery query, boolean duplicate) {}

    /** {@code truncated} = more queries were possible than {@link #MAX_QUERIES}. */
    public record Plan(List<Planned> queries, boolean truncated) {}

    private SearchPlanner() {}

    /**
     * @param fallbackLocations used when the request names no location (the target countries)
     * @param existingUrls      URLs of saved searches, to flag duplicates
     */
    public static Plan plan(SearchIntent intent, List<String> fallbackLocations, Set<String> existingUrls) {
        List<String> skills = intent.skills().stream().limit(MAX_SKILLS_PER_QUERY).toList();
        List<String> keywordSets = new ArrayList<>();
        if (intent.roles().isEmpty()) {
            keywordSets.add(and(skills));
        } else {
            for (String role : intent.roles()) {
                List<String> terms = new ArrayList<>();
                terms.add(role);
                skills.stream().filter(s -> !s.equalsIgnoreCase(role)).forEach(terms::add);
                keywordSets.add(and(terms));
            }
        }

        List<String> locations = intent.locations().isEmpty() ? fallbackLocations : intent.locations();
        if (locations.isEmpty()) locations = List.of("");

        Integer days = switch (intent.postedWithinDays()) {
            case 1 -> 1;
            case 30 -> 30;
            default -> 7;
        };
        String workType = switch (intent.workType()) {
            case ONSITE -> "1";
            case REMOTE -> "2";
            case HYBRID -> "3";
            default -> null;
        };
        String experience = switch (intent.seniority()) {
            case INTERNSHIP -> "1";
            case ENTRY -> "2";
            case ASSOCIATE -> "3";
            case MID_SENIOR -> "4";
            case DIRECTOR -> "5";
            default -> null;
        };

        List<Planned> planned = new ArrayList<>();
        int possible = 0;
        for (String location : locations) {
            for (String keywords : keywordSets) {
                possible++;
                if (planned.size() >= MAX_QUERIES) continue;
                SearchQuery q = new SearchQuery(keywords, location, days, workType, experience, null);
                planned.add(new Planned(q, existingUrls.contains(q.toUrl())));
            }
        }
        return new Plan(planned, possible > MAX_QUERIES);
    }

    /** {@code "AI Engineer" AND "Java"}; quotes inside terms are dropped. */
    static String and(List<String> terms) {
        return terms.stream().map(t -> t.replace("\"", "").strip()).filter(t -> !t.isEmpty())
                .map(t -> "\"" + t + "\"").collect(Collectors.joining(" AND "));
    }
}
