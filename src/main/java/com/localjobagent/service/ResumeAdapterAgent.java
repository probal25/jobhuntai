package com.localjobagent.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * AGENT 3 - RESUME ADAPTER
 *
 * Asks the LLM for a structured rewording of the summary and experience bullets (never a whole
 * LaTeX file), validates it against the master resume, and renders a complete .tex by replacing
 * only those regions of the master template.
 */
@Service
public class ResumeAdapterAgent {

    private static final Logger log = LoggerFactory.getLogger(ResumeAdapterAgent.class);
    private static final int MAX_JOB_DESCRIPTION_LENGTH = 4000;

    private final OllamaChatModel chatModel;
    private final ObjectMapper objectMapper;
    private final MasterResumeDocument master;
    private final ResumeFactGuard guard;
    private final String systemPrompt;
    private final Map<String, Object> responseSchema;

    @Value("${tailor.num-predict:2048}")
    private int numPredict;

    @Value("${triage.keep-alive:30m}")
    private String keepAlive;

    public ResumeAdapterAgent(OllamaChatModel chatModel, ResumeService resumeService, ObjectMapper objectMapper) {
        this.chatModel = chatModel;
        this.objectMapper = objectMapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.master = new MasterResumeDocument(resumeService.getMasterResume());
        this.guard = new ResumeFactGuard(resumeService.getMasterResumePlainText());
        this.systemPrompt = load("prompts/resume-tailor-system.txt");
        this.responseSchema = new BeanOutputConverter<>(TailoredResume.class).getJsonSchemaMap();
        if (master.entries().isEmpty() || !master.hasSummary()) {
            log.warn("ResumeAdapterAgent: could not locate summary/experience in master resume; tailoring will be a no-op");
        }
    }

    /**
     * @return a complete, compilable LaTeX document, or an empty string if the LLM call failed
     *         (so the workflow retries the job on a later run)
     */
    public String tailorResume(JobScraperService.ScrapedJob job, TriageResult triage) {
        log.info("ResumeAdapterAgent: tailoring for '{}'", job.title());
        try {
            OllamaOptions options = OllamaOptions.builder()
                    .temperature(0.2)
                    .numPredict(numPredict)
                    .keepAlive(keepAlive)
                    .format(responseSchema)
                    .build();

            ChatResponse response = chatModel.call(new Prompt(
                    List.of(new SystemMessage(systemPrompt), new UserMessage(userPrompt(job, triage))), options));
            if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
                log.error("ResumeAdapterAgent: empty response for '{}'", job.title());
                return "";
            }

            TailoredResume proposal = parse(response.getResult().getOutput().getText());
            if (proposal == null) {
                return "";
            }
            MasterResumeDocument.Rendered rendered = master.render(proposal, guard);
            rendered.notes().forEach(n -> log.info("ResumeAdapterAgent [{}]: {}", job.title(), n));
            log.info("ResumeAdapterAgent: '{}' summaryChanged={} entriesChanged={}",
                    job.title(), rendered.summaryChanged(), rendered.entriesChanged());
            return rendered.tex();
        } catch (Exception e) {
            log.error("ResumeAdapterAgent: failed for '{}' - {}", job.title(), e.getMessage());
            return "";
        }
    }

    /** Package-private for tests. */
    TailoredResume parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        try {
            return objectMapper.readValue(raw.substring(start, end + 1), TailoredResume.class);
        } catch (Exception e) {
            log.error("ResumeAdapterAgent: invalid LLM JSON - {}", e.getMessage());
            return null;
        }
    }

    String userPrompt(JobScraperService.ScrapedJob job, TriageResult triage) {
        StringBuilder sb = new StringBuilder();
        sb.append("ORIGINAL SUMMARY:\n").append(ResumeService.toPlainText(master.rawSummary())).append("\n\n");
        sb.append("ORIGINAL EXPERIENCE:\n");
        for (MasterResumeDocument.Entry e : master.entries()) {
            sb.append("[entry ").append(e.index()).append("] ")
                    .append(e.company()).append(" | ").append(e.title()).append(" | ").append(e.dates()).append('\n');
            for (int i = 0; i < e.rawBullets().size(); i++) {
                sb.append("  ").append(i).append(": ").append(ResumeService.toPlainText(e.rawBullets().get(i))).append('\n');
            }
        }
        sb.append("\nTARGET JOB: ").append(job.title()).append('\n');
        sb.append("JOB DESCRIPTION:\n").append(truncate(job.description())).append("\n\n");
        sb.append("FIT NOTES: ").append(triage.getReasoning() == null ? "" : triage.getReasoning()).append('\n');
        if (triage.getMatchedSkills() != null && !triage.getMatchedSkills().isEmpty()) {
            sb.append("MATCHED SKILLS TO EMPHASISE: ").append(String.join(", ", triage.getMatchedSkills())).append('\n');
        }
        return sb.toString();
    }

    private static String truncate(String s) {
        if (s == null || s.isBlank()) return "(no description available)";
        return s.length() <= MAX_JOB_DESCRIPTION_LENGTH ? s : s.substring(0, MAX_JOB_DESCRIPTION_LENGTH) + "\n...[truncated]";
    }

    private static String load(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load prompt " + path, e);
        }
    }
}
