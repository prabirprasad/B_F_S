package com.blinkut.notify.service;

import com.blinkut.contracts.event.EventEnvelope;
import com.blinkut.notify.config.NotifyProperties;
import com.blinkut.notify.domain.NotificationRecord;
import com.blinkut.notify.jdbc.NotifyRepository;
import com.blinkut.notify.metrics.NotifyMetrics;
import com.blinkut.notify.send.NotificationSender;
import com.blinkut.platform.correlation.CorrelationIds;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

@Service
public class NotificationProcessor {

    private static final Logger log = LoggerFactory.getLogger(NotificationProcessor.class);

    private final NotifyRepository repository;
    private final NotificationRouter router;
    private final NotificationSender sender;
    private final DlqPublisher dlqPublisher;
    private final NotifyProperties properties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final NotifyMetrics metrics;

    public NotificationProcessor(
            NotifyRepository repository,
            NotificationRouter router,
            NotificationSender sender,
            DlqPublisher dlqPublisher,
            NotifyProperties properties,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            NotifyMetrics metrics
    ) {
        this.repository = repository;
        this.router = router;
        this.sender = sender;
        this.dlqPublisher = dlqPublisher;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.metrics = metrics;
    }

    public void process(EventEnvelope event, String sourceTopic, String rawPayload) {
        if (event == null || event.eventId() == null) {
            return;
        }
        NotificationRecord notification = transactionTemplate.execute(status -> prepare(event, sourceTopic, rawPayload));
        if (notification == null) {
            return;
        }
        deliver(notification);
    }

    public void retry(NotificationRecord notification) {
        Boolean skip = transactionTemplate.execute(status -> repository.alreadyProcessed(notification.eventId())
                || NotificationRecord.SENT.equals(notification.status())
                || NotificationRecord.DEAD.equals(notification.status()));
        if (Boolean.TRUE.equals(skip)) {
            return;
        }
        restoreCorrelation(notification);
        try {
            deliver(notification);
        } finally {
            MDC.remove(CorrelationIds.MDC_KEY);
        }
    }

    public NotificationRecord replay(UUID notificationId) {
        NotificationRecord pending = transactionTemplate.execute(status -> {
            NotificationRecord current = repository.findById(notificationId)
                    .orElseThrow(() -> new IllegalArgumentException("Notification not found"));
            repository.resetForReplay(notificationId);
            return repository.findById(notificationId).orElse(current);
        });
        restoreCorrelation(pending);
        try {
            deliver(pending);
        } finally {
            MDC.remove(CorrelationIds.MDC_KEY);
        }
        return repository.findById(notificationId).orElse(pending);
    }

    private void restoreCorrelation(NotificationRecord notification) {
        if (notification == null || notification.payload() == null) {
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(notification.payload());
            JsonNode correlation = node.get("correlationId");
            if (correlation != null && !correlation.asText().isBlank()) {
                MDC.put(CorrelationIds.MDC_KEY, correlation.asText());
            }
        } catch (Exception ignored) {
            // payload may be a partial envelope; send still proceeds
        }
    }

    private NotificationRecord prepare(EventEnvelope event, String sourceTopic, String rawPayload) {
        if (repository.alreadyProcessed(event.eventId())) {
            return null;
        }
        NotificationRouter.RoutedNotification routed = router.route(event).orElse(null);
        if (routed == null) {
            repository.markProcessed(event.eventId());
            return null;
        }
        NotificationRecord existing = repository.findByEventId(event.eventId()).orElse(null);
        if (existing != null && (NotificationRecord.SENT.equals(existing.status())
                || NotificationRecord.DEAD.equals(existing.status()))) {
            repository.markProcessed(event.eventId());
            return null;
        }
        if (existing != null) {
            return existing;
        }
        return insertPending(event, sourceTopic, rawPayload, routed);
    }

    private NotificationRecord insertPending(
            EventEnvelope event,
            String sourceTopic,
            String rawPayload,
            NotificationRouter.RoutedNotification routed
    ) {
        String userId = routed.userId();
        if (userId == null && routed.orderId() != null) {
            userId = repository.findUserIdByOrderId(routed.orderId()).orElse(null);
        }
        if (userId == null && routed.reservationId() != null) {
            userId = repository.findUserIdByReservationId(routed.reservationId()).orElse(null);
        }
        NotificationRecord created = new NotificationRecord(
                UUID.randomUUID(),
                event.eventId(),
                userId,
                routed.orderId(),
                routed.reservationId(),
                "LOG",
                routed.template(),
                NotificationRecord.PENDING,
                0,
                null,
                sourceTopic,
                rawPayload == null ? serialize(event) : rawPayload,
                null,
                null
        );
        repository.insertPending(created);
        return repository.findByEventId(event.eventId()).orElse(created);
    }

    private void deliver(NotificationRecord notification) {
        NotificationRecord claimed = transactionTemplate.execute(status ->
                repository.claimForSend(notification.id()).orElse(null));
        if (claimed == null) {
            return;
        }
        try {
            sender.send(claimed);
            transactionTemplate.executeWithoutResult(status -> {
                repository.markSent(claimed.id());
                repository.markProcessed(claimed.eventId());
            });
            metrics.sent();
        } catch (RuntimeException ex) {
            Integer attempts = transactionTemplate.execute(status ->
                    repository.markFailed(claimed.id(), ex.getMessage()));
            int currentAttempts = attempts == null ? claimed.attempts() + 1 : attempts;
            metrics.failed();
            log.warn("Notification send failed eventId={} attempts={}", claimed.eventId(), currentAttempts, ex);
            if (currentAttempts >= properties.maxAttempts()) {
                NotificationRecord failed = repository.findById(claimed.id()).orElse(claimed);
                dlqPublisher.publish(failed);
                transactionTemplate.executeWithoutResult(status -> {
                    repository.markDead(claimed.id(), ex.getMessage());
                    repository.markProcessed(claimed.eventId());
                });
                metrics.dead();
                return;
            }
            throw ex;
        }
    }

    private String serialize(EventEnvelope event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize notification payload", ex);
        }
    }
}
