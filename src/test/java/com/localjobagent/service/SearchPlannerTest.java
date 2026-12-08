package com.localjobagent.service;

import com.localjobagent.service.SearchIntent.Seniority;
import com.localjobagent.service.SearchIntent.WorkType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SearchPlannerTest {

    static SearchIntent intent(List<String> roles, List<String> skills, List<String> locations) {
        return new SearchIntent(roles, skills, locations, List.of(), WorkType.ANY, Seniority.ANY, 7);
    }

    @Test
    void onePerLocationAndRoleWithAtMostTwoSkills() {
        var plan = SearchPlanner.plan(intent(List.of("AI Engineer", "ML Engineer"),
                List.of("Java", "Spring Boot", "RAG"), List.of("Germany", "Netherlands")), List.of(), Set.of());

        assertEquals(4, plan.queries().size());
        assertFalse(plan.truncated());
        SearchQuery first = plan.queries().get(0).query();
        assertEquals("\"AI Engineer\" AND \"Java\" AND \"Spring Boot\"", first.keywords());
        assertEquals("Germany", first.location());
        assertEquals(7, first.postedWithinDays());
        assertEquals("Netherlands", plan.queries().get(3).query().location());
        assertEquals("\"ML Engineer\" AND \"Java\" AND \"Spring Boot\"", plan.queries().get(3).query().keywords());
    }

    @Test
    void noRoleMeansSkillsOnlyAndNoLocationMeansTargetCountries() {
        var plan = SearchPlanner.plan(intent(List.of(), List.of("Kafka", "Java", "Go"), List.of()),
                List.of("Estonia", "Luxembourg"), Set.of());
        assertEquals(List.of("Estonia", "Luxembourg"), plan.queries().stream().map(p -> p.query().location()).toList());
        assertEquals("\"Kafka\" AND \"Java\"", plan.queries().get(0).query().keywords());
    }

    @Test
    void filtersMapToLinkedInCodes() {
        var i = new SearchIntent(List.of("Backend Engineer"), List.of(), List.of("Berlin"), List.of("Germany"), WorkType.REMOTE, Seniority.MID_SENIOR, 30);
        SearchQuery q = SearchPlanner.plan(i, List.of(), Set.of()).queries().get(0).query();
        assertEquals("\"Backend Engineer\"", q.keywords());
        assertEquals("2", q.workType());
        assertEquals("4", q.experience());
        assertEquals(30, q.postedWithinDays());
    }

    @Test
    void capsAtEightAndFlagsDuplicates() {
        var many = intent(List.of("A", "B", "C"), List.of(), List.of("DE", "NL", "LU"));
        var plan = SearchPlanner.plan(many, List.of(), Set.of());
        assertEquals(SearchPlanner.MAX_QUERIES, plan.queries().size());
        assertTrue(plan.truncated());

        String existing = new SearchQuery("\"A\"", "DE", 7).toUrl();
        var again = SearchPlanner.plan(intent(List.of("A"), List.of(), List.of("DE", "NL")), List.of(), Set.of(existing));
        assertTrue(again.queries().get(0).duplicate());
        assertFalse(again.queries().get(1).duplicate());
    }

    @Test
    void quotesInsideTermsAreDroppedAndRoleIsNotRepeatedAsSkill() {
        assertEquals("\"C++ Dev\" AND \"Qt\"", SearchPlanner.and(List.of("\"C++ Dev\"", " Qt ", "")));
        var plan = SearchPlanner.plan(intent(List.of("Java"), List.of("java", "Spring"), List.of("DE")), List.of(), Set.of());
        assertEquals("\"Java\" AND \"Spring\"", plan.queries().get(0).query().keywords());
    }
}
