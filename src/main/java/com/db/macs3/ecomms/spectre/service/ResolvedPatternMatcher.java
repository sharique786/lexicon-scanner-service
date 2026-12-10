package com.db.macs3.ecomms.spectre.service;

import com.db.macs3.ecomms.spectre.model.ResolvedPatternTree;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * Evaluates a {@link ResolvedPatternTree} against real message text using
 * plain {@code java.util.regex} — the only way to genuinely verify a NEAR/
 * FOLLOWEDBY/AND-NOT condition for a decomposed term, since the Compile
 * Service's {@code regexPattern}/{@code exclusionRegex} leaves are pure,
 * gap-free, boolean-AND-only fragments with no order/distance information
 * of their own (see {@link ResolvedPatternTree} class Javadoc).
 *
 * <h2>Ported from {@code lexicon-scan-engine}'s {@code ResolvedPatternAreaEvaluator}</h2>
 * <p>Same word-span/backtracking algorithm (leaves are matched via
 * {@code Matcher.find()} against the real text, occurrences mapped to word
 * indices — {@code \S+} runs, but one word per CJK character, see {@link #wordStarts} — NEAR allows either
 * direction while FOLLOWEDBY requires order, gap = whole words strictly between the two occurrences, see
 * {@link #canExtend}), adapted from "per scanned area" (the
 * Scan Engine may have a subject/body/attachment split) to this project's
 * single-message-at-a-time model — every call here evaluates ONE message's
 * stripped text, never merged across messages. Enumerates EVERY satisfying
 * leaf-occurrence combination (not just the first), so a proximity term
 * reports the same "every genuine occurrence, individually highlighted"
 * behavior this project's other match highlighting already provides.
 *
 * <h2>Why this replaced Hyperscan for Natural Language terms entirely</h2>
 * <p>Natural Language terms previously scanned via native Hyperscan
 * {@code HS_FLAG_COMBINATION} — confirmed unreliable for AND NOT by
 * Hyperscan's own documented eager, progressive combination evaluation
 * (see {@link com.db.macs3.ecomms.spectre.model.Models.CompiledTerm} class
 * Javadoc) — and never had real proximity-distance verification for
 * decomposed NEAR/FOLLOWEDBY terms at all (decomposed leaves were combined
 * with pure boolean AND, discarding the configured distance). Evaluating
 * every PASS Natural Language term through this class instead fixes both at
 * once: no native {@code COMBINATION} is built anywhere any more, and every
 * NEAR/FOLLOWEDBY distance/order constraint the analyst configured is
 * actually checked. See {@link LexiconScanOrchestrator} class Javadoc.
 */
@Service
public class ResolvedPatternMatcher {

    private static final Logger log = LoggerFactory.getLogger(ResolvedPatternMatcher.class);

    /** Output cap: at most this many distinct occurrence spans reported per (term, message). */
    private static final int MAX_HITS = 200;

    /**
     * Internal safety bound on backtracking work — deliberately much larger
     * than {@link #MAX_HITS}, so a pathological leaf-occurrence count
     * degrades by truncation, logged once, rather than by hanging.
     */
    private static final int MAX_BACKTRACK_VISITS = 200_000;

    /**
     * One matched occurrence in the message's own coordinate space (whatever
     * text {@link #findChainMatches} was called against — this project
     * always calls it with the HTML-stripped text, mapping the result back
     * to original-text coordinates afterward — see
     * {@link LexiconScanOrchestrator}).
     *
     * @param startChar   start of the matched span, inclusive
     * @param endChar     end of the matched span, exclusive
     * @param matchedText the substring of the input text this span covers
     */
    public record TextSpan(int startChar, int endChar, String matchedText) {}

    /**
     * Evaluates a {@link ResolvedPatternTree.Chain} (a plain, possibly
     * length-1, NEAR/FOLLOWEDBY sequence — never an {@code AndNot}; callers
     * evaluate an AND NOT tree's required/excluded sides independently via
     * this same method so they can preserve the "excluded vs. never
     * matched" distinction — see {@link LexiconScanOrchestrator}) against
     * one message's text.
     *
     * @param chain the chain to evaluate
     * @param text  the message text to search — this project always passes
     *              the HTML-stripped text, consistent with disclaimer
     *              detection and every other match-finding path
     * @return every satisfying occurrence found, capped at {@link #MAX_HITS} and
     *         deduplicated by resulting span — empty if the chain's leaves don't
     *         all appear, or don't satisfy the proximity constraints, anywhere in this text
     */
    public List<TextSpan> findChainMatches(ResolvedPatternTree.Chain chain, String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        int[] words = wordStarts(text);
        List<List<LeafOccurrence>> occurrencesPerLeaf = new ArrayList<>(chain.leaves().size());
        for (Pattern leaf : chain.leaves()) {
            List<LeafOccurrence> occurrences = findOccurrences(leaf, text, words);
            if (occurrences.isEmpty()) {
                return List.of(); // this leaf never appears at all — the whole chain cannot match here
            }
            occurrencesPerLeaf.add(occurrences);
        }

        Set<TextSpan> collected = new LinkedHashSet<>();
        int[] visits = {0};
        backtrack(occurrencesPerLeaf, chain.operators(), chain.distances(), 0, null,
                new LeafOccurrence[occurrencesPerLeaf.size()], text, collected, visits);
        if (visits[0] > MAX_BACKTRACK_VISITS) {
            log.debug("resolved-pattern chain evaluation truncated after {} backtracking visits — "
                    + "reporting {} occurrence(s) found so far", visits[0], collected.size());
        }
        return new ArrayList<>(collected);
    }

    private void backtrack(List<List<LeafOccurrence>> occurrencesPerLeaf, List<String> operators,
                            List<Integer> distances, int leafIndex, LeafOccurrence previous,
                            LeafOccurrence[] chosen, String text, Set<TextSpan> collected, int[] visits) {
        if (collected.size() >= MAX_HITS || visits[0]++ > MAX_BACKTRACK_VISITS) {
            return;
        }
        if (leafIndex == occurrencesPerLeaf.size()) {
            int start = chosen[0].startChar();
            int end = chosen[0].endChar();
            for (LeafOccurrence o : chosen) {
                start = Math.min(start, o.startChar());
                end = Math.max(end, o.endChar());
            }
            collected.add(new TextSpan(start, end, text.substring(start, end)));
            return;
        }
        for (LeafOccurrence candidate : occurrencesPerLeaf.get(leafIndex)) {
            chosen[leafIndex] = candidate;
            if (leafIndex == 0) {
                backtrack(occurrencesPerLeaf, operators, distances, leafIndex + 1, candidate, chosen,
                        text, collected, visits);
                continue;
            }
            String operator = operators.get(leafIndex - 1);
            int maxGap = distances.get(leafIndex - 1);
            if (canExtend(operator, maxGap, previous, candidate)) {
                backtrack(occurrencesPerLeaf, operators, distances, leafIndex + 1, candidate, chosen,
                        text, collected, visits);
            }
        }
    }

    /**
     * True iff {@code candidate} legally continues the chain after {@code previous}: NEAR in either direction,
     * FOLLOWEDBY only forward, with at most {@code maxGap} whole words strictly between them.
     *
     * <p>The gap runs from the END word of whichever occurrence comes first to the START word of the one that
     * comes second (ported from the Scan Engine's {@code ResolvedPatternAreaEvaluator.canExtend}). Measuring
     * END-to-END instead counted a multi-word leaf's own words as gap — {@code "mouth shut"}, and, now that each
     * CJK character is a word, every multi-character CJK leaf such as {@code 操纵}. Overlapping occurrences
     * are rejected.
     */
    static boolean canExtend(String operator, int maxGap, LeafOccurrence previous, LeafOccurrence candidate) {
        boolean previousFirst = previous.endWordIndex() < candidate.startWordIndex();
        boolean candidateFirst = candidate.endWordIndex() < previous.startWordIndex();
        if (!previousFirst && !candidateFirst) {
            return false; // overlapping occurrences — not a valid two-leaf gap
        }
        int gap = previousFirst
                ? candidate.startWordIndex() - previous.endWordIndex() - 1
                : previous.startWordIndex() - candidate.endWordIndex() - 1;
        boolean directionOk = "NEAR".equals(operator) || previousFirst;
        return directionOk && gap >= 0 && gap <= maxGap;
    }

    /**
     * Every occurrence of {@code leaf} in {@code text}, carrying its full character span and the word indices its
     * START and END fall in — see {@link #canExtend} for why both are needed.
     */
    private List<LeafOccurrence> findOccurrences(Pattern leaf, String text, int[] wordStarts) {
        List<LeafOccurrence> occurrences = new ArrayList<>();
        Matcher m = leaf.matcher(text);
        while (m.find()) {
            int startWordIndex = wordIndexAtOrBefore(wordStarts, m.start() + 1);
            int endWordIndex = wordIndexAtOrBefore(wordStarts, m.end());
            if (startWordIndex >= 0 && endWordIndex >= 0) {
                occurrences.add(new LeafOccurrence(m.start(), m.end(), startWordIndex, endWordIndex));
            }
            if (m.end() == m.start()) {
                break; // guard against a zero-width match looping forever
            }
        }
        return occurrences;
    }

    /**
     * Start offsets of the "words" proximity distance is counted in: a maximal run of non-whitespace, non-CJK code
     * points is ONE word (what {@code \S+} gives), but every Han/Hiragana/Katakana/Hangul code point is its OWN
     * word, one character wide — those scripts have no spaces between words, so a whole CJK sentence would
     * otherwise be one token and {@code 价格操纵} could never satisfy {@code 价格 NEAR{2} 操纵}. So
     * {@code NEAR{n}}/{@code FOLLOWEDBY{n}} count CJK CHARACTERS between two matches. Iterates by code point, so a
     * supplementary-plane CJK character counts once. Ported from the Scan Engine's
     * {@code ResolvedPatternAreaEvaluator.wordStarts}; keep the two in step.
     */
    static int[] wordStarts(String text) {
        IntStream.Builder starts = IntStream.builder();
        CharKind previous = CharKind.WHITESPACE;
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            CharKind current = CharKind.of(codePoint);
            if (current.startsWordAfter(previous)) {
                starts.add(index);
            }
            previous = current;
            index += Character.charCount(codePoint);
        }
        return starts.build().toArray();
    }

    /** How one code point takes part in word segmentation — see {@link #wordStarts}. */
    private enum CharKind {
        /** Separates words; never part of one. */
        WHITESPACE,
        /** A word on its own, one character wide; also ends any open run before it. */
        CJK,
        /** Part of a whitespace-delimited run; only the first of a run starts a word. */
        OTHER;

        static CharKind of(int codePoint) {
            if (Character.isWhitespace(codePoint)) {
                return WHITESPACE;
            }
            return isCjkCodePoint(codePoint) ? CJK : OTHER;
        }

        boolean startsWordAfter(CharKind previous) {
            return this == CJK || (this == OTHER && previous != OTHER);
        }
    }

    /** Han (Chinese, Japanese Kanji), Hiragana, Katakana and Hangul: the scripts counted per character. */
    private static boolean isCjkCodePoint(int codePoint) {
        if (codePoint < 0x1100) {
            return false; // no Han/Kana/Hangul block starts below U+1100 — skip the script lookup
        }
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }

    /**
     * Index of the LAST word whose start is {@code < charOffset}, or -1. Binary search: a CJK text has about one
     * word per character, so a linear scan per occurrence would be O(text length).
     */
    private static int wordIndexAtOrBefore(int[] wordStarts, int charOffset) {
        int low = 0;
        int high = wordStarts.length - 1;
        int result = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (wordStarts[mid] < charOffset) {
                result = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return result;
    }

    record LeafOccurrence(int startChar, int endChar, int startWordIndex, int endWordIndex) {}
}
