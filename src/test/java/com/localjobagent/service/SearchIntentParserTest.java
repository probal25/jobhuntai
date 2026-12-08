package com.localjobagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.ollama.OllamaChatModel;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SearchIntentParserTest {

    OllamaChatModel model = mock(OllamaChatModel.class);
    SearchIntentParser parser = new SearchIntentParser(model, new ObjectMapper());

    @Test
    void readsSchemaOutputAndFillsDefaults() {
        var out = parser.read("""
                ```json
                {"roles":["AI Engineer"],"skills":["Java","Java"," RAG "],"locations":["Germany"],
                 "workType":"REMOTE","postedWithinDays":7,"extra":1}
                ```""");
        assertTrue(out.ok(), out.error());
        assertEquals(List.of("AI Engineer"), out.intent().roles());
        assertEquals(List.of("Java", "RAG"), out.intent().skills());
        assertEquals(SearchIntent.WorkType.REMOTE, out.intent().workType());
        assertEquals(SearchIntent.Seniority.ANY, out.intent().seniority());
    }

    @Test
    void unusableAnswersBecomeErrors() {
        assertFalse(parser.read("I cannot help with that").ok());
        assertFalse(parser.read("{\"roles\": 5}").ok());
        var empty = parser.read("{\"roles\":[],\"skills\":[],\"locations\":[\"Germany\"],\"postedWithinDays\":7}");
        assertTrue(empty.error().startsWith("No job title or skill was recognised"));
    }

    @Test
    void workTypeIsKeptOnlyWhenTheRequestStatesOne() {
        var onsite = new SearchIntent(List.of("Data Scientist"), List.of(), List.of("Berlin"), List.of("Germany"),
                SearchIntent.WorkType.ONSITE, SearchIntent.Seniority.ENTRY, 7);
        assertEquals(SearchIntent.WorkType.ANY, SearchIntentParser.keepStatedWorkType(onsite, "junior data scientist in Berlin").workType());
        assertEquals(SearchIntent.WorkType.ONSITE, SearchIntentParser.keepStatedWorkType(onsite, "on-site job in Berlin").workType());
        assertEquals(List.of("Germany"), onsite.countriesOrLocations());
    }

    @Test
    void ollamaDownOrBlankInputNeverThrows() {
        when(model.call(any(org.springframework.ai.chat.prompt.Prompt.class))).thenThrow(new RuntimeException("Connection refused"));
        var out = parser.parse("Java job in Berlin");
        assertFalse(out.ok());
        assertTrue(out.error().contains("is Ollama running?"));
        assertEquals("Describe the job you are looking for.", parser.parse("  ").error());
    }
}
