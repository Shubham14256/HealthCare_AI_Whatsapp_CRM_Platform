package com.shubhstra.reminder.notification;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

@Component
public class WhatsAppNotificationSender implements NotificationSender {

    private static final Logger logger = LoggerFactory.getLogger(WhatsAppNotificationSender.class);
    private static final Pattern BEARER_TOKEN_PATTERN = Pattern.compile("(?i)Bearer\\s+\\S+");
    private static final Pattern PHONE_NUMBER_PATTERN =
            Pattern.compile("(?<!\\d)\\+?\\d(?:[\\s().-]*\\d){6,14}(?!\\d)");
    private static final int MAX_ERROR_MESSAGE_LENGTH = 512;

    private final RestClient restClient;
    private final String apiVersion;
    private final String masterAccessToken;
    private final String masterPhoneNumberId;
    private final ObjectMapper objectMapper;
    private final NotificationMode configuredMode;
    private final FakeFailureMode fakeFailureMode;

    public WhatsAppNotificationSender(
            RestClient whatsAppRestClient,
            @Value("${whatsapp.api-version:v18.0}") String apiVersion,
            @Value("${whatsapp.token:}") String masterAccessToken,
            @Value("${whatsapp.phone-number-id:}") String masterPhoneNumberId,
            @Value("${notification.mode:}") String configuredMode,
            @Value("${notification.fake-failure:OFF}") String fakeFailureMode,
            Environment environment,
            ObjectMapper objectMapper) {
        this.restClient = whatsAppRestClient;
        this.apiVersion = apiVersion;
        this.masterAccessToken = masterAccessToken;
        this.masterPhoneNumberId = masterPhoneNumberId;
        this.configuredMode = parseMode(configuredMode);
        this.fakeFailureMode = parseFakeFailureMode(fakeFailureMode);
        if (this.fakeFailureMode != FakeFailureMode.OFF
                && !environment.acceptsProfiles(Profiles.of("local"))) {
            throw new IllegalStateException("NOTIFICATION_FAKE_FAILURE requires the local Spring profile");
        }
        this.objectMapper = objectMapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    void logNotificationMode() {
        String activeMode = configuredMode == null
                ? "AUTO (WhatsApp when doctor or master credentials exist; otherwise LOG)"
                : configuredMode.name();
        logger.info("Notification mode active: {}", activeMode);
    }

    @Override
    public SendResult send(NotificationRequest request) {
        if (fakeFailureMode != FakeFailureMode.OFF) {
            logger.warn("Simulated {} notification failure for recipient={} template={}",
                    fakeFailureMode, maskRecipient(request.recipient()), request.templateName());
            if (fakeFailureMode == FakeFailureMode.RETRYABLE) {
                throw new RetryableSendException(
                        "DEMO_RETRYABLE", "Simulated retryable notification failure");
            }
            throw new PermanentSendException(
                    "DEMO_PERMANENT", "Simulated permanent notification failure");
        }

        if (resolveMode(request) == NotificationMode.LOG) {
            logger.info("LOG notification recipient={} template={}",
                    maskRecipient(request.recipient()), request.templateName());
            return new SendResult("log-" + UUID.randomUUID());
        }

        return sendWhatsApp(request);
    }

    private SendResult sendWhatsApp(NotificationRequest request) {
        boolean hasDoctorCredentials = StringUtils.hasText(request.doctorPhoneNumberId())
                && StringUtils.hasText(request.doctorAccessToken());
        String phoneNumberId = hasDoctorCredentials
                ? request.doctorPhoneNumberId()
                : masterPhoneNumberId;
        String accessToken = hasDoctorCredentials
                ? request.doctorAccessToken()
                : masterAccessToken;

        if (!StringUtils.hasText(phoneNumberId) || !StringUtils.hasText(accessToken)) {
            throw new PermanentSendException("CREDENTIALS_MISSING", "WhatsApp credentials are not configured");
        }

        Map<String, Object> template = Map.of(
                "name", request.templateName(),
                "language", Map.of("code", request.languageCode()),
                "components", request.components());
        Map<String, Object> message = Map.of(
                "messaging_product", "whatsapp",
                "to", request.recipient(),
                "type", "template",
                "template", template);

        WhatsAppResponse response;
        try {
            response = restClient.post()
                    .uri("https://graph.facebook.com/{apiVersion}/{phoneNumberId}/messages",
                            apiVersion, phoneNumberId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(message)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError,
                            (clientRequest, clientResponse) ->
                                    throwClassifiedFailure(request, accessToken, clientResponse))
                    .body(WhatsAppResponse.class);
        } catch (ResourceAccessException exception) {
            throw new RetryableSendException(
                    "IO_ERROR",
                    "WhatsApp request timed out or encountered an I/O error",
                    exception);
        }

        if (response == null || response.messages() == null || response.messages().isEmpty()
                || !StringUtils.hasText(response.messages().get(0).id())) {
            throw new PermanentSendException("RESPONSE_INVALID", "WhatsApp response did not include a message ID");
        }

        return new SendResult(response.messages().get(0).id());
    }

    private NotificationMode resolveMode(NotificationRequest request) {
        if (configuredMode != null) {
            return configuredMode;
        }

        boolean hasDoctorCredential = StringUtils.hasText(request.doctorPhoneNumberId())
                || StringUtils.hasText(request.doctorAccessToken());
        boolean hasMasterCredential = StringUtils.hasText(masterPhoneNumberId)
                || StringUtils.hasText(masterAccessToken);
        return hasDoctorCredential || hasMasterCredential
                ? NotificationMode.WHATSAPP
                : NotificationMode.LOG;
    }

    private String maskRecipient(String recipient) {
        if (!StringUtils.hasText(recipient)) {
            return "[REDACTED]";
        }
        String digits = recipient.replaceAll("\\D", "");
        if (digits.isEmpty()) {
            return "[REDACTED]";
        }
        if (digits.length() <= 4) {
            return "*".repeat(digits.length());
        }
        return "*".repeat(digits.length() - 4) + digits.substring(digits.length() - 4);
    }

    private NotificationMode parseMode(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return NotificationMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("NOTIFICATION_MODE must be WHATSAPP or LOG", exception);
        }
    }

    private FakeFailureMode parseFakeFailureMode(String value) {
        if (!StringUtils.hasText(value)) {
            return FakeFailureMode.OFF;
        }
        try {
            return FakeFailureMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "NOTIFICATION_FAKE_FAILURE must be OFF, RETRYABLE, or PERMANENT", exception);
        }
    }

    private void throwClassifiedFailure(
            NotificationRequest request,
            String accessToken,
            ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        String responseBody = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
        ProviderError providerError = readProviderError(responseBody, status);
        String safeCode = sanitize(providerError.code(), accessToken);
        String safeMessage = sanitize(providerError.message(), accessToken);

        if (status == 401 || status == 403) {
            logger.error("WhatsApp authorization failed for doctor {} (provider error {})",
                    request.doctorId(), safeCode);
        }

        if (status == 408 || status == 429 || status >= 500) {
            throw new RetryableSendException(safeCode, safeMessage);
        }
        throw new PermanentSendException(safeCode, safeMessage);
    }

    private ProviderError readProviderError(String responseBody, int status) {
        try {
            JsonNode response = objectMapper.readTree(responseBody);
            if (response == null) {
                return new ProviderError("HTTP_" + status, "WhatsApp request failed with HTTP " + status);
            }
            JsonNode error = response.path("error");
            String code = error.path("code").asText();
            if (!StringUtils.hasText(code)) {
                code = "HTTP_" + status;
            }
            String message = error.path("message").asText("WhatsApp request failed with HTTP " + status);
            return new ProviderError(code, message);
        } catch (IOException exception) {
            return new ProviderError("HTTP_" + status, "WhatsApp request failed with HTTP " + status);
        }
    }

    private String sanitize(String providerMessage, String accessToken) {
        String safeMessage = StringUtils.hasText(providerMessage)
                ? providerMessage
                : "WhatsApp request failed";
        if (StringUtils.hasText(accessToken)) {
            safeMessage = safeMessage.replace(accessToken, "[REDACTED]");
        }
        safeMessage = BEARER_TOKEN_PATTERN.matcher(safeMessage).replaceAll("Bearer [REDACTED]");

        Matcher phoneMatcher = PHONE_NUMBER_PATTERN.matcher(safeMessage);
        StringBuffer maskedMessage = new StringBuffer();
        while (phoneMatcher.find()) {
            String digits = phoneMatcher.group().replaceAll("\\D", "");
            String replacement = "*".repeat(Math.max(0, digits.length() - 4))
                    + digits.substring(Math.max(0, digits.length() - 4));
            phoneMatcher.appendReplacement(maskedMessage, Matcher.quoteReplacement(replacement));
        }
        phoneMatcher.appendTail(maskedMessage);

        safeMessage = maskedMessage.toString();
        return safeMessage.length() <= MAX_ERROR_MESSAGE_LENGTH
                ? safeMessage
                : safeMessage.substring(0, MAX_ERROR_MESSAGE_LENGTH);
    }

    private record ProviderError(String code, String message) {
    }

    private record WhatsAppResponse(List<WhatsAppMessage> messages) {
    }

    private record WhatsAppMessage(String id) {
    }

    private enum NotificationMode {
        WHATSAPP,
        LOG
    }

    private enum FakeFailureMode {
        OFF,
        RETRYABLE,
        PERMANENT
    }
}
