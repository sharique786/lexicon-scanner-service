package com.db.macs3.ecomms.spectre.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Wire models for the AI term advisor ({@code /api/ai/*}).
 *
 * <p>The advisor only ever sees lexicon terms and how they behaved in a scan
 * (compiled or not, matched or not). Message text, disclaimers and matched
 * text are deliberately absent from {@link TermAdviceRequest}: eComms content
 * must not leave the service for a third-party model.
 */
public final class AiModels {

    private AiModels() {
    }

    /**
     * What the UI sends after a scan: the term type and one outcome per term,
     * aggregated across every scanned message.
     *
     * @param termType        {@code NATURAL_LANGUAGE} / {@code REGEX} (either spelling, as {@link TermType#fromString})
     * @param terms           one entry per submitted term
     * @param messagesScanned how many messages the scan covered, for context only
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TermAdviceRequest(String termType, List<TermOutcome> terms, Integer messagesScanned) {
    }

    /**
     * How one term behaved in the scan.
     *
     * @param termDescription   the term as the analyst wrote it
     * @param compilationStatus {@code PASS} or {@code FAILED}
     * @param compilationError  translator / Hyperscan error for a FAILED term
     * @param matched           alert-worthy match in at least one message
     * @param excludedByAndNot  its AND NOT side suppressed it in at least one message
     * @param disclaimerOnly    only ever matched inside disclaimer text
     * @param matchCount        total matches across all messages
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TermOutcome(String termDescription, String compilationStatus, String compilationError,
                              Boolean matched, Boolean excludedByAndNot, Boolean disclaimerOnly, Integer matchCount) {

        /** Missing flags/counters in the JSON default to false / 0 (Jackson 3 rejects null for primitives). */
        public TermOutcome {
            matched = matched != null && matched;
            excludedByAndNot = excludedByAndNot != null && excludedByAndNot;
            disclaimerOnly = disclaimerOnly != null && disclaimerOnly;
            matchCount = matchCount == null ? 0 : matchCount;
        }

        public boolean failed() {
            return "FAILED".equalsIgnoreCase(compilationStatus);
        }
    }

    /**
     * One rewritten term.
     *
     * @param originalTerm     the analyst's term this improves (blank for a brand-new term)
     * @param suggestedTerm    the proposed replacement, in the same term type
     * @param rationale        one or two sentences on why it is better
     * @param verification     {@code PASS} / {@code FAILED} after compiling the suggestion, or {@code NOT_VERIFIED}
     * @param verificationNote the compiler's message when FAILED, or why it was not verified
     */
    public record TermSuggestion(String originalTerm, String suggestedTerm, String rationale,
                                 String verification, String verificationNote) {
    }

    /**
     * The advisor's answer.
     *
     * @param status       {@code SUCCESS}, {@code DISABLED} or {@code ERROR}
     * @param summary      short assessment of the lexicon as a whole
     * @param suggestions  at most {@code lexicon.ai.max-suggestions} rewritten terms
     * @param tips         short, general authoring tips
     * @param model        the Gemini model that answered ({@code "demo"} for demo output)
     * @param errorMessage set when status is not SUCCESS
     * @param demo         true when this is locally generated sample output, not a Gemini answer
     */
    public record TermAdviceResponse(String status, String summary, List<TermSuggestion> suggestions,
                                     List<String> tips, String model, String errorMessage, boolean demo) {

        public static TermAdviceResponse success(String summary, List<TermSuggestion> suggestions,
                                                 List<String> tips, String model) {
            return new TermAdviceResponse("SUCCESS", summary, suggestions, tips, model, null, false);
        }

        public static TermAdviceResponse demo(String summary, List<TermSuggestion> suggestions, List<String> tips) {
            return new TermAdviceResponse("SUCCESS", summary, suggestions, tips, "demo", null, true);
        }

        public static TermAdviceResponse disabled() {
            return new TermAdviceResponse("DISABLED", null, List.of(), List.of(), null,
                    "AI suggestions are not enabled on this server.", false);
        }

        public static TermAdviceResponse error(String message) {
            return new TermAdviceResponse("ERROR", null, List.of(), List.of(), null, message, false);
        }
    }
}
