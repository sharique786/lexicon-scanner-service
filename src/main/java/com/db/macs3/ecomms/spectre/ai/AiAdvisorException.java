package com.db.macs3.ecomms.spectre.ai;

/**
 * The AI term advisor could not produce an answer. The message is safe to show
 * to the analyst (it never contains the API key or the raw upstream body).
 */
public class AiAdvisorException extends RuntimeException {

    public AiAdvisorException(String message) {
        super(message);
    }

    public AiAdvisorException(String message, Throwable cause) {
        super(message, cause);
    }
}
