package com.localjobagent.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rejects tailored text that introduces facts absent from the master resume:
 * technology-looking words (inner capitals, digits, acronyms, mid-sentence proper nouns)
 * and numbers that do not occur in the original.
 */
public class ResumeFactGuard {

    private static final Pattern WORD = Pattern.compile("[A-Za-z][A-Za-z0-9+#]*");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");

    /** Generic acronyms that are not technology claims. */
    private static final Set<String> GENERIC = Set.of(
            "api", "apis", "rest", "restful", "http", "https", "json", "sql", "ci", "cd", "qa", "ui", "ux",
            "sla", "slas", "it", "kpi", "kpis", "saas", "b2b", "sdk", "sdks", "crud");

    private final Set<String> vocabulary = new HashSet<>();
    private final Set<String> numbers = new HashSet<>();

    /** @param masterPlainText plain-text version of the master resume */
    public ResumeFactGuard(String masterPlainText) {
        Matcher w = WORD.matcher(masterPlainText);
        while (w.find()) vocabulary.add(normalize(w.group()));
        Matcher n = NUMBER.matcher(masterPlainText);
        while (n.find()) numbers.add(n.group());
    }

    /** @return human-readable violations; empty when the text is acceptable */
    public List<String> violations(String text) {
        List<String> found = new ArrayList<>();
        if (text == null) return found;

        Matcher w = WORD.matcher(text);
        boolean first = true;
        while (w.find()) {
            String word = w.group();
            boolean technical = looksTechnical(word, first);
            first = false;
            if (!technical) continue;
            String key = normalize(word);
            if (!vocabulary.contains(key) && !GENERIC.contains(key)) {
                found.add("unknown term '" + word + "'");
            }
        }
        Matcher n = NUMBER.matcher(text);
        while (n.find()) {
            if (!numbers.contains(n.group())) found.add("unknown number '" + n.group() + "'");
        }
        return found;
    }

    private static boolean looksTechnical(String word, boolean firstWord) {
        boolean innerUpper = false, digit = false;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (i > 0 && Character.isUpperCase(c)) innerUpper = true;
            if (Character.isDigit(c)) digit = true;
        }
        boolean capitalized = Character.isUpperCase(word.charAt(0));
        return innerUpper || digit || (capitalized && !firstWord);
    }

    /** Lowercase and fold a trailing plural 's' so "Microservice" matches "Microservices". */
    private static String normalize(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        return w.length() > 3 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w;
    }
}
