package com.db.macs3.ecomms.spectre.ai;

import com.db.macs3.ecomms.spectre.config.AppProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal client for Google Gemini's {@code models/{model}:generateContent} REST call,
 * asking for a JSON answer that follows a given response schema.
 *
 * <p>The API key travels in the {@code x-goog-api-key} header, never in the URL, so it
 * does not end up in access logs. The {@link RestClient} is private to this class
 * (not a bean) so it cannot be confused with the Compile Service client.
 */
@Component
public class GeminiClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);

    private final AppProperties.Ai config;
    private final RestClient restClient;

    @org.springframework.beans.factory.annotation.Autowired
    public GeminiClient(AppProperties props) {
        this(props.getAi(), buildRestClient(props.getAi()));
    }

    /** For tests: supply a pre-built (e.g. mock-server-bound) {@link RestClient}. */
    GeminiClient(AppProperties.Ai config, RestClient restClient) {
        this.config = config;
        this.restClient = restClient;
    }

    private static RestClient buildRestClient(AppProperties.Ai ai) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) ai.getConnectTimeout().toMillis());
        factory.setReadTimeout((int) ai.getReadTimeout().toMillis());
        return RestClient.builder().requestFactory(factory).baseUrl(ai.getBaseUrl()).build();
    }

    /**
     * Sends one prompt and returns the model's JSON text.
     *
     * @param systemInstruction fixed instructions (rules, output contract)
     * @param userPrompt        the per-request content
     * @param responseSchema    OpenAPI-style schema the JSON answer must follow
     * @return the raw JSON text of the first candidate
     * @throws AiAdvisorException on transport errors, HTTP errors, a blocked prompt or an empty answer
     */
    public String generateJson(String systemInstruction, String userPrompt, Map<String, Object> responseSchema) {
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", config.getTemperature());
        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("responseSchema", responseSchema);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", systemInstruction))));
        body.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt)))));
        body.put("generationConfig", generationConfig);

        log.info("Calling Gemini model={} (prompt {} chars)", config.getModel(), userPrompt.length());
        GenerateContentResponse response;
        try {
            response = restClient.post()
                    .uri("/models/{model}:generateContent", config.getModel())
                    .header("x-goog-api-key", config.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (req, resp) -> {
                        int status = resp.getStatusCode().value();
                        log.error("Gemini returned HTTP {}", status);
                        throw new AiAdvisorException(describeHttpError(status));
                    })
                    .body(GenerateContentResponse.class);
        } catch (ResourceAccessException e) {
            log.error("Cannot reach Gemini at {}: {}", config.getBaseUrl(), e.getMessage());
            throw new AiAdvisorException("The AI service could not be reached. Please try again later.", e);
        }

        if (response == null) {
            throw new AiAdvisorException("The AI service returned an empty response.");
        }
        if (response.promptFeedback() != null && response.promptFeedback().blockReason() != null) {
            throw new AiAdvisorException("The AI service declined this request ("
                    + response.promptFeedback().blockReason() + ").");
        }
        String text = firstText(response);
        if (text == null || text.isBlank()) {
            String finish = response.candidates() == null || response.candidates().isEmpty()
                    ? "no candidates" : response.candidates().get(0).finishReason();
            throw new AiAdvisorException("The AI service returned no usable answer (" + finish + ").");
        }
        return text;
    }

    public String model() {
        return config.getModel();
    }

    private static String firstText(GenerateContentResponse response) {
        if (response.candidates() == null || response.candidates().isEmpty()) {
            return null;
        }
        Candidate candidate = response.candidates().get(0);
        if (candidate.content() == null || candidate.content().parts() == null) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (Part part : candidate.content().parts()) {
            if (part.text() != null) {
                text.append(part.text());
            }
        }
        return text.toString();
    }

    private static String describeHttpError(int status) {
        return switch (status) {
            case 400 -> "The AI service rejected the request (HTTP 400).";
            case 401, 403 -> "The AI service rejected the configured API key (HTTP " + status + ").";
            case 404 -> "The configured AI model was not found (HTTP 404). Check lexicon.ai.model.";
            case 429 -> "The AI service quota or rate limit was reached (HTTP 429). Please try again later.";
            default -> "The AI service returned an error (HTTP " + status + ").";
        };
    }

    // ── Gemini response shape (only the fields read here) ─────────────────────

    @JsonIgnoreProperties(ignoreUnknown = true)
    record GenerateContentResponse(List<Candidate> candidates, PromptFeedback promptFeedback) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Candidate(Content content, String finishReason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Content(List<Part> parts, String role) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Part(String text) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PromptFeedback(String blockReason) {
    }
}
