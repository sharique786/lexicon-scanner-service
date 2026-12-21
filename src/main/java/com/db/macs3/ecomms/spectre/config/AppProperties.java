package com.db.macs3.ecomms.spectre.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Typed configuration properties for the Lexicon Scanner Service.
 *
 * <p>Bound from the {@code lexicon.*} prefix in {@code application.yml}.
 * All properties have safe defaults so the service starts in development
 * mode without any configuration file.
 *
 * <p>Example {@code application.yml}:
 * <pre>{@code
 * lexicon:
 *   compile-service:
 *     base-url: http://lexicon-compile-service:8080
 *     connect-timeout: PT5S
 *     read-timeout: PT30S
 *   scanner:
 *     max-terms: 500
 *     max-message-length: 500000
 *     default-rule-name: scanner-test-run
 * }</pre>
 */
@ConfigurationProperties(prefix = "lexicon")
public class AppProperties {

    private final CompileService compileService = new CompileService();
    private final Scanner scanner = new Scanner();
    private final Ai ai = new Ai();

    /**
     * Returns configuration for the optional AI term advisor (Google Gemini).
     */
    public Ai getAi() {
        return ai;
    }

    /**
     * Returns configuration for the upstream Lexicon Compile Service client.
     */
    public CompileService getCompileService() {
        return compileService;
    }

    /**
     * Returns configuration for the scanner (Hyperscan) pipeline.
     */
    public Scanner getScanner() {
        return scanner;
    }

    // ── Nested classes ────────────────────────────────────────────────────────

    /**
     * HTTP client configuration for the Lexicon Compile Service.
     */
    public static class CompileService {

        private String baseUrl = "http://localhost:8080";
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(30);
        private String defaultRuleName = "scanner-test-rule";

        /** Base URL of the Lexicon Compile Service REST API. */
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }

        /** TCP connection timeout when reaching the Lexicon Compile Service. */
        public Duration getConnectTimeout() { return connectTimeout; }
        public void setConnectTimeout(Duration connectTimeout) { this.connectTimeout = connectTimeout; }

        /** Read timeout for the compile HTTP response. */
        public Duration getReadTimeout() { return readTimeout; }
        public void setReadTimeout(Duration readTimeout) { this.readTimeout = readTimeout; }

        /** Default {@code lexiconRuleName} sent when no rule name is supplied by the caller. */
        public String getDefaultRuleName() { return defaultRuleName; }
        public void setDefaultRuleName(String defaultRuleName) { this.defaultRuleName = defaultRuleName; }
    }

    /**
     * Scanner (Hyperscan) pipeline configuration.
     */
    public static class Scanner {

        private int maxTerms = 500;
        private int maxMessageLength = 500_000;
        private boolean fallbackToJavaRegex = true;
        private String riskDriverDefault = "Compliance Scan";

        /** Maximum number of lexicon terms accepted per scan request. */
        public int getMaxTerms() { return maxTerms; }
        public void setMaxTerms(int maxTerms) { this.maxTerms = maxTerms; }

        /** Maximum allowed length (chars) of the message text input. */
        public int getMaxMessageLength() { return maxMessageLength; }
        public void setMaxMessageLength(int maxMessageLength) { this.maxMessageLength = maxMessageLength; }

        /**
         * When true, the scanner falls back to Java regex matching if
         * Hyperscan's {@code Scanner.scan()} fails at runtime.
         * Useful for test environments where the native scratch allocator
         * behaves differently.
         */
        public boolean isFallbackToJavaRegex() { return fallbackToJavaRegex; }
        public void setFallbackToJavaRegex(boolean fallbackToJavaRegex) {
            this.fallbackToJavaRegex = fallbackToJavaRegex;
        }

        /** Default risk driver name applied when a term row has no risk driver column. */
        public String getRiskDriverDefault() { return riskDriverDefault; }
        public void setRiskDriverDefault(String riskDriverDefault) {
            this.riskDriverDefault = riskDriverDefault;
        }
    }

    /**
     * Optional AI term advisor backed by Google Gemini. Off unless {@code enabled}
     * is true AND an API key is configured. Only lexicon terms and their scan
     * outcomes are sent to the model, never message text or disclaimers.
     */
    public static class Ai {

        private boolean enabled = false;
        private String apiKey = "";
        private String baseUrl = "https://generativelanguage.googleapis.com/v1beta";
        private String model = "gemini-2.5-flash";
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(45);
        private double temperature = 0.2;
        private int maxTermsInPrompt = 40;
        private int maxTermLength = 400;
        private int maxSuggestions = 3;
        private boolean verifySuggestions = true;

        /** Master switch. The advisor is only active when this is true and {@link #apiKey} is set. */
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }

        /** Gemini API key. Supply via the {@code GEMINI_API_KEY} environment variable, never in source. */
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }

        /** Gemini REST base URL, up to and including the API version. */
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }

        /** Gemini model id, e.g. {@code gemini-2.5-flash}. */
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }

        public Duration getConnectTimeout() { return connectTimeout; }
        public void setConnectTimeout(Duration connectTimeout) { this.connectTimeout = connectTimeout; }

        public Duration getReadTimeout() { return readTimeout; }
        public void setReadTimeout(Duration readTimeout) { this.readTimeout = readTimeout; }

        /** Sampling temperature; low keeps suggestions close to the documented syntax. */
        public double getTemperature() { return temperature; }
        public void setTemperature(double temperature) { this.temperature = temperature; }

        /** Most terms sent in one prompt; failed and non-matching terms are sent first. */
        public int getMaxTermsInPrompt() { return maxTermsInPrompt; }
        public void setMaxTermsInPrompt(int maxTermsInPrompt) { this.maxTermsInPrompt = maxTermsInPrompt; }

        /** Longer term descriptions and error texts are truncated to this many characters. */
        public int getMaxTermLength() { return maxTermLength; }
        public void setMaxTermLength(int maxTermLength) { this.maxTermLength = maxTermLength; }

        /** Most suggestions returned to the UI. */
        public int getMaxSuggestions() { return maxSuggestions; }
        public void setMaxSuggestions(int maxSuggestions) { this.maxSuggestions = maxSuggestions; }

        /** When true, every suggested term is compiled (Compile Service or Hyperscan) before it is shown. */
        public boolean isVerifySuggestions() { return verifySuggestions; }
        public void setVerifySuggestions(boolean verifySuggestions) { this.verifySuggestions = verifySuggestions; }

        /** True when the advisor can actually be called. */
        public boolean isActive() {
            return enabled && apiKey != null && !apiKey.isBlank();
        }

        private boolean demoMode = false;

        /**
         * When true and Gemini is not active (disabled or no API key), the advisor returns
         * locally generated SAMPLE advice, labelled as demo, so the UI can be shown without
         * an LLM call. A real Gemini configuration always takes precedence.
         */
        public boolean isDemoMode() { return demoMode; }
        public void setDemoMode(boolean demoMode) { this.demoMode = demoMode; }

        /** True when the advisor will answer with demo output instead of calling Gemini. */
        public boolean isDemo() {
            return !isActive() && demoMode;
        }
    }
}
