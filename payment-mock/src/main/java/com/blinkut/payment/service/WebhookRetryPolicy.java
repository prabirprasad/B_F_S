package com.blinkut.payment.service;

import com.blinkut.payment.domain.PaymentRecord;

final class WebhookRetryPolicy {

    private WebhookRetryPolicy() {
    }

    static boolean giveUp(PaymentRecord payment, int nextAttempts, int maxAttempts) {
        if (PaymentRecord.SUCCEEDED.equals(payment.status())) {
            return false;
        }
        return nextAttempts >= maxAttempts;
    }
}
