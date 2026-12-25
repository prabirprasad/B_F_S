package com.blinkut.notify.service;

import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.contracts.event.EventTypes;
import com.blinkut.contracts.event.ReleaseReasons;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;

@Component
public class NotificationRouter {

    public Optional<RoutedNotification> route(EventEnvelope event) {
        if (event == null || event.eventType() == null || event.payload() == null) {
            return Optional.empty();
        }
        Map<String, Object> payload = event.payload();
        return switch (event.eventType()) {
            case EventTypes.RESERVATION_CREATED -> Optional.of(routed("RESERVED", payload));
            case EventTypes.ORDER_PLACED -> Optional.of(routed("ORDER_PLACED", payload));
            case EventTypes.ORDER_CONFIRMED -> Optional.of(routed("ORDER_CONFIRMED", payload));
            case EventTypes.ORDER_FAILED -> Optional.of(routed("ORDER_FAILED", payload));
            case EventTypes.ORDER_PAYMENT_REFUNDED -> Optional.of(routed("PAYMENT_REFUNDED", payload));
            case EventTypes.RESERVATION_RELEASED -> ttlRelease(payload);
            case EventTypes.SOLD_OUT -> Optional.of(routed("SOLD_OUT", payload));
            default -> Optional.empty();
        };
    }

    private static Optional<RoutedNotification> ttlRelease(Map<String, Object> payload) {
        if (!ReleaseReasons.TTL_EXPIRED.equals(stringValue(payload.get("reason")))) {
            return Optional.empty();
        }
        return Optional.of(routed("RESERVATION_RELEASED", payload));
    }

    private static RoutedNotification routed(String template, Map<String, Object> payload) {
        return new RoutedNotification(
                template,
                stringValue(payload.get("userId")),
                stringValue(payload.get("orderId")),
                stringValue(payload.get("reservationId"))
        );
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    public record RoutedNotification(String template, String userId, String orderId, String reservationId) {
    }
}
