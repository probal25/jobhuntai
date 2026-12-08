package com.localjobagent.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Line diff between the master resume and a tailored one (both as plain text, see
 * {@link ResumeService#toPlainText}), with word-level highlights inside changed lines.
 *
 * <p>Tailoring rewrites the summary and individual bullets, so a changed bullet shows up as one removed
 * line followed by its replacement. Removed and added lines of a change are paired in order, and only the
 * words that differ inside a pair are marked. Unchanged runs far from any change are collapsed.
 */
public final class ResumeDiff {

    public enum Kind { SAME, REMOVED, ADDED, SKIPPED }

    /** A piece of a line; {@code changed} marks words that differ from the paired line. */
    public record Segment(String text, boolean changed) {}

    /** One displayed row. For SKIPPED rows, {@code skipped} is the number of hidden unchanged lines. */
    public record Line(Kind kind, List<Segment> segments, int skipped) {
        public String text() {
            StringBuilder sb = new StringBuilder();
            segments.forEach(s -> sb.append(s.text()));
            return sb.toString();
        }
    }

    public record Result(List<Line> lines, int added, int removed) {
        public boolean hasChanges() {
            return added > 0 || removed > 0;
        }
    }

    /** Above this many line pairs the LCS table gets too big; everything is shown as replaced instead. */
    private static final int MAX_CELLS = 4_000_000;
    private static final Pattern TOKEN = Pattern.compile("\\s+|[^\\s]+");

    private ResumeDiff() {}

    /**
     * @param context unchanged lines kept around each change; longer unchanged runs are collapsed
     */
    public static Result compare(String before, String after, int context) {
        List<String> a = lines(before);
        List<String> b = lines(after);

        List<Line> raw = new ArrayList<>();
        int added = 0, removed = 0;
        List<Op> ops = diff(a, b, String::equals);
        for (int i = 0; i < ops.size(); ) {
            if (ops.get(i).kind == Kind.SAME) {
                raw.add(plain(Kind.SAME, ops.get(i).text));
                i++;
                continue;
            }
            // A change hunk: collect its removed and added lines, then pair them in order.
            List<String> gone = new ArrayList<>();
            List<String> come = new ArrayList<>();
            for (; i < ops.size() && ops.get(i).kind != Kind.SAME; i++) {
                (ops.get(i).kind == Kind.REMOVED ? gone : come).add(ops.get(i).text);
            }
            removed += gone.size();
            added += come.size();
            int pairs = Math.min(gone.size(), come.size());
            for (int p = 0; p < pairs; p++) {
                List<Segment>[] words = wordDiff(gone.get(p), come.get(p));
                raw.add(new Line(Kind.REMOVED, words[0], 0));
                raw.add(new Line(Kind.ADDED, words[1], 0));
            }
            for (int p = pairs; p < gone.size(); p++) raw.add(plain(Kind.REMOVED, gone.get(p)));
            for (int p = pairs; p < come.size(); p++) raw.add(plain(Kind.ADDED, come.get(p)));
        }
        return new Result(collapse(raw, context), added, removed);
    }

    // ------------------------------------------------------------------ internals

    private record Op(Kind kind, String text) {}

    private interface Eq<T> { boolean test(T x, T y); }

    /** Blank lines are dropped: they only carry layout and would show up as noise. */
    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) out.add(line.strip());
        }
        return out;
    }

    /** Classic LCS diff; within a change, removals come before additions. */
    private static <T> List<Op> diff(List<T> a, List<T> b, Eq<T> eq) {
        int n = a.size(), m = b.size();
        List<Op> ops = new ArrayList<>();
        if ((long) n * m > MAX_CELLS) {
            a.forEach(x -> ops.add(new Op(Kind.REMOVED, String.valueOf(x))));
            b.forEach(x -> ops.add(new Op(Kind.ADDED, String.valueOf(x))));
            return ops;
        }
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = eq.test(a.get(i), b.get(j)) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        int i = 0, j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && eq.test(a.get(i), b.get(j))) {
                ops.add(new Op(Kind.SAME, String.valueOf(a.get(i))));
                i++;
                j++;
            } else if (j >= m || (i < n && lcs[i + 1][j] >= lcs[i][j + 1])) {
                ops.add(new Op(Kind.REMOVED, String.valueOf(a.get(i++))));
            } else {
                ops.add(new Op(Kind.ADDED, String.valueOf(b.get(j++))));
            }
        }
        // Normalise each change run to "all removals, then all additions".
        List<Op> ordered = new ArrayList<>(ops.size());
        for (int k = 0; k < ops.size(); ) {
            if (ops.get(k).kind == Kind.SAME) {
                ordered.add(ops.get(k++));
                continue;
            }
            int end = k;
            while (end < ops.size() && ops.get(end).kind != Kind.SAME) end++;
            for (int x = k; x < end; x++) if (ops.get(x).kind == Kind.REMOVED) ordered.add(ops.get(x));
            for (int x = k; x < end; x++) if (ops.get(x).kind == Kind.ADDED) ordered.add(ops.get(x));
            k = end;
        }
        return ordered;
    }

    /** Word diff of a removed/added pair: [segments of the old line, segments of the new line]. */
    @SuppressWarnings("unchecked")
    private static List<Segment>[] wordDiff(String before, String after) {
        List<String> a = tokens(before);
        List<String> b = tokens(after);
        List<Segment> left = new ArrayList<>();
        List<Segment> right = new ArrayList<>();
        // Whitespace tokens compare equal to each other so spacing changes are not highlighted.
        for (Op op : diff(a, b, (x, y) -> x.equals(y) || (x.isBlank() && y.isBlank()))) {
            switch (op.kind) {
                case SAME -> { add(left, op.text, false); add(right, op.text, false); }
                case REMOVED -> add(left, op.text, !op.text.isBlank());
                case ADDED -> add(right, op.text, !op.text.isBlank());
                default -> { }
            }
        }
        return new List[] { joinChangedRuns(left), joinChangedRuns(right) };
    }

    private static List<String> tokens(String line) {
        List<String> out = new ArrayList<>();
        Matcher m = TOKEN.matcher(line);
        while (m.find()) out.add(m.group());
        return out;
    }

    /** Appends to the last segment when the flag matches, so the template renders few spans. */
    private static void add(List<Segment> segments, String text, boolean changed) {
        if (!segments.isEmpty()) {
            Segment last = segments.get(segments.size() - 1);
            if (last.changed() == changed) {
                segments.set(segments.size() - 1, new Segment(last.text() + text, changed));
                return;
            }
        }
        segments.add(new Segment(text, changed));
    }

    /** "changed, single space, changed" becomes one changed run, so a rewritten phrase is one highlight. */
    private static List<Segment> joinChangedRuns(List<Segment> segments) {
        List<Segment> out = new ArrayList<>();
        for (Segment s : segments) {
            int n = out.size();
            if (s.changed() && n >= 2 && out.get(n - 2).changed()
                    && !out.get(n - 1).changed() && out.get(n - 1).text().isBlank()) {
                Segment gap = out.remove(n - 1);
                Segment prev = out.remove(n - 2);
                out.add(new Segment(prev.text() + gap.text() + s.text(), true));
            } else {
                out.add(s);
            }
        }
        return out;
    }

    private static Line plain(Kind kind, String text) {
        return new Line(kind, List.of(new Segment(text, false)), 0);
    }

    /** Keeps {@code context} unchanged lines around changes; other unchanged runs become one SKIPPED row. */
    private static List<Line> collapse(List<Line> lines, int context) {
        boolean anyChange = lines.stream().anyMatch(l -> l.kind() != Kind.SAME);
        if (!anyChange) return List.of();
        boolean[] keep = new boolean[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).kind() == Kind.SAME) continue;
            for (int k = Math.max(0, i - context); k <= Math.min(lines.size() - 1, i + context); k++) keep[k] = true;
        }
        List<Line> out = new ArrayList<>();
        int hidden = 0;
        for (int i = 0; i < lines.size(); i++) {
            if (keep[i]) {
                flushHidden(out, lines, i, hidden);
                hidden = 0;
                out.add(lines.get(i));
            } else {
                hidden++;
            }
        }
        flushHidden(out, lines, lines.size(), hidden);
        return out;
    }

    /** A "1 unchanged line" row would take as much room as the line itself, so that one is shown. */
    private static void flushHidden(List<Line> out, List<Line> lines, int end, int hidden) {
        if (hidden == 1) out.add(lines.get(end - 1));
        else if (hidden > 1) out.add(new Line(Kind.SKIPPED, List.of(), hidden));
    }
}
