package com.db.macs3.ecomms.spectre.controller;

import com.db.macs3.ecomms.spectre.ai.AiAdvisorException;
import com.db.macs3.ecomms.spectre.ai.LexiconAdvisorService;
import com.db.macs3.ecomms.spectre.model.AiModels.TermAdviceRequest;
import com.db.macs3.ecomms.spectre.model.AiModels.TermAdviceResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI term advisor endpoints. Kept apart from {@code /api/scan} so a scan never
 * waits for, or fails because of, the language model: the UI asks for advice
 * after the scan results are already on screen.
 *
 * <pre>
 * GET  /api/ai/status        — {enabled, model}; the UI hides the AI panel when disabled
 * POST /api/ai/term-advice   — {@link TermAdviceRequest} in, {@link TermAdviceResponse} out
 * </pre>
 */
@RestController
@RequestMapping("/api/ai")
public class AiAdvisorController {

    private static final Logger log = LoggerFactory.getLogger(AiAdvisorController.class);

    private final LexiconAdvisorService advisor;

    public AiAdvisorController(LexiconAdvisorService advisor) {
        this.advisor = advisor;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", advisor.isEnabled());
        body.put("demo", advisor.isDemo());
        if (advisor.isEnabled()) {
            body.put("model", advisor.model());
        }
        return body;
    }

    @PostMapping(path = "/term-advice",
                 consumes = MediaType.APPLICATION_JSON_VALUE,
                 produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<TermAdviceResponse> termAdvice(@RequestBody TermAdviceRequest request) {
        if (!advisor.isEnabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(TermAdviceResponse.disabled());
        }
        if (request == null || request.terms() == null
                || request.terms().stream().allMatch(t -> t == null || t.termDescription() == null
                || t.termDescription().isBlank())) {
            return ResponseEntity.badRequest().body(TermAdviceResponse.error("No lexicon terms to review."));
        }
        try {
            return ResponseEntity.ok(advisor.advise(request));
        } catch (AiAdvisorException e) {
            log.warn("AI term advice failed: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(TermAdviceResponse.error(e.getMessage()));
        }
    }
}
