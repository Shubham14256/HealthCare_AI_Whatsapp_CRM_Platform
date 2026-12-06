package com.shubhstra.reminder.notification;

public sealed abstract class SendFailure extends RuntimeException
        permits RetryableSendException, PermanentSendException {

    public enum Classification {
        RETRYABLE,
        PERMANENT
    }

    private final Classification classification;
    private final String providerErrorCode;

    protected SendFailure(
            Classification classification,
            String providerErrorCode,
            String sanitizedProviderMessage,
            Throwable cause) {
        super(sanitizedProviderMessage, cause);
        this.classification = classification;
        this.providerErrorCode = providerErrorCode;
    }

    public Classification classification() {
        return classification;
    }

    public String providerErrorCode() {
        return providerErrorCode;
    }

    public String safeDescription() {
        return providerErrorCode == null ? getMessage() : providerErrorCode + ": " + getMessage();
    }
}
