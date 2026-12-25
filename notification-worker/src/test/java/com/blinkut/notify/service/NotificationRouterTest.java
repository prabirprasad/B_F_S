package com.blinkut.notify.service;

import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.contracts.event.EventTypes;
import com.blinkut.contracts.event.ReleaseReasons;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationRouterTest {

    private final NotificationRouter router = new NotificationRouter();

    @Test
    void routesShopperEventsAndIgnoresStockNoise() {
        assertThat(router.route(event(EventTypes.ORDER_CONFIRMED, Map.of("userId", "u1", "orderId", "o1"))))
                .get()
                .extracting(NotificationRouter.RoutedNotification::template)
                .isEqualTo("ORDER_CONFIRMED");
        assertThat(router.route(event(EventTypes.RESERVATION_CREATED, Map.of("userId", "u1", "reservationId", "r1"))))
                .get()
                .extracting(NotificationRouter.RoutedNotification::template)
                .isEqualTo("RESERVED");
        assertThat(router.route(event(
                EventTypes.RESERVATION_RELEASED,
                Map.of("reason", ReleaseReasons.TTL_EXPIRED, "reservationId", "r1")
        ))).isPresent();
        assertThat(router.route(event(
                EventTypes.RESERVATION_RELEASED,
                Map.of("reason", ReleaseReasons.PAYMENT_FAILED, "reservationId", "r1")
        ))).isEmpty();
        assertThat(router.route(event(EventTypes.STOCK_ADJUSTED, Map.of("available", 0)))).isEmpty();
        assertThat(router.route(event(EventTypes.SOLD_OUT, Map.of("userId", "u1", "productId", "sku-1"))))
                .get()
                .extracting(NotificationRouter.RoutedNotification::template)
                .isEqualTo("SOLD_OUT");
    }

    private static EventEnvelope event(String type, Map<String, Object> payload) {
        return new EventEnvelope(
                UUID.randomUUID(),
                type,
                1,
                Instant.parse("2026-12-25T14:30:00Z"),
                "corr",
                "corr",
                "order",
                "o1",
                1,
                "o1",
                payload
        );
    }
}
