package com.shubhstra.reminder.notification;

public final class RetryableSendException extends SendFailure {

    public RetryableSendException(String providerErrorCode, String sanitizedProviderMessage) {
        this(providerErrorCode, sanitizedProviderMessage, null);
    }

    public RetryableSendException(
            String providerErrorCode,
            String sanitizedProviderMessage,
            Throwable cause) {
        super(Classification.RETRYABLE, providerErrorCode, sanitizedProviderMessage, cause);
    }
}
