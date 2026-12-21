package com.db.macs3.ecomms.spectre.ai;

import com.db.macs3.ecomms.spectre.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("GeminiClient")
class GeminiClientTest {

    private static final String BASE = "https://gemini.test/v1beta";
    private static final String URL = BASE + "/models/gemini-test:generateContent";

    private MockRestServiceServer server;
    private GeminiClient client;

    @BeforeEach
    void setUp() {
        AppProperties.Ai ai = new AppProperties.Ai();
        ai.setEnabled(true);
        ai.setApiKey("test-key");
        ai.setBaseUrl(BASE);
        ai.setModel("gemini-test");
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GeminiClient(ai, builder.build());
    }

    @Test
    @DisplayName("sends key in header (not URL), JSON response mode, and returns the candidate text")
    void generateJson_success() {
        server.expect(requestTo(URL))
              .andExpect(method(HttpMethod.POST))
              .andExpect(header("x-goog-api-key", "test-key"))
              .andExpect(content().string(containsString("\"responseMimeType\":\"application/json\"")))
              .andExpect(content().string(containsString("\"systemInstruction\"")))
              .andRespond(withSuccess("""
                      {"candidates":[{"content":{"role":"model","parts":[{"text":"{\\"summary\\":\\"ok\\"}"}]},
                        "finishReason":"STOP"}]}
                      """, MediaType.APPLICATION_JSON));

        String text = client.generateJson("sys", "user", Map.of("type", "OBJECT"));

        assertThat(text).isEqualTo("{\"summary\":\"ok\"}");
        server.verify();
    }

    @Test
    @DisplayName("HTTP 429 becomes a readable AiAdvisorException")
    void generateJson_rateLimited() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        assertThatThrownBy(() -> client.generateJson("sys", "user", Map.of()))
                .isInstanceOf(AiAdvisorException.class)
                .hasMessageContaining("429");
    }

    @Test
    @DisplayName("HTTP 403 says the API key was rejected and never echoes the key")
    void generateJson_badKey() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> client.generateJson("sys", "user", Map.of()))
                .isInstanceOf(AiAdvisorException.class)
                .hasMessageContaining("API key")
                .message().doesNotContain("test-key");
    }

    @Test
    @DisplayName("a blocked prompt is reported, not returned as empty advice")
    void generateJson_blocked() {
        server.expect(requestTo(URL))
              .andRespond(withSuccess("{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.generateJson("sys", "user", Map.of()))
                .isInstanceOf(AiAdvisorException.class)
                .hasMessageContaining("SAFETY");
    }

    @Test
    @DisplayName("a candidate with no text is an error")
    void generateJson_noText() {
        server.expect(requestTo(URL))
              .andRespond(withSuccess("{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.generateJson("sys", "user", Map.of()))
                .isInstanceOf(AiAdvisorException.class)
                .hasMessageContaining("MAX_TOKENS");
    }
}
