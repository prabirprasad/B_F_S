package com.blinkut.payment.service;

import com.blinkut.contracts.api.PaymentWebhookRequest;
import com.blinkut.payment.config.PaymentProperties;
import com.blinkut.payment.domain.PaymentRecord;
import com.blinkut.payment.jdbc.PaymentRepository;
import com.blinkut.platform.auth.WebhookSignatures;
import com.blinkut.platform.correlation.CorrelationIds;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Clock;
import java.util.List;
import java.util.Random;
import java.util.UUID;

@Component
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);

    private final PaymentRepository repository;
    private final PaymentProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Random random;
    private final RestClient restClient;
    private final TransactionTemplate transactionTemplate;

    public WebhookDispatcher(
            PaymentRepository repository,
            PaymentProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            Random random,
            PlatformTransactionManager transactionManager
    ) {
        this.repository = repository;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.random = random;
        this.restClient = RestClient.builder().build();
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${blinkut.payment.dispatcher-interval-ms:250}")
    public void dispatchDue() {
        List<PaymentRecord> due = transactionTemplate.execute(status -> {
            List<PaymentRecord> locked = repository.lockDueWebhooks(20);
            for (PaymentRecord payment : locked) {
                if (PaymentRecord.CREATED.equals(payment.status())) {
                    String outcome = random.nextDouble() < properties.failRate()
                            ? PaymentRecord.FAILED
                            : PaymentRecord.SUCCEEDED;
                    repository.markOutcome(payment.id(), outcome);
                }
            }
            for (PaymentRecord payment : locked) {
                repository.deferWebhook(payment.id(), 30_000);
            }
            return locked.stream()
                    .map(payment -> repository.findById(payment.id()).orElse(payment))
                    .toList();
        });
        if (due == null) {
            return;
        }
        for (PaymentRecord payment : due) {
            deliver(payment);
        }
    }

    private void deliver(PaymentRecord payment) {
        if (PaymentRecord.REFUNDED.equals(payment.status()) || PaymentRecord.CREATED.equals(payment.status())) {
            return;
        }
        if (random.nextDouble() < properties.dropRate()) {
            log.info("Dropping webhook for payment {}", payment.id());
            transactionTemplate.executeWithoutResult(status -> retryOrGiveUp(payment));
            return;
        }
        boolean delivered = postWebhook(payment);
        if (delivered && random.nextDouble() < properties.duplicateRate()) {
            postWebhook(payment);
        }
        transactionTemplate.executeWithoutResult(status -> {
            if (delivered) {
                repository.markWebhookDelivered(payment.id());
            } else {
                retryOrGiveUp(payment);
            }
        });
    }

    private boolean postWebhook(PaymentRecord payment) {
        PaymentWebhookRequest body = new PaymentWebhookRequest(
                payment.id().toString(),
                payment.orderId().toString(),
                payment.status()
        );
        byte[] rawBody;
        try {
            rawBody = objectMapper.writeValueAsBytes(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize webhook", ex);
        }
        long timestamp = clock.instant().getEpochSecond();
        String signature = WebhookSignatures.header(properties.webhookSecret(), timestamp, rawBody);
        try {
            restClient.post()
                    .uri(properties.checkoutWebhookUrl())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Signature", signature)
                    .header(CorrelationIds.HEADER, correlationId(payment))
                    .body(rawBody)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (RestClientResponseException ex) {
            log.warn("Webhook delivery failed for payment {} with status {}", payment.id(), ex.getStatusCode());
            return false;
        } catch (RuntimeException ex) {
            log.warn("Webhook delivery failed for payment {}", payment.id(), ex);
            return false;
        }
    }

    private void retryOrGiveUp(PaymentRecord payment) {
        int nextAttempts = payment.webhookAttempts() + 1;
        if (WebhookRetryPolicy.giveUp(payment, nextAttempts, properties.maxWebhookAttempts())) {
            log.warn("Giving up webhook delivery for payment {} after {} attempts", payment.id(), nextAttempts);
            repository.markWebhookDelivered(payment.id());
            return;
        }
        if (nextAttempts >= properties.maxWebhookAttempts()) {
            log.warn("Paid webhook for payment {} still undelivered after {} attempts; retrying", payment.id(), nextAttempts);
        }
        repository.scheduleRetry(payment.id(), retryDelayMs());
    }

    private long retryDelayMs() {
        return Math.max(properties.delayMs(), 500);
    }

    private static String correlationId(PaymentRecord payment) {
        if (payment.correlationId() != null && !payment.correlationId().isBlank()) {
            return payment.correlationId();
        }
        String value = MDC.get(CorrelationIds.MDC_KEY);
        return value == null ? UUID.randomUUID().toString() : value;
    }
}
