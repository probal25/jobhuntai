package com.localjobagent.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.JacksonAnnotationIntrospector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Turns a plain-language job request into a {@link SearchIntent} with the local LLM, using the same
 * schema-constrained output as {@link TriageAgent}. Never throws: failures come back as an error text.
 */
@Service
public class SearchIntentParser {

    /** Longest request sent to the model. */
    public static final int MAX_INPUT = 2000;

    private static final Logger log = LoggerFactory.getLogger(SearchIntentParser.class);

    public record Outcome(SearchIntent intent, String error) {
        public boolean ok() {
            return intent != null;
        }
    }

    private final OllamaChatModel chatModel;
    private final ObjectMapper objectMapper;
    private final Map<String, Object> schema;
    private final String systemPrompt;

    @Value("${triage.keep-alive:30m}")
    private String keepAlive = "30m";

    public SearchIntentParser(OllamaChatModel chatModel, ObjectMapper objectMapper) {
        this.chatModel = chatModel;
        // "required" in SearchIntent makes Ollama's schema always fill every field; when reading, a missing
        // field just falls back to the record's default instead of failing the whole answer.
        this.objectMapper = objectMapper.copy()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .setAnnotationIntrospector(new JacksonAnnotationIntrospector() {
                    @Override
                    public Boolean hasRequiredMarker(AnnotatedMember m) {
                        return null;
                    }
                });
        this.schema = new BeanOutputConverter<>(SearchIntent.class).getJsonSchemaMap();
        this.systemPrompt = load("prompts/search-intent-system.txt");
    }

    public Outcome parse(String request) {
        if (request == null || request.isBlank()) return new Outcome(null, "Describe the job you are looking for.");
        String text = request.length() > MAX_INPUT ? request.substring(0, MAX_INPUT) : request;
        try {
            OllamaOptions options = OllamaOptions.builder()
                    .temperature(0.0).numPredict(512).keepAlive(keepAlive).format(schema).build();
            ChatResponse response = chatModel.call(new Prompt(
                    List.of(new SystemMessage(systemPrompt), new UserMessage(text)), options));
            if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
                return new Outcome(null, "The local model returned nothing.");
            }
            Outcome out = read(response.getResult().getOutput().getText());
            return out.ok() ? new Outcome(keepStatedWorkType(out.intent(), text), null) : out;
        } catch (Exception e) {
            log.warn("SearchIntentParser: Ollama call failed - {}", e.getMessage());
            return new Outcome(null, "Could not reach the local model (is Ollama running?): " + e.getMessage());
        }
    }

    private static final java.util.regex.Pattern WORK_TYPE_WORDS = java.util.regex.Pattern.compile(
            "remote|hybrid|on-?site|on site|in[- ]office|in the office|from home|wfh|home office",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Small models guess a work type from a city name; keep it only if the request mentions one. */
    static SearchIntent keepStatedWorkType(SearchIntent intent, String request) {
        if (intent.workType() == SearchIntent.WorkType.ANY || WORK_TYPE_WORDS.matcher(request).find()) return intent;
        return intent.withWorkType(SearchIntent.WorkType.ANY);
    }

    /** Package-private for tests. */
    Outcome read(String raw) {
        if (raw == null) return new Outcome(null, "The local model returned nothing.");
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) return new Outcome(null, "The local model did not return JSON.");
        try {
            SearchIntent intent = objectMapper.readValue(raw.substring(start, end + 1), SearchIntent.class);
            if (intent.roles().isEmpty() && intent.skills().isEmpty()) {
                return new Outcome(null, "No job title or skill was recognised. Try naming a role, e.g. \"Backend Engineer\".");
            }
            return new Outcome(intent, null);
        } catch (Exception e) {
            log.debug("SearchIntentParser: invalid output {}", raw);
            return new Outcome(null, "The local model returned an unreadable answer.");
        }
    }

    private static String load(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load prompt " + path, e);
        }
    }
}
