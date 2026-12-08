package com.localjobagent.controller;

import com.localjobagent.entity.SavedSearch;
import com.localjobagent.service.SavedSearchService;
import com.localjobagent.service.SearchIntent;
import com.localjobagent.service.SearchIntentParser;
import com.localjobagent.service.SearchQuery;
import com.localjobagent.service.SearchRow;
import com.localjobagent.service.SearchYield;
import com.localjobagent.service.Settings;
import com.localjobagent.service.SettingsService;
import com.localjobagent.workflow.JobWorkflowOrchestrator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(SearchController.class)
class SearchControllerTest {

    @Autowired MockMvc mvc;
    @MockBean SavedSearchService searches;
    @MockBean SearchIntentParser parser;
    @MockBean SettingsService settings;
    @MockBean JobWorkflowOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        when(settings.current()).thenReturn(new Settings("Germany, Luxembourg", List.of("junior"), 2));
        when(searches.existingUrls()).thenReturn(Set.of());
        when(settings.addTargetCountries(anyList())).thenAnswer(i -> i.getArgument(0));
    }

    static SavedSearch saved(long id, String keywords, String location, boolean enabled, String workType) {
        SavedSearch s = new SavedSearch(new SearchQuery(keywords, location, 7, workType, null, null), null);
        s.setId(id);
        s.setEnabled(enabled);
        return s;
    }

    @Test
    void pageListsSavedSearchesWithLinksAndToggles() throws Exception {
        SavedSearch checked = saved(1, "\"AI Engineer\" AND \"Java\"", "Germany", true, null);
        checked.recordVisit(com.localjobagent.entity.VisitOutcome.OK, 25, 22, 3, java.time.LocalDateTime.now().minusHours(2));
        for (int i = 0; i < 3; i++) {
            checked.recordVisit(com.localjobagent.entity.VisitOutcome.OK, 25, 25, 0, java.time.LocalDateTime.now().minusHours(2));
        }
        when(searches.rows(any())).thenReturn(List.of(
                new SearchRow(checked, new SearchYield(14, 12, 3, 1, 58.4), "Checked 2 h ago: 25 results, 0 new",
                        "Nothing new in the last 3 runs"),
                new SearchRow(saved(2, "\"Spring AI\"", "Netherlands", false, "2"), SearchYield.NONE, "Not run yet", null)));
        when(searches.enabledCount()).thenReturn(1L);

        String html = mvc.perform(get("/searches"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Describe the job you want")))
                .andExpect(content().string(containsString("href=\"https://www.linkedin.com/jobs/search/?keywords=%22AI%20Engineer%22%20AND%20%22Java%22&amp;location=Germany&amp;sortBy=DD&amp;f_TPR=r604800\"")))
                .andExpect(content().string(containsString("Past week")))
                .andExpect(content().string(containsString("Remote")))
                .andExpect(content().string(containsString(">Disabled<")))
                .andExpect(content().string(containsString("action=\"/searches/2/enabled\"")))
                .andExpect(content().string(not(containsString("Review the searches"))))
                .andExpect(content().string(containsString("Checked 2 h ago: 25 results, 0 new")))
                .andExpect(content().string(containsString("All time: 14 found, 3 passed triage, 1 applied")))
                .andExpect(content().string(containsString(", avg score 58")))
                .andExpect(content().string(containsString("Nothing new in the last 3 runs")))
                .andExpect(content().string(containsString("Not run yet")))
                .andExpect(content().string(containsString("id=\"search-2\"")))
                .andReturn().getResponse().getContentAsString();
        dump("dashboard.dump.searches", html);
        verify(searches).rows(SearchRow.Sort.ADDED);

        mvc.perform(get("/searches").param("sort", "least-useful")).andExpect(status().isOk());
        verify(searches).rows(SearchRow.Sort.LEAST_USEFUL);
    }

    @Test
    void planShowsQueriesToReviewAndOffersMissingCountries() throws Exception {
        when(parser.parse("AI job in Germany or Estonia, Java and RAG")).thenReturn(new SearchIntentParser.Outcome(
                new SearchIntent(List.of("AI Engineer"), List.of("Java", "RAG"), List.of("Germany", "Estonia"), List.of(),
                        SearchIntent.WorkType.ANY, SearchIntent.Seniority.ANY, 7), null));
        when(searches.existingUrls()).thenReturn(Set.of(new SearchQuery("\"AI Engineer\" AND \"Java\" AND \"RAG\"", "Germany", 7).toUrl()));
        when(searches.rows(any())).thenReturn(List.of(new SearchRow(
                saved(1, "\"AI Engineer\" AND \"Java\" AND \"RAG\"", "Germany", true, null), SearchYield.NONE, "Not run yet", null)));

        String html = mvc.perform(post("/searches/plan").param("request", "AI job in Germany or Estonia, Java and RAG"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Review the searches")))
                .andExpect(content().string(containsString("Roles: AI Engineer · Skills: Java, RAG · Locations: Germany, Estonia")))
                .andExpect(content().string(containsString("value=\"&quot;AI Engineer&quot; AND &quot;Java&quot; AND &quot;RAG&quot;\"")))
                .andExpect(content().string(containsString("name=\"rows[1].location\" value=\"Estonia\"")))
                .andExpect(content().string(containsString("Already saved")))
                .andExpect(content().string(containsString("Add <span class=\"font-medium\">Estonia</span> to target countries")))
                .andExpect(content().string(not(containsString("Add <span class=\"font-medium\">Germany</span>"))))
                .andReturn().getResponse().getContentAsString();
        dump("dashboard.dump.review-searches", html);
    }

    @Test
    void cityInATargetCountryIsNotOfferedAsACountry() throws Exception {
        when(parser.parse(anyString())).thenReturn(new SearchIntentParser.Outcome(
                new SearchIntent(List.of("Data Scientist"), List.of("Python"), List.of("Berlin"), List.of("Germany"),
                        SearchIntent.WorkType.ANY, SearchIntent.Seniority.ENTRY, 7), null));
        mvc.perform(post("/searches/plan").param("request", "junior data scientist in Berlin"))
                .andExpect(content().string(containsString("name=\"rows[0].location\" value=\"Berlin\"")))
                .andExpect(content().string(not(containsString("to target countries"))));
    }

    @Test
    void parserFailureShowsTheErrorAndAnEmptyRowToFillIn() throws Exception {
        when(parser.parse(anyString())).thenReturn(new SearchIntentParser.Outcome(null, "Could not reach the local model (is Ollama running?): refused"));
        mvc.perform(post("/searches/plan").param("request", "anything"))
                .andExpect(content().string(containsString("is Ollama running?")))
                .andExpect(content().string(containsString("name=\"rows[0].keywords\" value=\"\"")));
        mvc.perform(get("/searches").param("manual", "true"))
                .andExpect(content().string(containsString("name=\"rows[0].keywords\"")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void saveKeepsCommasAndSkipsUntickedRows() throws Exception {
        when(searches.add(anyList(), any())).thenReturn(1);
        mvc.perform(post("/searches")
                        .param("sourceText", "Kafka work in Berlin")
                        .param("action", "save")
                        .param("rows[0].include", "on").param("_rows[0].include", "on")
                        .param("rows[0].keywords", "\"Backend Engineer\" AND \"Kafka\"")
                        .param("rows[0].location", "Berlin, Germany")
                        .param("rows[0].posted", "1").param("rows[0].workType", "2").param("rows[0].experience", "")
                        .param("_rows[1].include", "on")      // unticked
                        .param("rows[1].keywords", "\"Other\"").param("rows[1].location", "Paris").param("rows[1].posted", "")
                        .param("countries[0].name", "Berlin, Germany").param("countries[0].add", "on").param("_countries[0].add", "on")
                        .param("countries[1].name", "France").param("_countries[1].add", "on"))
                .andExpect(redirectedUrl("/searches"))
                .andExpect(flash().attribute("message", "Saved 1 search. Added Berlin, Germany to target countries."));

        ArgumentCaptor<List<SearchQuery>> saved = ArgumentCaptor.forClass(List.class);
        verify(searches).add(saved.capture(), eq("Kafka work in Berlin"));
        assertEquals(List.of(new SearchQuery("\"Backend Engineer\" AND \"Kafka\"", "Berlin, Germany", 1, "2", null, null)), saved.getValue());
        verify(settings).addTargetCountries(List.of("Berlin, Germany"));
        verify(orchestrator, never()).startAsync();
    }

    @Test
    void saveAndRunStartsARunAndGoesToTheJobs() throws Exception {
        when(searches.add(anyList(), any())).thenReturn(2);
        when(orchestrator.startAsync()).thenReturn(true);
        mvc.perform(post("/searches").param("action", "save-and-run")
                        .param("rows[0].include", "on").param("rows[0].keywords", "\"A\"")
                        .param("rows[1].include", "on").param("rows[1].keywords", "\"B\""))
                .andExpect(redirectedUrl("/"))
                .andExpect(flash().attribute("message", "Saved 2 searches. Run started."));
    }

    @Test
    void refusedWhileRunningOrInvalidAndTheReviewIsKept() throws Exception {
        when(orchestrator.isRunning()).thenReturn(true);
        mvc.perform(post("/searches").param("action", "save").param("rows[0].include", "on").param("rows[0].keywords", "\"Kept\""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("A run is in progress. Save again when it has finished.")))
                .andExpect(content().string(containsString("&quot;Kept&quot;")));

        when(orchestrator.isRunning()).thenReturn(false);
        mvc.perform(post("/searches").param("action", "save").param("_rows[0].include", "on").param("rows[0].keywords", "\"A\""))
                .andExpect(content().string(containsString("Tick at least one search to save.")));
        mvc.perform(post("/searches").param("action", "save").param("rows[0].include", "on").param("rows[0].keywords", " "))
                .andExpect(content().string(containsString("Every ticked search needs keywords.")));
        verify(searches, never()).add(anyList(), any());
    }

    @Test
    void toggleAndDelete() throws Exception {
        when(searches.setEnabled(3L, false)).thenReturn(java.util.Optional.of(saved(3, "\"Go\"", "Berlin", false, null)));
        mvc.perform(post("/searches/3/enabled").param("enabled", "false"))
                .andExpect(redirectedUrl("/searches"))
                .andExpect(flash().attribute("message", "Turned off: \"Go\" in Berlin."));
        mvc.perform(post("/searches/3/delete")).andExpect(redirectedUrl("/searches"));
        verify(searches).delete(3L);
    }

    private static void dump(String property, String html) throws Exception {
        String path = System.getProperty(property);
        if (path != null) Files.writeString(Path.of(path), html);
    }
}
