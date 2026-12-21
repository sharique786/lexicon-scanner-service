package com.db.macs3.ecomms.spectre.ai;

import com.db.macs3.ecomms.spectre.client.LexiconCompileClient;
import com.db.macs3.ecomms.spectre.config.AppProperties;
import com.db.macs3.ecomms.spectre.model.AiModels.TermAdviceRequest;
import com.db.macs3.ecomms.spectre.model.AiModels.TermAdviceResponse;
import com.db.macs3.ecomms.spectre.model.AiModels.TermOutcome;
import com.db.macs3.ecomms.spectre.model.Models.CompileServiceResponse;
import com.db.macs3.ecomms.spectre.model.Models.PatternValidationResult;
import com.db.macs3.ecomms.spectre.model.TermType;
import com.db.macs3.ecomms.spectre.service.HyperscanScanService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("LexiconAdvisorService")
class LexiconAdvisorServiceTest {

    private GeminiClient gemini;
    private LexiconCompileClient compileClient;
    private HyperscanScanService scanService;
    private AppProperties props;
    private LexiconAdvisorService service;

    @BeforeEach
    void setUp() {
        gemini = mock(GeminiClient.class);
        compileClient = mock(LexiconCompileClient.class);
        scanService = mock(HyperscanScanService.class);
        props = new AppProperties();
        props.getAi().setEnabled(true);
        props.getAi().setApiKey("k");
        when(gemini.model()).thenReturn("gemini-test");
        service = new LexiconAdvisorService(gemini, compileClient, scanService, props);
    }

    private static TermOutcome passNoHit(String term) {
        return new TermOutcome(term, "PASS", null, false, false, false, 0);
    }

    private static TermOutcome failed(String term, String error) {
        return new TermOutcome(term, "FAILED", error, false, false, false, 0);
    }

    private static final String ADVICE = """
            {"summary":"Two terms need work.",
             "suggestions":[
               {"originalTerm":"a NEAR{3} b NEAR{2} c","suggestedTerm":"(a NEAR{3} b) NEAR{2} c","rationale":"Group the chain."},
               {"originalTerm":"manipulate","suggestedTerm":"manipulat*","rationale":"Catch inflections."},
               {"originalTerm":"x","suggestedTerm":"  ","rationale":"blank - dropped"},
               {"originalTerm":"y","suggestedTerm":"y*","rationale":"third"},
               {"originalTerm":"z","suggestedTerm":"z*","rationale":"fourth - over the cap"}],
             "tips":["Use UPPER CASE operators."]}
            """;

    @Test
    @DisplayName("disabled config: no Gemini call, DISABLED response")
    void disabled_noCall() {
        props.getAi().setEnabled(false);
        TermAdviceResponse r = service.advise(new TermAdviceRequest("NATURAL_LANGUAGE", List.of(passNoHit("a")), 1));
        assertThat(r.status()).isEqualTo("DISABLED");
        verifyNoInteractions(gemini);
    }

    @Test
    @DisplayName("enabled without an API key counts as disabled")
    void noApiKey_isDisabled() {
        props.getAi().setApiKey(" ");
        assertThat(service.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("Natural Language: blank suggestions dropped, capped at max-suggestions, each verified via /compile")
    void naturalLanguage_suggestionsVerifiedByCompileService() {
        when(gemini.generateJson(anyString(), anyString(), any())).thenReturn(ADVICE);
        when(compileClient.compile(any(), eq("ai-suggestion-check"))).thenReturn(new CompileServiceResponse(
                null, "ai-suggestion-check", 3, 2, 1, true, List.of(
                new CompileServiceResponse.TermResult("r::1", "(a NEAR{3} b) NEAR{2} c", "PASS",
                        List.of("p"), false, null, "p", null, null),
                new CompileServiceResponse.TermResult("r::2", "manipulat*", "PASS",
                        List.of("p"), false, null, "p", null, null),
                new CompileServiceResponse.TermResult("r::3", "y*", "FAILED",
                        null, false, null, null, null, "bad wildcard"))));

        TermAdviceResponse r = service.advise(new TermAdviceRequest("NATURAL_LANGUAGE",
                List.of(failed("a NEAR{3} b NEAR{2} c", "chained proximity"), passNoHit("manipulate")), 1));

        assertThat(r.status()).isEqualTo("SUCCESS");
        assertThat(r.summary()).isEqualTo("Two terms need work.");
        assertThat(r.model()).isEqualTo("gemini-test");
        assertThat(r.tips()).containsExactly("Use UPPER CASE operators.");
        assertThat(r.suggestions()).hasSize(3);
        assertThat(r.suggestions()).extracting("suggestedTerm")
                .containsExactly("(a NEAR{3} b) NEAR{2} c", "manipulat*", "y*");
        assertThat(r.suggestions()).extracting("verification").containsExactly("PASS", "PASS", "FAILED");
        assertThat(r.suggestions().get(2).verificationNote()).isEqualTo("bad wildcard");
        verifyNoInteractions(scanService);
    }

    @Test
    @DisplayName("Regex: suggestions verified with Hyperscan, never sent to the Compile Service")
    void regex_suggestionsVerifiedByHyperscan() {
        when(gemini.generateJson(anyString(), anyString(), any())).thenReturn("""
                {"summary":"s","suggestions":[
                  {"originalTerm":"(?=x)y","suggestedTerm":"xy","rationale":"No lookahead."},
                  {"originalTerm":"","suggestedTerm":"(a","rationale":"broken"}]}
                """);
        when(scanService.validatePattern(eq("xy"), anyInt())).thenReturn(new PatternValidationResult(true, null));
        when(scanService.validatePattern(eq("(a"), anyInt())).thenReturn(new PatternValidationResult(false, "Missing )"));

        TermAdviceResponse r = service.advise(new TermAdviceRequest("REGEX", List.of(failed("(?=x)y", "lookahead")), 1));

        assertThat(r.suggestions()).extracting("verification").containsExactly("PASS", "FAILED");
        assertThat(r.suggestions().get(1).verificationNote()).isEqualTo("Missing )");
        verify(compileClient, never()).compile(any(), any());
    }

    @Test
    @DisplayName("Compile Service down: suggestions still returned, marked NOT_VERIFIED")
    void compileServiceDown_notVerified() {
        when(gemini.generateJson(anyString(), anyString(), any())).thenReturn(ADVICE);
        when(compileClient.compile(any(), any())).thenThrow(new LexiconCompileClient.LexiconCompileException("down"));

        TermAdviceResponse r = service.advise(new TermAdviceRequest("NATURAL_LANGUAGE", List.of(passNoHit("a")), 1));

        assertThat(r.suggestions()).isNotEmpty().allMatch(s -> s.verification().equals("NOT_VERIFIED"));
    }

    @Test
    @DisplayName("non-JSON model output is an AiAdvisorException")
    void malformedJson_throws() {
        when(gemini.generateJson(anyString(), anyString(), any())).thenReturn("Sure! Here are some ideas...");
        assertThatThrownBy(() -> service.advise(new TermAdviceRequest("NATURAL_LANGUAGE", List.of(passNoHit("a")), 1)))
                .isInstanceOf(AiAdvisorException.class);
    }

    @Test
    @DisplayName("prompt holds terms and outcomes only, failed terms first, capped and truncated")
    void prompt_prioritisedCappedTruncated() {
        props.getAi().setMaxTermsInPrompt(3);
        props.getAi().setMaxTermLength(30);
        when(gemini.generateJson(anyString(), anyString(), any())).thenReturn("{\"summary\":\"s\",\"suggestions\":[]}");

        List<TermOutcome> terms = new java.util.ArrayList<>(IntStream.range(0, 5)
                .mapToObj(i -> new TermOutcome("matched" + i, "PASS", null, true, false, false, 2)).toList());
        terms.add(failed("broken " + "x".repeat(100), "syntax error"));

        service.advise(new TermAdviceRequest("NATURAL_LANGUAGE", terms, 4));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(gemini).generateJson(anyString(), prompt.capture(), any());
        String p = prompt.getValue();
        assertThat(p.indexOf("broken")).isLessThan(p.indexOf("matched0"));
        assertThat(p).contains("syntax error").contains("…").doesNotContain("x".repeat(40));
        assertThat(p.lines().filter(l -> l.startsWith("{")).count()).isEqualTo(3);
    }

    @Test
    @DisplayName("demo mode without an API key: no Gemini call, labelled demo, rewrites + real verification")
    void demoMode_naturalLanguage() {
        props.getAi().setApiKey("");
        props.getAi().setDemoMode(true);
        when(compileClient.compile(any(), any())).thenAnswer(inv -> {
            List<String> terms = inv.getArgument(0);
            return new CompileServiceResponse(null, "x", terms.size(), terms.size(), 0, false,
                    terms.stream().map(t -> new CompileServiceResponse.TermResult(
                            "r", t, "PASS", List.of("p"), false, null, "p", null, null)).toList());
        });

        TermAdviceResponse r = service.advise(new TermAdviceRequest("NATURAL_LANGUAGE", List.of(
                failed("price near{3} spread", "unexpected token"),
                passNoHit("manipulated"),
                new TermOutcome("insider AND trading", "PASS", null, true, false, false, 1)), 2));

        verifyNoInteractions(gemini);
        assertThat(service.isEnabled()).isTrue();
        assertThat(r.demo()).isTrue();
        assertThat(r.model()).isEqualTo("demo");
        assertThat(r.summary()).contains("Reviewed 3").contains("1 failed to compile");
        assertThat(r.suggestions()).extracting("suggestedTerm")
                .containsExactly("price NEAR{3} spread", "manipulat*", "insider NEAR{10} trading");
        assertThat(r.suggestions()).allMatch(s -> s.verification().equals("PASS"));
        assertThat(r.tips()).isNotEmpty();
    }

    @Test
    @DisplayName("demo mode tops up with example terms so at least two cards show")
    void demoMode_topsUpWithExamples() {
        props.getAi().setApiKey("");
        props.getAi().setDemoMode(true);
        when(scanService.validatePattern(anyString(), anyInt())).thenReturn(new PatternValidationResult(true, null));

        TermAdviceResponse r = service.advise(new TermAdviceRequest("REGEX",
                List.of(new TermOutcome("\\bpump\\b", "PASS", null, true, false, false, 1)), 1));

        assertThat(r.demo()).isTrue();
        assertThat(r.suggestions()).hasSize(2).allMatch(s -> s.originalTerm().isEmpty());
    }

    @Test
    @DisplayName("demo regex rewrites never use \\b and strip lookarounds")
    void demoRegexRewrites() {
        assertThat(DemoAdviceGenerator.removeLookarounds("(?=price)price fix")).isEqualTo("price fix");
        assertThat(DemoAdviceGenerator.removeLookarounds("(?<=a(b)c)xyz")).isEqualTo("xyz");
        assertThat(DemoAdviceGenerator.removeLookarounds("(?=unclosed")).isNull();
        assertThat(DemoAdviceGenerator.generate(TermType.REGEX,
                List.of(passNoHit("insider")), 3).suggestions())
                .allSatisfy(s -> assertThat(s.suggestedTerm()).doesNotContain("\\b"));
    }

    @Test
    @DisplayName("a real Gemini configuration wins over demo mode")
    void demoMode_ignoredWhenGeminiActive() {
        props.getAi().setDemoMode(true);
        when(gemini.generateJson(anyString(), anyString(), any())).thenReturn("{\"summary\":\"real\",\"suggestions\":[]}");

        TermAdviceResponse r = service.advise(new TermAdviceRequest("NATURAL_LANGUAGE", List.of(passNoHit("a")), 1));

        assertThat(r.demo()).isFalse();
        assertThat(r.summary()).isEqualTo("real");
    }

    @Test
    @DisplayName("system instruction carries the rules for the requested term type")
    void systemInstruction_perTermType() {
        assertThat(LexiconAdvisorService.systemInstruction(TermType.NATURAL_LANGUAGE))
                .contains("NEAR{n}").contains("AND NOT may appear only at the root");
        assertThat(LexiconAdvisorService.systemInstruction(TermType.REGEX))
                .contains("lookahead").contains("CASELESS");
    }
}
