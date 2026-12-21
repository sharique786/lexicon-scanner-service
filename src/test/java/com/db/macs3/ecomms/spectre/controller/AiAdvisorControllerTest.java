package com.db.macs3.ecomms.spectre.controller;

import com.db.macs3.ecomms.spectre.ai.AiAdvisorException;
import com.db.macs3.ecomms.spectre.ai.LexiconAdvisorService;
import com.db.macs3.ecomms.spectre.model.AiModels.TermAdviceResponse;
import com.db.macs3.ecomms.spectre.model.AiModels.TermSuggestion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AiAdvisorController.class)
@DisplayName("AiAdvisorController")
class AiAdvisorControllerTest {

    @Autowired private MockMvc mvc;
    @MockitoBean private LexiconAdvisorService advisor;

    private static final String BODY = """
            {"termType":"NATURAL_LANGUAGE","messagesScanned":1,
             "terms":[{"termDescription":"insider AND trading","compilationStatus":"PASS","matched":false}]}
            """;

    @Test
    @DisplayName("status reports enabled + model")
    void status_enabled() throws Exception {
        when(advisor.isEnabled()).thenReturn(true);
        when(advisor.model()).thenReturn("gemini-test");
        mvc.perform(get("/api/ai/status"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.enabled").value(true))
           .andExpect(jsonPath("$.demo").value(false))
           .andExpect(jsonPath("$.model").value("gemini-test"));
    }

    @Test
    @DisplayName("status reports demo mode")
    void status_demo() throws Exception {
        when(advisor.isEnabled()).thenReturn(true);
        when(advisor.isDemo()).thenReturn(true);
        when(advisor.model()).thenReturn("demo");
        mvc.perform(get("/api/ai/status"))
           .andExpect(jsonPath("$.enabled").value(true))
           .andExpect(jsonPath("$.demo").value(true));
    }

    @Test
    @DisplayName("term-advice when disabled returns 503 DISABLED without calling the advisor")
    void advice_disabled() throws Exception {
        when(advisor.isEnabled()).thenReturn(false);
        mvc.perform(post("/api/ai/term-advice").contentType(MediaType.APPLICATION_JSON).content(BODY))
           .andExpect(status().isServiceUnavailable())
           .andExpect(jsonPath("$.status").value("DISABLED"));
        verify(advisor, never()).advise(any());
    }

    @Test
    @DisplayName("term-advice with no terms returns 400")
    void advice_noTerms() throws Exception {
        when(advisor.isEnabled()).thenReturn(true);
        mvc.perform(post("/api/ai/term-advice").contentType(MediaType.APPLICATION_JSON)
                   .content("{\"termType\":\"REGEX\",\"terms\":[]}"))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.status").value("ERROR"));
    }

    @Test
    @DisplayName("term-advice success returns summary and suggestions")
    void advice_success() throws Exception {
        when(advisor.isEnabled()).thenReturn(true);
        when(advisor.advise(any())).thenReturn(TermAdviceResponse.success("Looks fine.",
                List.of(new TermSuggestion("insider AND trading", "insider NEAR{5} trad*", "Tighter.", "PASS", "ok")),
                List.of("tip"), "gemini-test"));
        mvc.perform(post("/api/ai/term-advice").contentType(MediaType.APPLICATION_JSON).content(BODY))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.status").value("SUCCESS"))
           .andExpect(jsonPath("$.summary").value("Looks fine."))
           .andExpect(jsonPath("$.suggestions[0].suggestedTerm").value("insider NEAR{5} trad*"))
           .andExpect(jsonPath("$.suggestions[0].verification").value("PASS"));
    }

    @Test
    @DisplayName("Gemini failure returns 502 with a readable message")
    void advice_upstreamFailure() throws Exception {
        when(advisor.isEnabled()).thenReturn(true);
        when(advisor.advise(any())).thenThrow(new AiAdvisorException("The AI service quota was reached."));
        mvc.perform(post("/api/ai/term-advice").contentType(MediaType.APPLICATION_JSON).content(BODY))
           .andExpect(status().isBadGateway())
           .andExpect(jsonPath("$.status").value("ERROR"))
           .andExpect(jsonPath("$.errorMessage").value("The AI service quota was reached."));
    }
}
