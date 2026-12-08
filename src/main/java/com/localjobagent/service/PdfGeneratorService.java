package com.localjobagent.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Compiles a complete LaTeX resume to PDF with pdflatex.
 * Each compile runs in its own temp directory with a timeout; only a verified PDF is kept.
 */
@Service
public class PdfGeneratorService {

    private static final Logger log = LoggerFactory.getLogger(PdfGeneratorService.class);

    private final ResumeService resumeService;
    private final Path outputDir;
    private final String configuredPdflatex;
    private final long timeoutSeconds;

    public PdfGeneratorService(
            ResumeService resumeService,
            @Value("${app.resume.output-dir:generated_resumes}") String outputDir,
            @Value("${app.latex.pdflatex-path:/Library/TeX/texbin/pdflatex}") String pdflatexPath,
            @Value("${app.latex.timeout-seconds:60}") long timeoutSeconds) {
        this.resumeService = resumeService;
        this.outputDir = Paths.get(outputDir).toAbsolutePath();
        this.configuredPdflatex = pdflatexPath;
        this.timeoutSeconds = timeoutSeconds;
        try {
            Files.createDirectories(this.outputDir);
        } catch (IOException e) {
            log.error("Could not create output directory {}: {}", this.outputDir, e.getMessage());
        }
    }

    /**
     * @param tailoredTex a complete LaTeX document from {@link ResumeAdapterAgent}. Anything that is not
     *                    a full document (e.g. rows saved by older versions) falls back to the master resume.
     * @return path of the generated PDF, or null on failure
     */
    public Path generatePdf(String tailoredTex) {
        try {
            return compile(tailoredTex);
        } catch (Exception e) {
            log.error("PdfGenerator: failed to generate PDF - {}", e.getMessage());
            return null;
        }
    }

    /**
     * Like {@link #generatePdf} but reports the failure, so callers can record why it failed.
     *
     * @return path of the generated PDF (inside {@link #outputDir()})
     * @throws IOException if pdflatex fails, times out or produces no PDF
     */
    public Path compile(String tailoredTex) throws IOException {
        boolean complete = tailoredTex != null && tailoredTex.contains("\\documentclass")
                && tailoredTex.contains("\\end{document}");
        if (!complete) {
            log.warn("PdfGenerator: stored resume is not a complete LaTeX document; using the master resume");
        }
        String tex = complete ? tailoredTex : resumeService.getMasterResume();

        Path workDir = null;
        try {
            workDir = Files.createTempDirectory("resume-");
            Path texFile = workDir.resolve("resume.tex");
            Files.writeString(texFile, tex, StandardCharsets.UTF_8);

            runPdflatex(workDir, texFile);

            Path built = workDir.resolve("resume.pdf");
            if (!Files.isRegularFile(built) || Files.size(built) == 0) {
                throw new IOException("pdflatex produced no PDF");
            }
            Path target = outputDir.resolve(UUID.randomUUID() + ".pdf");
            Files.copy(built, target, StandardCopyOption.REPLACE_EXISTING);
            log.info("PdfGenerator: generated {}", target);
            return target;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while running pdflatex", e);
        } finally {
            deleteQuietly(workDir);
        }
    }

    /** Directory generated PDFs are written to (absolute). */
    public Path outputDir() {
        return outputDir;
    }

    private void runPdflatex(Path workDir, Path texFile) throws IOException, InterruptedException {
        Path logFile = workDir.resolve("pdflatex.out");
        List<String> command = List.of(resolvePdflatex(),
                "-interaction=nonstopmode", "-halt-on-error", "-no-shell-escape",
                "-output-directory=" + workDir, texFile.toString());

        Process process = new ProcessBuilder(command)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile())   // file, not a pipe: cannot block on a full buffer
                .start();

        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("pdflatex timed out after " + timeoutSeconds + "s");
        }
        if (process.exitValue() != 0) {
            String output = Files.exists(logFile) ? Files.readString(logFile, StandardCharsets.UTF_8) : "";
            String tail = output.length() > 2000 ? output.substring(output.length() - 2000) : output;
            throw new IOException("pdflatex exited with " + process.exitValue() + ":\n" + tail);
        }
    }

    private String resolvePdflatex() {
        return Files.isExecutable(Paths.get(configuredPdflatex)) ? configuredPdflatex : "pdflatex";
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) return;
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // temp files; the OS cleans up eventually
        }
    }
}
