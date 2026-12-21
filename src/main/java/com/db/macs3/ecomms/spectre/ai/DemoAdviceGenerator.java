package com.db.macs3.ecomms.spectre.ai;

import com.db.macs3.ecomms.spectre.ai.LexiconAdvisorService.GeminiAdvice;
import com.db.macs3.ecomms.spectre.ai.LexiconAdvisorService.GeminiSuggestion;
import com.db.macs3.ecomms.spectre.model.AiModels.TermOutcome;
import com.db.macs3.ecomms.spectre.model.TermType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds SAMPLE advice locally, in the same shape Gemini returns, for demo mode
 * ({@code lexicon.ai.demo-mode}) when no Gemini call can be made.
 *
 * <p>Not AI: a few deterministic rewrite rules applied to the analyst's own terms
 * (upper-case operator keywords, {@code NEAR {3}} → {@code NEAR{3}}, a bare word →
 * its stem plus {@code *}, a two-word {@code AND} → {@code NEAR{10}}, a word-only regex
 * → stem plus optional suffixes, positive lookahead/behind removed; never {@code \b}, which
 * Hyperscan rejects in the scanner's UCP mode), topped up with fixed example terms
 * so the panel always shows 2-3 cards. The summary states real counts from the scan.
 * Suggestions still go through the advisor's real compile check.
 */
final class DemoAdviceGenerator {

    private static final Pattern LOWER_PROXIMITY = Pattern.compile("(?<=\\s)(near|followedby)\\s*\\{(\\d+)}(?=\\s)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPACED_PROXIMITY = Pattern.compile("\\b(NEAR|FOLLOWEDBY)\\s+\\{(\\d+)}");
    private static final Pattern LOWER_BOOLEAN = Pattern.compile("(?<=\\s)(or|and|not)(?=\\s)");
    private static final Pattern BARE_WORD = Pattern.compile("[A-Za-z]{5,}");
    private static final Pattern TWO_WORD_AND = Pattern.compile("([A-Za-z*]+) AND ([A-Za-z*]+)");
    private static final Pattern POSITIVE_LOOKAROUND = Pattern.compile("\\(\\?<?=");

    private DemoAdviceGenerator() {
    }

    static GeminiAdvice generate(TermType termType, List<TermOutcome> terms, int maxSuggestions) {
        List<GeminiSuggestion> suggestions = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (TermOutcome t : terms) {
            if (suggestions.size() >= maxSuggestions) {
                break;
            }
            String original = t.termDescription().strip();
            Rewrite r = termType == TermType.REGEX ? rewriteRegex(original) : rewriteNaturalLanguage(original);
            if (r != null && !r.term().equals(original) && seen.add(r.term())) {
                suggestions.add(new GeminiSuggestion(original, r.term(), r.rationale()));
            }
        }
        // Top up with fixed examples so the panel always shows at least two cards.
        for (GeminiSuggestion example : examples(termType)) {
            if (suggestions.size() >= Math.min(2, maxSuggestions)) {
                break;
            }
            if (seen.add(example.suggestedTerm())) {
                suggestions.add(example);
            }
        }
        return new GeminiAdvice(summary(termType, terms), suggestions, tips(termType));
    }

    // ── Rewrite rules ─────────────────────────────────────────────────────────

    private record Rewrite(String term, String rationale) {
    }

    static Rewrite rewriteNaturalLanguage(String term) {
        String fixed = replaceAll(LOWER_PROXIMITY, term, m -> m.group(1).toUpperCase(Locale.ROOT) + "{" + m.group(2) + "}");
        fixed = replaceAll(SPACED_PROXIMITY, fixed, m -> m.group(1) + "{" + m.group(2) + "}");
        fixed = replaceAll(LOWER_BOOLEAN, fixed, m -> m.group(1).toUpperCase(Locale.ROOT));
        if (!fixed.equals(term)) {
            return new Rewrite(fixed, "Operators are only recognised in UPPER CASE, with the distance written "
                    + "directly after the keyword (NEAR{3}); otherwise they are matched as ordinary words.");
        }
        if (BARE_WORD.matcher(term).matches()) {
            return new Rewrite(stem(term) + "*", "A bare word only matches that exact whole word. A stem with * "
                    + "also catches its inflections (e.g. -ed, -ing, -ion).");
        }
        Matcher and = TWO_WORD_AND.matcher(term);
        if (and.matches()) {
            return new Rewrite(and.group(1) + " NEAR{10} " + and.group(2), "AND matches the two words anywhere in "
                    + "a long message; NEAR{10} keeps them in the same context and cuts false positives.");
        }
        return null;
    }

    static Rewrite rewriteRegex(String pattern) {
        if (pattern.matches("[A-Za-z]{4,}")) {
            String stem = stem(pattern);
            return new Rewrite(stem + "(?:s|ed|ing|es|e)?", "One pattern with an optional suffix also catches the "
                    + "common inflections of the word.");
        }
        if (POSITIVE_LOOKAROUND.matcher(pattern).find()) {
            String removed = removeLookarounds(pattern);
            if (removed != null && !removed.isBlank()) {
                return new Rewrite(removed, "Hyperscan does not support lookahead or lookbehind, so the pattern "
                        + "fails to compile. The assertion is removed here; check the result still says what you meant.");
            }
        }
        String trimmed = pattern.replace("(?i)", "").replaceAll("^\\.\\*", "").replaceAll("\\.\\*$", "");
        if (!trimmed.equals(pattern) && !trimmed.isBlank()) {
            return new Rewrite(trimmed, "Matching is already case-insensitive, and a leading or trailing .* adds "
                    + "nothing to a match but makes the pattern more expensive.");
        }
        return null;
    }

    /** Removes every positive lookahead/lookbehind group, {@code (?=…)} / {@code (?<=…)}; null if unbalanced. */
    static String removeLookarounds(String pattern) {
        StringBuilder out = new StringBuilder(pattern);
        Matcher m = POSITIVE_LOOKAROUND.matcher(out);
        while (m.find()) {
            int start = m.start();
            int depth = 0;
            int end = -1;
            for (int i = start; i < out.length(); i++) {
                char c = out.charAt(i);
                if (c == '\\') {
                    i++;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')' && --depth == 0) {
                    end = i;
                    break;
                }
            }
            if (end < 0) {
                return null;
            }
            out.delete(start, end + 1);
            m = POSITIVE_LOOKAROUND.matcher(out);
        }
        return out.toString().strip();
    }

    private static String stem(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        for (String suffix : List.of("ing", "ed", "es", "s", "e")) {
            if (w.endsWith(suffix) && w.length() - suffix.length() >= 4) {
                return w.substring(0, w.length() - suffix.length());
            }
        }
        return w;
    }

    private interface Replacer {
        String apply(Matcher m);
    }

    private static String replaceAll(Pattern p, String input, Replacer replacer) {
        Matcher m = p.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(replacer.apply(m)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    // ── Fixed content ─────────────────────────────────────────────────────────

    private static List<GeminiSuggestion> examples(TermType termType) {
        return termType == TermType.REGEX
                ? List.of(
                        new GeminiSuggestion("", "front[ -]?run(?:ning|ner)?",
                                "Example: one pattern covering spelling variants (front run, front-run, frontrunning)."),
                        new GeminiSuggestion("", "(?:pump|dump)(?:ing|ed)? (?:the )?(?:stock|price)",
                                "Example: alternation plus an optional suffix instead of several near-identical patterns."))
                : List.of(
                        new GeminiSuggestion("", "(manipulat* OR spoof*) NEAR{5} (price OR spread)",
                                "Example: synonyms grouped on each side of one proximity operator."),
                        new GeminiSuggestion("", "(insider) AND NOT (training)",
                                "Example: an exclusion that drops a known benign context."));
    }

    private static List<String> tips(TermType termType) {
        return termType == TermType.REGEX
                ? List.of("Hyperscan has no backreferences, lookaround or atomic groups; rewrite them as plain groups.",
                          "\\b is rejected here (patterns compile in Unicode/UCP mode); prefer literal words over .* or \\S+.",
                          "Matching is already case-insensitive; (?i) and [Aa] classes are unnecessary.")
                : List.of("Write operators in UPPER CASE: OR, AND, AND NOT, NEAR{n}, FOLLOWEDBY{n}.",
                          "Use one kind of operator per bracket level, e.g. ((a) OR (b)) NEAR{3} (c).",
                          "Use word* to catch inflections; a bare word only matches the exact whole word.");
    }

    private static String summary(TermType termType, List<TermOutcome> terms) {
        long failed = terms.stream().filter(TermOutcome::failed).count();
        long noHit = terms.stream().filter(t -> !t.failed() && !t.matched() && !t.excludedByAndNot()
                && !t.disclaimerOnly()).count();
        long matched = terms.stream().filter(t -> !t.failed() && t.matched()).count();
        String counts = "Reviewed " + terms.size() + " " + termType.jsonValue() + " term(s): " + failed
                + " failed to compile, " + noHit + " did not match, " + matched + " matched.";
        String focus = failed > 0 ? " Fix the failing terms first; the suggestions below start with them."
                : noHit > 0 ? " Terms that never matched may be too narrow for the sample messages."
                : " The terms compile and match; consider tightening them with proximity to cut false positives.";
        return counts + focus;
    }
}
