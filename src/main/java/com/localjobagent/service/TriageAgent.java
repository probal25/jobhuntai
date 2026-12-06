package com.localjobagent.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * AGENT 2 - JOB TRIAGE
 *
 * The LLM only extracts structured facts ({@link TriageAssessment}), constrained by a JSON
 * schema. Java computes the score, match and recommendation ({@link TriageDecision}).
 * Prompt construction lives in {@link TriagePromptBuilder}.
 */
@Service
public class TriageAgent {

    private static final Logger log = LoggerFactory.getLogger(TriageAgent.class);

    private final OllamaChatModel chatModel;
    private final TriagePromptBuilder promptBuilder;
    private final ObjectMapper objectMapper;
    private final Map<String, Object> responseSchema;

    @Value("${spring.ai.ollama.model:default}")
    private String model;

    @Value("${spring.ai.ollama.chat.options.num-ctx:8192}")
    private int numCtx;

    @Value("${triage.num-predict:1024}")
    private int numPredict;

    @Value("${triage.keep-alive:30m}")
    private String keepAlive;

    public TriageAgent(OllamaChatModel chatModel, TriagePromptBuilder promptBuilder, ObjectMapper objectMapper) {
        this.chatModel = chatModel;
        this.promptBuilder = promptBuilder;
        this.objectMapper = objectMapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.responseSchema = new BeanOutputConverter<>(TriageAssessment.class).getJsonSchemaMap();
    }

    public TriageResult evaluate(JobScraperService.ScrapedJob job) {
        if (job == null) {
            return TriageResult.failed("Job information is null");
        }
        log.info("TriageAgent: evaluating '{}' using model '{}'", job.title(), model);

        try {
            OllamaOptions options = OllamaOptions.builder()
                    .temperature(0.0)
                    .numPredict(numPredict)
                    .keepAlive(keepAlive)
                    .format(responseSchema)
                    .build();

            ChatResponse response = chatModel.call(new Prompt(promptBuilder.build(job), options));

            if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
                return TriageResult.failed("Empty response from Ollama");
            }
            logPromptSize(job, response);

            TriageResult result = parse(response.getResult().getOutput().getText());
            log.info("TRIAGE | '{}' | score={} match={} location={} visa={} seniority={} recommendation={}",
                    job.title(), result.getScore(), result.isMatch(), result.getLocationStatus(),
                    result.getVisaStatus(), result.getSeniorityStatus(), result.getRecommendation());
            return result;
        } catch (Exception e) {
            log.error("TriageAgent failed for '{}'", job.title(), e);
            return TriageResult.failed("Triage failed: " + e.getMessage());
        }
    }

    /** Package-private for tests. */
    TriageResult parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return TriageResult.failed("Empty LLM response");
        }
        try {
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start < 0 || end <= start) {
                return TriageResult.failed("No JSON object in LLM response");
            }
            TriageAssessment assessment = objectMapper.readValue(raw.substring(start, end + 1), TriageAssessment.class);
            return TriageDecision.decide(assessment);
        } catch (Exception e) {
            log.debug("Invalid LLM output: {}", raw);
            return TriageResult.failed("Invalid LLM response: " + e.getMessage());
        }
    }

    /** Warns when the prompt nearly fills the context window (Ollama then truncates silently). */
    private void logPromptSize(JobScraperService.ScrapedJob job, ChatResponse response) {
        var usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
        if (usage == null || usage.getPromptTokens() == null) return;
        int prompt = usage.getPromptTokens();
        int budget = numCtx - numPredict;
        if (prompt >= budget) {
            log.warn("TriageAgent: prompt for '{}' used {} tokens, budget is {} (num-ctx {} - num-predict {}); " +
                    "input was likely TRUNCATED", job.title(), prompt, budget, numCtx, numPredict);
        } else {
            log.info("TriageAgent: prompt tokens {} / budget {}", prompt, budget);
        }
    }
}
