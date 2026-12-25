package com.blinkut.checkout.client;

import com.blinkut.checkout.config.CheckoutProperties;
import com.blinkut.contracts.api.CreatePaymentRequest;
import com.blinkut.contracts.api.PaymentResponse;
import com.blinkut.platform.api.ApiException;
import com.blinkut.platform.auth.InternalAuth;
import com.blinkut.platform.correlation.CorrelationIds;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;

@Component
public class PaymentClient {

    private final RestClient restClient;
    private final CheckoutProperties properties;

    public PaymentClient(CheckoutProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(200));
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.restClient = RestClient.builder()
                .baseUrl(properties.paymentBaseUrl())
                .requestFactory(factory)
                .build();
    }

    public PaymentResponse create(String orderId, int amount) {
        try {
            return restClient.post()
                    .uri("/internal/payments")
                    .header(InternalAuth.HEADER, properties.internalToken())
                    .header(CorrelationIds.HEADER, correlationId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CreatePaymentRequest(orderId, amount))
                    .retrieve()
                    .body(PaymentResponse.class);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().is5xxServerError()) {
                throw ApiException.unavailable("Payment create failed");
            }
            throw ApiException.conflict("Payment create failed");
        }
    }

    public void refund(String paymentId) {
        try {
            restClient.post()
                    .uri("/internal/payments/{id}/refund", paymentId)
                    .header(InternalAuth.HEADER, properties.internalToken())
                    .header(CorrelationIds.HEADER, correlationId())
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            throw ApiException.conflict("Payment refund failed");
        }
    }

    private static String correlationId() {
        String value = MDC.get(CorrelationIds.MDC_KEY);
        return value == null ? "" : value;
    }
}
