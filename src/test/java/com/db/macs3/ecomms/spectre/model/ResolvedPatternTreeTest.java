package com.db.macs3.ecomms.spectre.model;

import com.db.macs3.ecomms.spectre.model.ResolvedPatternTree.AndNot;
import com.db.macs3.ecomms.spectre.model.ResolvedPatternTree.Chain;
import com.db.macs3.ecomms.spectre.model.ResolvedPatternTree.TermMetadataParseException;
import com.db.macs3.ecomms.spectre.service.ResolvedPatternMatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("ResolvedPatternTree.build - per-side pairing of resolvedPatterns with pattern lists")
class ResolvedPatternTreeTest {

    private final ResolvedPatternMatcher matcher = new ResolvedPatternMatcher();

    @Test
    @DisplayName("decomposed leaves (count == shape) are zipped and keep operator + distance")
    void decomposedLeaves_zipped() {
        ResolvedPatternTree t = ResolvedPatternTree.build("t",
                "\\bbash\\b FOLLOWEDBY{3} \\bfuck\\b", List.of("\\bbash\\b", "\\bfuck\\b"), null);
        Chain c = (Chain) t;
        assertThat(c.leaves()).hasSize(2);
        assertThat(c.operators()).containsExactly("FOLLOWEDBY");
        assertThat(c.distances()).containsExactly(3);
        assertThat(matcher.findChainMatches(c, "bash a b c d fuck")).isEmpty();
        assertThat(matcher.findChainMatches(c, "bash a fuck")).hasSize(1);
    }

    @Test
    @DisplayName("PASS result with resolvedPatterns null (Regex-type shape) - one plain leaf, no operators")
    void nullResolvedPatterns_singlePattern_isPlainLeaf() {
        Chain c = (Chain) ResolvedPatternTree.build("t", null, List.of("(?:pump|dump)"), null);
        assertThat(c.leaves()).hasSize(1);
        assertThat(c.operators()).isEmpty();
        assertThat(matcher.findChainMatches(c, "a pump and a dump"))
                .extracting(ResolvedPatternMatcher.TextSpan::matchedText)
                .containsExactly("pump", "dump");
    }

    @Test
    @DisplayName("resolvedPatterns null with several patterns or an exclusion is still a structural error")
    void nullResolvedPatterns_ambiguous_throws() {
        assertThatThrownBy(() -> ResolvedPatternTree.build("t", null, List.of("a", "b"), null))
                .isInstanceOf(TermMetadataParseException.class);
        assertThatThrownBy(() -> ResolvedPatternTree.build("t", "  ", List.of("a"), List.of("b")))
                .isInstanceOf(TermMetadataParseException.class);
    }

    @Test
    @DisplayName("ONE self-contained pattern with an embedded gap, although resolvedPatterns shows FOLLOWEDBY - single leaf")
    void singleSelfContainedPattern_collapsesToOneLeaf() {
        String embedded = "\\bbash\\b(?:\\s+\\S+){0,2}\\s+\\bfuck\\b";
        ResolvedPatternTree t = ResolvedPatternTree.build("t",
                "\\bbash\\b FOLLOWEDBY{2} \\bfuck\\b", List.of(embedded), null);
        Chain c = (Chain) t;
        assertThat(c.leaves()).hasSize(1);
        assertThat(c.operators()).isEmpty();
        assertThat(matcher.findChainMatches(c, "x bash a b fuck y"))
                .extracting(ResolvedPatternMatcher.TextSpan::matchedText)
                .containsExactly("bash a b fuck");
        assertThat(matcher.findChainMatches(c, "bash a b c fuck")).isEmpty();
    }

    @Test
    @DisplayName("\\b is Unicode-aware here: an ASCII word never matches inside an accented word")
    void wordBoundary_treatsAccentedLettersAsLetters() {
        // Hyperscan's \b is ASCII-only (it would match "ber" inside "über"); Natural Language terms here are
        // evaluated in Java with UNICODE_CHARACTER_CLASS, so the Compile Service's \b is a real word boundary.
        Chain c = (Chain) ResolvedPatternTree.build("t", "\\bber\\b", List.of("\\bber\\b"), null);
        assertThat(matcher.findChainMatches(c, "das ist drüber")).isEmpty();
        assertThat(matcher.findChainMatches(c, "aber ber ok"))
                .extracting(ResolvedPatternMatcher.TextSpan::matchedText)
                .containsExactly("ber");

        Chain rio = (Chain) ResolvedPatternTree.build("t", "\\brio\\b", List.of("\\brio\\b"), null);
        assertThat(matcher.findChainMatches(rio, "o usuário")).isEmpty();
    }

    private Chain single(String leaf) {
        return (Chain) ResolvedPatternTree.build("t", leaf, List.of(leaf), null);
    }

    @Test
    @DisplayName("an English word glued to CJK/Kana/Hangul text is a whole word (platform word rule, not Java's \\b)")
    void wordBoundary_otherScriptsEndAWord() {
        assertThat(matcher.findChainMatches(single("(?:\\bWhatsApp\\b|微信)"), "用WhatsApp聊")).hasSize(1);
        assertThat(matcher.findChainMatches(single("(?:\\bWhatsApp\\b|微信)"), "WhatsApps")).isEmpty();
        assertThat(matcher.findChainMatches(single("(?:株価|\\bstock\\b)"), "stockが上昇")).hasSize(1);
        assertThat(matcher.findChainMatches(single("(?:주식|\\bstock\\b)"), "stock을 샀다")).hasSize(1);
        assertThat(matcher.findChainMatches(single("\\bA股"), "买A股票")).hasSize(1);
        assertThat(matcher.findChainMatches(single("\\bber\\b"), "中ber文")).hasSize(1);
        assertThat(matcher.findChainMatches(single("\\bhello\\b"), "helloпривет")).isEmpty();
        assertThat(matcher.findChainMatches(single("(?:\\bprice\\b[\\s\\S]*操纵|操纵[\\s\\S]*\\bprice\\b)"), "price被操纵"))
                .hasSize(1);
    }

    @Test
    @DisplayName("mixed-script proximity: a spaced NEAR across scripts hits, a glued-word false positive does not")
    void mixedScriptProximity() {
        Chain c = (Chain) ResolvedPatternTree.build("t",
                "((?:价格|\\bprice\\b)) NEAR{2} ((?:操纵|\\bmanipulation\\b))",
                List.of("(?:价格|\\bprice\\b)", "(?:操纵|\\bmanipulation\\b)"), null);
        assertThat(matcher.findChainMatches(c, "the price 被 manipulation")).hasSize(1);
        assertThat(matcher.findChainMatches(c, "价格 操纵")).hasSize(1);
        assertThat(matcher.findChainMatches(c, "priceless manipulation")).isEmpty();
        Chain g = (Chain) ResolvedPatternTree.build("t", "\\bGespräch\\b NEAR{2} \\bWA\\b",
                List.of("\\bGespräch\\b", "\\bWA\\b"), null);
        assertThat(matcher.findChainMatches(g, "das Gespräch auf WA")).hasSize(1);
        assertThat(matcher.findChainMatches(g, "das Gespräch auf WAs")).isEmpty();
    }

    private Chain two(String left, String operator, int distance, String right) {
        return (Chain) ResolvedPatternTree.build("t", left + " " + operator + "{" + distance + "} " + right,
                List.of(left, right), null);
    }

    @Test
    @DisplayName("CJK proximity with no spaces: each CJK character is one word")
    void cjkProximity_countsCharacters() {
        Chain near = two("(?:价格|\\bprice\\b)", "NEAR", 2, "(?:操纵|\\bmanipulation\\b)");
        assertThat(matcher.findChainMatches(near, "价格操纵"))
                .extracting(ResolvedPatternMatcher.TextSpan::matchedText).containsExactly("价格操纵");
        assertThat(matcher.findChainMatches(near, "这个price被manipulation了"))
                .extracting(ResolvedPatternMatcher.TextSpan::matchedText).containsExactly("price被manipulation");
        assertThat(matcher.findChainMatches(near, "操纵了价格")).hasSize(1);          // NEAR: either order
        assertThat(matcher.findChainMatches(near, "价格一二三操纵")).isEmpty();        // 3 characters between > 2

        // a two-character leaf right next to another: gap 0, its own second character is not counted as gap
        assertThat(matcher.findChainMatches(two("价格", "FOLLOWEDBY", 0, "操纵"), "价格操纵")).hasSize(1);
        assertThat(matcher.findChainMatches(two("价格", "FOLLOWEDBY", 0, "操纵"), "操纵价格")).isEmpty();

        assertThat(matcher.findChainMatches(two("\\bGespräch\\b", "NEAR", 2, "\\bWA\\b"), "Gespräch用WA")).hasSize(1);
        assertThat(matcher.findChainMatches(two("주식", "FOLLOWEDBY", 1, "조작"), "주식을조작")).hasSize(1);
        assertThat(matcher.findChainMatches(two("株価", "NEAR", 1, "操作"), "株価の操作")).hasSize(1);
    }

    @Test
    @DisplayName("a supplementary-plane CJK character counts as one word, not two")
    void cjkProximity_supplementaryCharacter() {
        // U+20BB7 is one character (a surrogate pair in Java)
        assertThat(matcher.findChainMatches(two("价格", "FOLLOWEDBY", 1, "操纵"), "价格𠮷操纵")).hasSize(1);
    }

    @Test
    @DisplayName("multi-word Latin leaves: the gap is end-of-first to start-of-second, never a leaf's own words")
    void multiWordLeaf_ownWordsAreNotGap() {
        Chain c = two("\\bmouth shut\\b", "FOLLOWEDBY", 0, "\\bnow\\b");
        assertThat(matcher.findChainMatches(c, "keep your mouth shut now")).hasSize(1);
        Chain reverse = two("\\bnow\\b", "NEAR", 0, "\\bmouth shut\\b");
        assertThat(matcher.findChainMatches(reverse, "now mouth shut")).hasSize(1);
        assertThat(matcher.findChainMatches(reverse, "now keep mouth shut")).isEmpty();
    }

    @Test
    @DisplayName("AND NOT: required decomposed (2 leaves) + excluded a single pattern - sides resolved independently")
    void andNot_sidesResolvedIndependently() {
        ResolvedPatternTree t = ResolvedPatternTree.build("t",
                "\\ba\\b NEAR{2} \\bb\\b AND NOT (\\bx\\b FOLLOWEDBY{1} \\by\\b)",
                List.of("\\ba\\b", "\\bb\\b"), List.of("\\bx\\b(?:\\s+\\S+){0,1}\\s+\\by\\b"));
        AndNot an = (AndNot) t;
        assertThat(((Chain) an.required()).leaves()).hasSize(2);
        assertThat(((Chain) an.excluded()).leaves()).hasSize(1);
    }

    @Test
    @DisplayName("AND NOT whose required side is wrapped in its own outer parentheses still yields its leaves")
    void andNot_requiredSideWrappedInParens() {
        ResolvedPatternTree t = ResolvedPatternTree.build("t",
                "(((?:inline|abgestimmt|Übereinstimmung|Uebereinstimmung)) NEAR{3} ((?:Bank|Finanzinstitut|Kreditinstitut)))"
                        + " AND NOT (inline NEAR{2} DEUTSCHE BANK AG LO)",
                List.of("(?:inline|abgestimmt|Übereinstimmung|Uebereinstimmung)", "(?:Bank|Finanzinstitut|Kreditinstitut)"),
                List.of("inline", "DEUTSCHE BANK AG LO"));
        AndNot an = (AndNot) t;
        Chain req = (Chain) an.required();
        assertThat(req.leaves()).hasSize(2);
        assertThat(req.operators()).containsExactly("NEAR");
        assertThat(req.distances()).containsExactly(3);
        assertThat(((Chain) an.excluded()).leaves()).hasSize(2);
    }

    @Test
    @DisplayName("pattern count that is neither the shape's leaf count nor 1 is a structural error")
    void countMismatch_throws() {
        assertThatThrownBy(() -> ResolvedPatternTree.build("t",
                "\\ba\\b NEAR{1} \\bb\\b NEAR{1} \\bc\\b", List.of("\\ba\\b", "\\bb\\b"), null))
                .isInstanceOf(TermMetadataParseException.class);
    }

    @Test
    @DisplayName("an AND NOT shape without exclusionRegex is a structural error")
    void andNotWithoutExclusion_throws() {
        assertThatThrownBy(() -> ResolvedPatternTree.build("t",
                "\\ba\\b AND NOT (\\bb\\b)", List.of("\\ba\\b"), null))
                .isInstanceOf(TermMetadataParseException.class);
    }

    @Test
    @DisplayName("a pattern Java cannot compile surfaces as TermMetadataParseException")
    void invalidJavaRegex_wrapped() {
        assertThatThrownBy(() -> ResolvedPatternTree.build("t", "(a", List.of("(a"), null))
                .isInstanceOf(TermMetadataParseException.class);
    }
}
