package com.localjobagent.service;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/**
 * Shared service to manage the Master Resume.
 * Ensures that TriageAgent and ResumeAdapterAgent use the same source of truth.
 */
@Service
public class ResumeService {
    private static final Logger log = LoggerFactory.getLogger(ResumeService.class);

    private final ResourceLoader resourceLoader;

    @Value("${app.resume.path:master-resume.tex}")
    private String resumePath;

    private String cachedResume;
    private String cachedPlainText;

    public ResumeService(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }

    @PostConstruct
    public void init() {
        loadResume();
    }

    private void loadResume() {
        log.info("Loading master resume from: {}", resumePath);
        try {
            Resource resource = resourceLoader.getResource("classpath:" + resumePath);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
                this.cachedResume = reader.lines().collect(Collectors.joining("\n"));
                this.cachedPlainText = toPlainText(cachedResume);
                log.info("Successfully loaded master resume ({} characters, {} as plain text).",
                        cachedResume.length(), cachedPlainText.length());
            }
        } catch (IOException e) {
            log.error("CRITICAL: Could not load master resume from path {}: {}", resumePath, e.getMessage());
            throw new RuntimeException("Failed to load master resume. The application cannot function without it.", e);
        }
    }

    /**
     * Returns the content of the master resume.
     * @return The resume text as a String.
     */
    public String getMasterResume() {
        return cachedResume;
    }

    /**
     * Compact plain-text version of the resume (no LaTeX markup or contact header),
     * used in triage prompts to save context tokens.
     */
    public String getMasterResumePlainText() {
        return cachedPlainText;
    }

    /** True for a whole LaTeX document (rows saved before Phase 3 hold fragments, not documents). */
    public static boolean isCompleteDocument(String tex) {
        return tex != null && tex.contains("\\documentclass") && tex.contains("\\end{document}");
    }

    /** Package-private for testing. */
    public static String toPlainText(String tex) {
        String t = tex;
        int begin = t.indexOf("\\begin{document}");
        if (begin >= 0) t = t.substring(begin + "\\begin{document}".length());
        int end = t.indexOf("\\end{document}");
        if (end >= 0) t = t.substring(0, end);

        t = t.replaceAll("(?m)^\\s*%.*$", "");                                   // comment lines
        t = t.replaceAll("(?s)\\\\begin\\{tabular\\*\\}.*?\\\\end\\{tabular\\*\\}", ""); // contact header
        t = t.replaceAll("\\\\(?:begin|end)\\{[^}]*\\}(\\[[^\\]]*\\])?", "");           // environments
        t = t.replaceAll("\\\\resumesection\\{([^}]*)\\}", "\n## $1");
        t = t.replaceAll("\\\\resumeSubheading\\s*\\{([^}]*)\\}\\s*\\{([^}]*)\\}\\s*\\{([^}]*)\\}\\s*\\{([^}]*)\\}",
                "\n$1 | $3 | $4 | $2");
        t = t.replaceAll("\\\\resumeItemTech\\s*\\{([^}]*)\\}\\s*\\{", "- $1: ");
        t = t.replaceAll("\\\\resumeItem\\s*\\{", "- ");
        t = t.replaceAll("\\\\item\\s*", "\n");
        t = t.replaceAll("\\\\href\\{[^}]*\\}\\{([^}]*)\\}", "$1");
        t = t.replace("\\&", "&").replace("\\%", "%").replace("\\$", "$");
        t = t.replaceAll("\\\\[a-zA-Z]+\\*?(\\[[^\\]]*\\])?", "");             // remaining commands
        t = t.replaceAll("[{}]", "");
        t = t.replaceAll("[ \\t]+", " ");
        t = t.replaceAll("(?m)^ +| +$", "");
        t = t.replaceAll("\\n{3,}", "\n\n");
        return t.trim();
    }
}
