package com.shubhstra.reminder.notification;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class WhatsAppRestClientConfiguration {

    @Bean
    RestClient whatsAppRestClient(
            RestClient.Builder builder,
            @Value("${whatsapp.connect-timeout:5s}") Duration connectTimeout,
            @Value("${whatsapp.read-timeout:10s}") Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        return builder.clone().requestFactory(requestFactory).build();
    }
}
