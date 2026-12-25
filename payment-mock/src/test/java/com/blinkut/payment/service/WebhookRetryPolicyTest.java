package com.blinkut.payment.service;

import com.blinkut.payment.domain.PaymentRecord;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookRetryPolicyTest {

    @Test
    void paidWebhooksKeepRetryingAfterTheAttemptCap() {
        PaymentRecord paid = payment(PaymentRecord.SUCCEEDED, 8);
        assertThat(WebhookRetryPolicy.giveUp(paid, 9, 8)).isFalse();
    }

    @Test
    void failedWebhooksStopAtTheAttemptCap() {
        PaymentRecord failed = payment(PaymentRecord.FAILED, 7);
        assertThat(WebhookRetryPolicy.giveUp(failed, 8, 8)).isTrue();
        assertThat(WebhookRetryPolicy.giveUp(failed, 7, 8)).isFalse();
    }

    private static PaymentRecord payment(String status, int attempts) {
        return new PaymentRecord(
                UUID.randomUUID(),
                UUID.randomUUID(),
                19900,
                status,
                attempts,
                null,
                "corr-1"
        );
    }
}
