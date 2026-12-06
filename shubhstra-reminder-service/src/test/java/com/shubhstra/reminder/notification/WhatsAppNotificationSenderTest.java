package com.shubhstra.reminder.notification;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class WhatsAppNotificationSenderTest {

    private static final String REQUEST_URL =
            "https://graph.facebook.com/v18.0/master-phone-id/messages";
    private static final String MASTER_TOKEN = "master-secret-token";
    private static final String RECIPIENT = "15551234567";

    private MockRestServiceServer server;
    private WhatsAppNotificationSender sender;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        sender = new WhatsAppNotificationSender(
                builder.build(),
                "v18.0",
                MASTER_TOKEN,
                "master-phone-id",
                "WHATSAPP",
                "OFF",
                new MockEnvironment(),
                new ObjectMapper());
    }

    @Test
    void should_useLogModeAndMaskRecipient_whenWhatsAppCredentialsAreAbsent() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer logServer = MockRestServiceServer.bindTo(builder).build();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        Logger logger = (Logger) LoggerFactory.getLogger(WhatsAppNotificationSender.class);
        appender.start();
        logger.addAppender(appender);

        try {
            WhatsAppNotificationSender logSender = new WhatsAppNotificationSender(
                    builder.build(),
                    "v18.0",
                    "",
                    "",
                    "",
                    "OFF",
                    new MockEnvironment(),
                    new ObjectMapper());

            SendResult result = logSender.send(request());
            String logMessages = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .collect(Collectors.joining("\n"));

            assertThat(result.providerMessageId()).startsWith("log-");
            assertThat(logMessages)
                    .contains("*******4567", "appointment_reminder")
                    .doesNotContain(RECIPIENT, MASTER_TOKEN);
            logServer.verify();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void should_useLogMode_whenLogIsExplicitlyConfiguredWithWhatsAppCredentials() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer logServer = MockRestServiceServer.bindTo(builder).build();
        WhatsAppNotificationSender logSender = new WhatsAppNotificationSender(
                builder.build(),
                "v18.0",
                MASTER_TOKEN,
                "master-phone-id",
                "LOG",
                "OFF",
                new MockEnvironment(),
                new ObjectMapper());

        SendResult result = logSender.send(request());

        assertThat(result.providerMessageId()).startsWith("log-");
        logServer.verify();
    }

    @Test
    void should_logConfiguredMode_whenApplicationIsReady() {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        Logger logger = (Logger) LoggerFactory.getLogger(WhatsAppNotificationSender.class);
        appender.start();
        logger.addAppender(appender);

        try {
            sender.logNotificationMode();

            String logMessages = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .collect(Collectors.joining("\n"));
            assertThat(logMessages).contains("Notification mode active: WHATSAPP");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void should_throwRetryable_whenLocalRetryableFailureIsEnabled() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        WhatsAppNotificationSender localSender = createSender(
                "LOG", "RETRYABLE", environment);

        assertThatThrownBy(() -> localSender.send(request()))
                .isInstanceOfSatisfying(RetryableSendException.class, failure ->
                        assertThat(failure.providerErrorCode()).isEqualTo("DEMO_RETRYABLE"));
    }

    @Test
    void should_throwPermanent_whenLocalPermanentFailureIsEnabled() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        WhatsAppNotificationSender localSender = createSender(
                "LOG", "PERMANENT", environment);

        assertThatThrownBy(() -> localSender.send(request()))
                .isInstanceOfSatisfying(PermanentSendException.class, failure ->
                        assertThat(failure.providerErrorCode()).isEqualTo("DEMO_PERMANENT"));
    }

    @Test
    void should_rejectFakeFailure_whenLocalProfileIsNotActive() {
        assertThatThrownBy(() -> createSender("LOG", "RETRYABLE", new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("local Spring profile");
    }

    @Test
    void should_returnProviderMessageId_when_providerAcceptsMessage() {
        server.expect(requestTo(REQUEST_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + MASTER_TOKEN))
                .andExpect(content().json("""
                        {
                          "messaging_product": "whatsapp",
                          "to": "15551234567",
                          "type": "template",
                          "template": {
                            "name": "appointment_reminder",
                            "language": {"code": "en"},
                            "components": [{"type": "body", "parameters": []}]
                          }
                        }
                        """))
                .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.123\"}]}",
                        MediaType.APPLICATION_JSON));

        SendResult result = sender.send(request());

        assertThat(result.providerMessageId()).isEqualTo("wamid.123");
        server.verify();
    }

    @Test
    void should_throwRetryable_when_providerReturns429() {
        server.expect(requestTo(REQUEST_URL))
                .andRespond(providerError(HttpStatus.TOO_MANY_REQUESTS, 130429,
                        "Too many requests for " + RECIPIENT));

        assertThatThrownBy(() -> sender.send(request()))
                .isInstanceOfSatisfying(RetryableSendException.class, failure -> {
                    assertThat(failure.providerErrorCode()).isEqualTo("130429");
                    assertThat(failure.getMessage()).contains("*******4567").doesNotContain(RECIPIENT);
                });
        server.verify();
    }

    @Test
    void should_throwRetryable_when_providerReturns5xx() {
        server.expect(requestTo(REQUEST_URL))
                .andRespond(providerError(HttpStatus.INTERNAL_SERVER_ERROR, 2, "Temporary provider error"));

        assertThatThrownBy(() -> sender.send(request()))
                .isInstanceOf(RetryableSendException.class);
        server.verify();
    }

    @Test
    void should_throwPermanent_when_providerReturns400() {
        server.expect(requestTo(REQUEST_URL))
                .andRespond(providerError(HttpStatus.BAD_REQUEST, 100, "Template is invalid"));

        assertThatThrownBy(() -> sender.send(request()))
                .isInstanceOfSatisfying(PermanentSendException.class, failure -> {
                    assertThat(failure.providerErrorCode()).isEqualTo("100");
                    assertThat(failure.getMessage()).isEqualTo("Template is invalid");
                });
        server.verify();
    }

    @Test
    void should_throwPermanentAndSanitize_when_providerReturns401() {
        server.expect(requestTo(REQUEST_URL))
                .andRespond(providerError(HttpStatus.UNAUTHORIZED, 190,
                        "Invalid token " + MASTER_TOKEN + " for " + RECIPIENT));

        assertThatThrownBy(() -> sender.send(request()))
                .isInstanceOfSatisfying(PermanentSendException.class, failure -> {
                    assertThat(failure.getMessage()).doesNotContain(MASTER_TOKEN, RECIPIENT);
                    assertThat(failure.getMessage()).contains("*******4567");
                });
        server.verify();
    }

    @Test
    void should_throwPermanent_when_providerReturns404() {
        server.expect(requestTo(REQUEST_URL))
                .andRespond(providerError(HttpStatus.NOT_FOUND, 100, "Template not found"));

        assertThatThrownBy(() -> sender.send(request()))
                .isInstanceOf(PermanentSendException.class);
        server.verify();
    }

    @Test
    void should_throwPermanent_when_providerReturns403() {
        server.expect(requestTo(REQUEST_URL))
                .andRespond(providerError(HttpStatus.FORBIDDEN, 10, "Permission denied"));

        assertThatThrownBy(() -> sender.send(request()))
                .isInstanceOf(PermanentSendException.class);
        server.verify();
    }

    @Test
    void should_throwRetryable_when_requestTimesOut() throws IOException {
        server.expect(requestTo(REQUEST_URL))
                .andRespond(withException(new IOException("Read timed out")));

        assertThatThrownBy(() -> sender.send(request()))
                .isInstanceOf(RetryableSendException.class);
        server.verify();
    }

    private NotificationRequest request() {
        return new NotificationRequest(
                UUID.fromString("123e4567-e89b-12d3-a456-426614174000"),
                RECIPIENT,
                "appointment_reminder",
                "en",
                List.of(Map.of("type", "body", "parameters", List.of())),
                null,
                null);
    }

    private WhatsAppNotificationSender createSender(
            String mode,
            String fakeFailureMode,
            Environment environment) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer.bindTo(builder).build();
        return new WhatsAppNotificationSender(
                builder.build(),
                "v18.0",
                "",
                "",
                mode,
                fakeFailureMode,
                environment,
                new ObjectMapper());
    }

    private org.springframework.test.web.client.ResponseCreator providerError(
            HttpStatus status,
            int providerCode,
            String message) {
        return withStatus(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":{\"code\":" + providerCode + ",\"message\":\"" + message + "\"}}");
    }
}
