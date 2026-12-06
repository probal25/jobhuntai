package com.localjobagent.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ResumeTailoringTest {

    private static final String TEX = read();
    private final MasterResumeDocument doc = new MasterResumeDocument(TEX);
    private final ResumeFactGuard guard = new ResumeFactGuard(ResumeService.toPlainText(TEX));

    private static String read() {
        try { return Files.readString(Path.of("src/main/resources/master-resume.tex")); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    @Test
    void parsesSummaryAndEntries() {
        assertTrue(doc.hasSummary());
        assertTrue(doc.entries().size() >= 4, "entries=" + doc.entries().size());
        var first = doc.entries().get(0);
        assertEquals("PalmPay", first.company());
        assertEquals(5, first.rawBullets().size());
    }

    @Test
    void identityProposalLeavesDocumentValid() {
        var rendered = doc.render(new TailoredResume(null, List.of()), guard);
        assertEquals(TEX, rendered.tex());
    }

    @Test
    void validRewordingIsAppliedAndEscaped() {
        var proposal = new TailoredResume(
                "Senior Backend Engineer with 6+ years building fintech payment systems using Java, Spring Boot and Kafka.",
                List.of(new TailoredResume.Entry(0, List.of(
                        new TailoredResume.Bullet(4, "Built scalable event-driven systems with RocketMQ & Kafka for reliable processing"),
                        new TailoredResume.Bullet(0, "Built backend services for financial transactions for Bangladesh, Pakistan, and Nigeria projects."),
                        new TailoredResume.Bullet(2, "Resolved critical issues in legacy financial systems, improving reliability of production services."),
                        new TailoredResume.Bullet(1, "Delivered SMS notification integrations for Bangladesh and Nigeria markets.")))));
        var r = doc.render(proposal, guard);
        System.out.println(r.notes());
        assertTrue(r.summaryChanged());
        assertEquals(1, r.entriesChanged());
        assertTrue(r.notes().isEmpty(), r.notes().toString());
        assertTrue(r.tex().contains("RocketMQ \\& Kafka"));
    }

    @Test
    void inventedTechnologyAndNumbersAreRejected() {
        assertFalse(guard.violations("Deployed services on Pulumi").isEmpty());
        assertFalse(guard.violations("Introduced GraphQL gateway").isEmpty());
        assertFalse(guard.violations("Cut latency by 73%").isEmpty());
        assertTrue(guard.violations("Built payment services using Java, Spring Boot and Kafka.").isEmpty());

        var proposal = new TailoredResume("Senior engineer skilled in GraphQL and Rust.",
                List.of(new TailoredResume.Entry(0, List.of(
                        new TailoredResume.Bullet(0, "Built GraphQL services for financial transactions."),
                        new TailoredResume.Bullet(1, "Delivered SMS notification integrations for Bangladesh and Nigeria markets."),
                        new TailoredResume.Bullet(2, "Resolved critical issues in legacy financial systems."),
                        new TailoredResume.Bullet(3, "Worked with engineering teams across China and Nigeria.")))));
        var r = doc.render(proposal, guard);
        assertFalse(r.summaryChanged());
        assertFalse(r.tex().contains("GraphQL"));
        assertTrue(r.tex().contains("Built and enhanced backend services"), "falls back to the original bullet");
    }

    @Test
    void badIndicesAndTooFewBulletsAreIgnored() {
        var proposal = new TailoredResume(null, List.of(
                new TailoredResume.Entry(99, List.of(new TailoredResume.Bullet(0, "x"))),
                new TailoredResume.Entry(0, List.of(new TailoredResume.Bullet(0, "Only one bullet kept here.")))));
        assertEquals(TEX, doc.render(proposal, guard).tex());
    }

    @Test
    void latexEscape() {
        assertEquals("R\\&D 50\\% \\$5 a\\_b \\#1", LatexText.escape("R&D 50% $5 a_b #1"));
    }

    @Test
    void renderedDocumentCompilesWithPdflatex() throws Exception {
        Path pdflatex = Path.of("/Library/TeX/texbin/pdflatex");
        Assumptions.assumeTrue(Files.isExecutable(pdflatex), "pdflatex not installed");
        var proposal = new TailoredResume(
                "Senior Backend Engineer with 6+ years in fintech: payments, wallets & banking integrations with Java, Spring Boot, Kafka.",
                List.of(new TailoredResume.Entry(0, List.of(
                        new TailoredResume.Bullet(4, "Built scalable event-driven systems with RocketMQ & Kafka."),
                        new TailoredResume.Bullet(0, "Built backend services for financial transactions for Bangladesh, Pakistan, and Nigeria projects."),
                        new TailoredResume.Bullet(2, "Resolved critical issues in legacy financial systems."),
                        new TailoredResume.Bullet(1, "Delivered SMS notification integrations for Bangladesh and Nigeria markets.")))));
        String tex = doc.render(proposal, guard).tex();
        var svc = new PdfGeneratorService(new ResumeService(null) {
            @Override public String getMasterResume() { return TEX; }
        }, "target/test-pdfs", pdflatex.toString(), 60);
        Path pdf = svc.generatePdf(tex);
        assertNotNull(pdf);
        assertTrue(Files.size(pdf) > 1000);
    }
}
