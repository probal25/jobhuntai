package com.localjobagent.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parsed view of master-resume.tex. Knows where the summary and the experience bullets live,
 * and renders a tailored .tex by replacing only those regions. Everything else is copied verbatim.
 */
public class MasterResumeDocument {

    private static final int MAX_SUMMARY_CHARS = 600;
    private static final int MAX_BULLET_CHARS = 260;

    private static final Pattern SUMMARY = Pattern.compile(
            "(\\\\resumesection\\{Summary\\}\\s*\\\\begin\\{itemize\\}\\[[^\\]]*\\]\\s*\\\\item\\s*\\\\small\\s*)(.*?)(\\s*\\\\end\\{itemize\\})",
            Pattern.DOTALL);

    private static final Pattern ENTRY = Pattern.compile(
            "\\\\resumeSubheading\\s*\\{([^}]*)\\}\\s*\\{([^}]*)\\}\\s*\\{([^}]*)\\}\\s*\\{([^}]*)\\}\\s*\\\\resumeItemListStart[ \\t]*\\n(.*?)\\\\resumeItemListEnd",
            Pattern.DOTALL);

    private static final Pattern BULLET = Pattern.compile(
            "(?m)^[ \\t]*\\\\resumeItem[ \\t]*\\{(.*)\\}[ \\t]*$");

    /** One experience entry. {@code rawBullets} are the original LaTeX bullet bodies. */
    public record Entry(int index, String company, String title, String dates, List<String> rawBullets,
                        int bulletsStart, int bulletsEnd) {}

    public record Rendered(String tex, boolean summaryChanged, int entriesChanged, List<String> notes) {}

    private final String tex;
    private final int summaryStart;
    private final int summaryEnd;
    private final List<Entry> entries = new ArrayList<>();

    public MasterResumeDocument(String tex) {
        this.tex = tex;
        Matcher s = SUMMARY.matcher(tex);
        if (s.find()) {
            summaryStart = s.start(2);
            summaryEnd = s.end(2);
        } else {
            summaryStart = summaryEnd = -1;
        }
        Matcher e = ENTRY.matcher(tex);
        while (e.find()) {
            String body = e.group(5);
            int bodyOffset = e.start(5);
            List<String> bullets = new ArrayList<>();
            int first = -1, last = -1;
            Matcher b = BULLET.matcher(body);
            while (b.find()) {
                if (first < 0) first = b.start();
                last = b.end();
                bullets.add(b.group(1).trim());
            }
            if (bullets.isEmpty()) continue;
            entries.add(new Entry(entries.size(), e.group(1).trim(), e.group(3).trim(), e.group(4).trim(),
                    bullets, bodyOffset + first, bodyOffset + last));
        }
    }

    public List<Entry> entries() { return entries; }

    public boolean hasSummary() { return summaryStart >= 0; }

    public String rawSummary() { return hasSummary() ? tex.substring(summaryStart, summaryEnd).trim() : ""; }

    /** Applies the LLM's proposal, falling back to the original text wherever it fails validation. */
    public Rendered render(TailoredResume proposal, ResumeFactGuard guard) {
        List<String> notes = new ArrayList<>();
        List<int[]> spans = new ArrayList<>();       // {start, end, index into texts}
        List<String> texts = new ArrayList<>();
        boolean summaryChanged = false;
        int entriesChanged = 0;

        if (proposal != null && hasSummary() && proposal.summary() != null && !proposal.summary().isBlank()) {
            String s = proposal.summary().trim();
            List<String> v = guard.violations(s);
            if (!v.isEmpty()) {
                notes.add("summary rejected: " + v);
            } else if (s.length() > MAX_SUMMARY_CHARS) {
                notes.add("summary rejected: too long");
            } else {
                spans.add(new int[]{summaryStart, summaryEnd, texts.size()});
                texts.add(LatexText.escape(s));
                summaryChanged = true;
            }
        }

        if (proposal != null && proposal.experience() != null) {
            Set<Integer> seenEntries = new HashSet<>();
            for (TailoredResume.Entry edit : proposal.experience()) {
                if (edit == null || edit.bullets() == null || edit.entryIndex() < 0
                        || edit.entryIndex() >= entries.size() || !seenEntries.add(edit.entryIndex())) {
                    continue;
                }
                Entry orig = entries.get(edit.entryIndex());
                List<String> lines = new ArrayList<>();
                Set<Integer> used = new HashSet<>();
                int reworded = 0;
                for (TailoredResume.Bullet b : edit.bullets()) {
                    if (b == null || b.sourceIndex() < 0 || b.sourceIndex() >= orig.rawBullets().size()
                            || !used.add(b.sourceIndex()) || lines.size() >= orig.rawBullets().size()) {
                        continue;
                    }
                    String text = b.text() == null ? "" : b.text().trim();
                    List<String> v = text.isEmpty() ? List.of("empty") : guard.violations(text);
                    if (!v.isEmpty() || text.length() > MAX_BULLET_CHARS) {
                        notes.add("entry " + orig.index() + " bullet " + b.sourceIndex() + " kept original: "
                                + (v.isEmpty() ? "too long" : v));
                        lines.add(orig.rawBullets().get(b.sourceIndex()));
                    } else {
                        lines.add(LatexText.escape(text));
                        reworded++;
                    }
                }
                // Keep the entry unchanged if the model dropped too much.
                int minimum = Math.min(3, orig.rawBullets().size());
                if (lines.size() < minimum) {
                    notes.add("entry " + orig.index() + " ignored: only " + lines.size() + " bullets returned");
                    continue;
                }
                StringBuilder block = new StringBuilder();
                for (int i = 0; i < lines.size(); i++) {
                    if (i > 0) block.append("\n      ");
                    block.append("\\resumeItem{").append(lines.get(i)).append('}');
                }
                // Replace from the first bullet's indentation-free start: spans cover "\resumeItem{..}" lines.
                spans.add(new int[]{bulletsRegionStart(orig), orig.bulletsEnd(), texts.size()});
                texts.add(block.toString());
                entriesChanged++;
            }
        }

        // Apply from the end so earlier offsets stay valid.
        spans.sort(Comparator.comparingInt((int[] a) -> a[0]).reversed());
        StringBuilder out = new StringBuilder(tex);
        for (int[] span : spans) {
            out.replace(span[0], span[1], texts.get(span[2]));
        }
        return new Rendered(out.toString(), summaryChanged, entriesChanged, notes);
    }

    /** First non-space character of the first bullet line (keeps the original indentation). */
    private int bulletsRegionStart(Entry e) {
        int i = e.bulletsStart();
        while (i < e.bulletsEnd() && (tex.charAt(i) == ' ' || tex.charAt(i) == '\t')) i++;
        return i;
    }
}
