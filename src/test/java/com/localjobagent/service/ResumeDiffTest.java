package com.localjobagent.service;

import com.localjobagent.service.ResumeDiff.Kind;
import com.localjobagent.service.ResumeDiff.Line;
import com.localjobagent.service.ResumeDiff.Segment;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ResumeDiffTest {

    @Test
    void identicalTextHasNoChanges() {
        var r = ResumeDiff.compare("## Summary\nJava engineer\n\n- Built APIs", "## Summary\nJava engineer\n- Built APIs", 2);
        assertFalse(r.hasChanges(), "blank lines are ignored");
        assertTrue(r.lines().isEmpty());
    }

    @Test
    void rewrittenBulletIsPairedAndOnlyChangedWordsAreMarked() {
        var r = ResumeDiff.compare(
                "## Experience\n- Built REST APIs with Spring Boot\n- Ran on-call",
                "## Experience\n- Built event-driven APIs with Spring Boot and Kafka\n- Ran on-call", 5);

        assertEquals(1, r.removed());
        assertEquals(1, r.added());
        List<Kind> kinds = r.lines().stream().map(Line::kind).toList();
        assertEquals(List.of(Kind.SAME, Kind.REMOVED, Kind.ADDED, Kind.SAME), kinds);

        Line removed = r.lines().get(1);
        Line added = r.lines().get(2);
        assertEquals("- Built REST APIs with Spring Boot", removed.text());
        assertEquals("- Built event-driven APIs with Spring Boot and Kafka", added.text());
        assertEquals(List.of("REST"), changed(removed));
        assertEquals(List.of("event-driven", "and Kafka"), changed(added), "adjacent changed words form one run");
    }

    @Test
    void unpairedLinesAreWholeAdditionsOrRemovals() {
        var r = ResumeDiff.compare("a\nb", "a\nb\nc\nd", 5);
        assertEquals(2, r.added());
        assertEquals(0, r.removed());
        assertEquals(List.of(Kind.SAME, Kind.SAME, Kind.ADDED, Kind.ADDED), r.lines().stream().map(Line::kind).toList());
    }

    @Test
    void longUnchangedRunsAreCollapsedButSingleLinesAreShown() {
        String master = IntStream.range(0, 20).mapToObj(i -> "line " + i).collect(Collectors.joining("\n"));
        String tailored = master.replace("line 10", "line ten");
        var r = ResumeDiff.compare(master, tailored, 1);

        List<Line> lines = r.lines();
        assertEquals(Kind.SKIPPED, lines.get(0).kind());
        assertEquals(9, lines.get(0).skipped());               // line 0..8
        assertEquals("line 9", lines.get(1).text());
        assertEquals(Kind.REMOVED, lines.get(2).kind());
        assertEquals(Kind.ADDED, lines.get(3).kind());
        assertEquals("line 11", lines.get(4).text());
        assertEquals(8, lines.get(5).skipped());               // line 12..19

        // a gap of exactly one unchanged line between two changes is shown, not collapsed
        String two = master.replace("line 10", "x").replace("line 14", "y");
        assertTrue(ResumeDiff.compare(master, two, 1).lines().stream()
                .noneMatch(l -> l.kind() == Kind.SKIPPED && l.skipped() == 1));
    }

    @Test
    void worksOnRealResumePlainText() throws Exception {
        String master = new String(getClass().getResourceAsStream("/master-resume.tex").readAllBytes());
        String plain = ResumeService.toPlainText(master);
        String firstBullet = plain.lines().filter(l -> l.startsWith("- ")).findFirst().orElseThrow();
        var r = ResumeDiff.compare(plain, plain.replace(firstBullet, firstBullet + " using Kafka"), 1);
        assertEquals(1, r.added());
        assertEquals(1, r.removed());
        assertEquals(List.of("using Kafka"), changed(r.lines().stream().filter(l -> l.kind() == Kind.ADDED).findFirst().orElseThrow()));
    }

    private static List<String> changed(Line line) {
        return line.segments().stream().filter(Segment::changed).map(Segment::text).toList();
    }
}
