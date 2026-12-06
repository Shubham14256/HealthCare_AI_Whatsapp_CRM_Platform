package com.shubhstra.reminder.notification;

public final class PermanentSendException extends SendFailure {

    public PermanentSendException(String providerErrorCode, String sanitizedProviderMessage) {
        this(providerErrorCode, sanitizedProviderMessage, null);
    }

    public PermanentSendException(
            String providerErrorCode,
            String sanitizedProviderMessage,
            Throwable cause) {
        super(Classification.PERMANENT, providerErrorCode, sanitizedProviderMessage, cause);
    }
}
