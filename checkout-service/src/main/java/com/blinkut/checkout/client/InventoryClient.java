package com.blinkut.checkout.client;

import com.blinkut.checkout.config.CheckoutProperties;
import com.blinkut.contracts.api.HoldReservationRequest;
import com.blinkut.contracts.api.ReleaseReservationRequest;
import com.blinkut.contracts.api.ReservationView;
import com.blinkut.platform.api.ApiException;
import com.blinkut.platform.auth.InternalAuth;
import com.blinkut.platform.correlation.CorrelationIds;
import org.slf4j.MDC;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;

@Component
public class InventoryClient {

    private final RestClient restClient;
    private final CheckoutProperties properties;

    public InventoryClient(CheckoutProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(200));
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.restClient = RestClient.builder()
                .baseUrl(properties.inventoryBaseUrl())
                .requestFactory(factory)
                .build();
    }

    public ReservationView get(String reservationId) {
        try {
            return restClient.get()
                    .uri("/internal/reservations/{id}", reservationId)
                    .header(InternalAuth.HEADER, properties.internalToken())
                    .header(CorrelationIds.HEADER, correlationId())
                    .retrieve()
                    .body(ReservationView.class);
        } catch (RestClientResponseException ex) {
            throw mapInventoryError(ex, "Reservation lookup failed");
        }
    }

    public ReservationView hold(String reservationId, String userId, String orderId) {
        try {
            return restClient.post()
                    .uri("/internal/reservations/{id}/hold", reservationId)
                    .header(InternalAuth.HEADER, properties.internalToken())
                    .header(CorrelationIds.HEADER, correlationId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new HoldReservationRequest(userId, orderId))
                    .retrieve()
                    .body(ReservationView.class);
        } catch (RestClientResponseException ex) {
            throw mapInventoryError(ex, "Inventory hold failed");
        }
    }

    public ReservationView confirm(String reservationId) {
        try {
            return restClient.post()
                    .uri("/internal/reservations/{id}/confirm", reservationId)
                    .header(InternalAuth.HEADER, properties.internalToken())
                    .header(CorrelationIds.HEADER, correlationId())
                    .retrieve()
                    .body(ReservationView.class);
        } catch (RestClientResponseException ex) {
            throw mapInventoryError(ex, "Inventory confirm failed");
        }
    }

    public ReservationView release(String reservationId, String reason) {
        try {
            return restClient.post()
                    .uri("/internal/reservations/{id}/release", reservationId)
                    .header(InternalAuth.HEADER, properties.internalToken())
                    .header(CorrelationIds.HEADER, correlationId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ReleaseReservationRequest(reason))
                    .retrieve()
                    .body(ReservationView.class);
        } catch (RestClientResponseException ex) {
            throw mapInventoryError(ex, "Inventory release failed");
        }
    }

    private static ApiException mapInventoryError(RestClientResponseException ex, String fallback) {
        HttpStatusCode status = ex.getStatusCode();
        if (status.value() == 404) {
            return ApiException.notFound("Reservation not found");
        }
        if (status.value() == 409) {
            return ApiException.reservationUnavailable(fallback);
        }
        return ApiException.unavailable(fallback);
    }

    private static String correlationId() {
        String value = MDC.get(CorrelationIds.MDC_KEY);
        return value == null ? "" : value;
    }
}
